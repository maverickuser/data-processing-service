package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.shared.adapter.database.MasterSecret;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Test cases I-DB-05, I-DB-06 and I-DB-07: migrations V12 to V14 build their indexes concurrently,
 * the migration function fails on an invalid index, and its repair mode recovers from a failed
 * build (LLD section 22.1).
 *
 * <p>Each test migrates a database of its own, as the migration function does in AWS: with the
 * application's Flyway configuration ({@code application.yaml}), logged in as the master user.
 */
class ScreenerIndexMigrationsIT extends PostgresIntegrationTest {

  private static final String DATABASE = "screener_indexes";
  private static final String V12_INDEX =
      "securities_data.security_daily_market_summaries_bse_by_isin";
  private static final String V13_INDEX =
      "securities_data.security_cash_flows_interest_by_due_date";
  private static final String V14_INDEX = "securities_data.security_cash_flows_partial_redemptions";
  private static final String OTHER_INDEX = "securities_data.security_listings_cancelled_build";
  private static final String ISIN = "INE831R08076";

  /** Longer than three builds of near-empty tables take, far shorter than a hang. */
  private static final Duration HARD_TIMEOUT = Duration.ofSeconds(60);

  @Autowired private Flyway applicationFlyway;

  @Value("${spring.datasource.url}")
  private String serverUrl;

  @Value("${spring.datasource.username}")
  private String username;

  @Value("${spring.datasource.password}")
  private String password;

  private String url = "";
  private JdbcClient database = JdbcClient.create(new DriverManagerDataSource());
  private MigrationHandler migration =
      new MigrationHandler(() -> applicationFlyway, MigrationHandler::catalogOf);

  @BeforeEach
  void createDatabase() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
    jdbc.sql("CREATE DATABASE " + DATABASE).update();
    url = serverUrl.replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
    database = JdbcClient.create(new DriverManagerDataSource(url, username, password));
    migration = new MigrationHandler(masterFlyway(), MigrationHandler::catalogOf);
  }

  /** Ends any session still blocked in a build, so a failed test never leaves one behind. */
  @AfterEach
  void dropDatabase() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
  }

  // I-DB-05
  @Test
  void buildsTheScreenerIndexesConcurrentlyWhileAnotherSessionWrites() throws Exception {
    assertThat(
            applicationFlyway
                .getConfiguration()
                .getPluginRegister()
                .getExact(PostgreSQLConfigurationExtension.class)
                .isTransactionalLock())
        .as("spring.flyway.postgresql.transactional-lock is false")
        .isFalse();
    migrateTo("11");
    insertSecurity();
    AtomicBoolean writing = new AtomicBoolean(true);
    AtomicInteger writes = new AtomicInteger();
    CompletableFuture<Void> writer =
        CompletableFuture.runAsync(() -> writeUntilStopped(writing, writes));

    String applied;
    try {
      applied =
          assertTimeoutPreemptively(
              HARD_TIMEOUT,
              () -> migration.handleRequest(Map.of(), new FixedLambdaContext()),
              "a concurrent index build blocked");
    } finally {
      writing.set(false);
    }
    writer.get();

    assertThat(applied).isEqualTo("applied migrations=3 schemaVersion=14");
    assertThat(writes).hasPositiveValue();
    assertThat(invalidIndexes()).isEmpty();
    assertThat(validIndexes()).containsExactlyInAnyOrder(V12_INDEX, V13_INDEX, V14_INDEX);
    List<Long> built = indexIds();
    assertThat(migration.handleRequest(Map.of(), new FixedLambdaContext()))
        .as("re-running migrate changes nothing")
        .isEqualTo("applied migrations=0 schemaVersion=14");
    assertThat(indexIds()).isEqualTo(built);
  }

  // I-DB-06
  @Test
  void anIndexLeftInvalidByACancelledBuildFailsTheMigration() throws SQLException {
    migration.handleRequest(Map.of(), new FixedLambdaContext());
    insertSecurity();

    leaveOtherIndexInvalid();

    assertThatThrownBy(() -> migration.handleRequest(Map.of(), new FixedLambdaContext()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageStartingWith("Migration left an invalid index: " + OTHER_INDEX);
  }

  // I-DB-07
  @Test
  void repairDropsTheInvalidScreenerIndexSoTheNextMigrationRebuildsIt() throws SQLException {
    migrateTo("11");
    insertSecurity();
    // Built before V13 runs, as by an earlier attempt: valid, so never dropped and later skipped.
    database
        .sql(
            "CREATE INDEX security_cash_flows_interest_by_due_date"
                + " ON securities_data.security_cash_flows (isin, due_date)"
                + " WHERE upper(btrim(event_type)) = 'INTEREST' AND due_date IS NOT NULL")
        .update();
    final long v13Before = indexId(V13_INDEX);

    failV12Build();

    assertThat(history("12"))
        .as("Flyway records the failed non-transactional script as a failed entry")
        .containsExactly("12 success=false");
    assertThat(invalidIndexes()).containsExactly(V12_INDEX);
    assertThatThrownBy(() -> migration.handleRequest(Map.of(), new FixedLambdaContext()))
        .as("until repaired, migrate refuses to run past the failed entry and drops nothing")
        .isInstanceOf(FlywayException.class)
        .hasMessageContaining("failed migration to version 12");
    assertThat(invalidIndexes()).containsExactly(V12_INDEX);
    leaveOtherIndexInvalid();

    String repaired = migration.handleRequest(Map.of("repair", true), new FixedLambdaContext());

    assertThat(repaired)
        .isEqualTo("repaired droppedIndexes=" + V12_INDEX + " removedMigrations=12");
    assertThat(history("12")).as("repair removes the failed entry").isEmpty();
    assertThat(invalidIndexes())
        .as("an index outside V12 to V14 is never dropped")
        .containsExactly(OTHER_INDEX);
    assertThat(indexId(V13_INDEX)).as("a valid index is never dropped").isEqualTo(v13Before);
    // The operator's own cleanup of the unrelated index, so the check can pass.
    database.sql("DROP INDEX " + OTHER_INDEX).update();

    assertThat(migration.handleRequest(Map.of(), new FixedLambdaContext()))
        .isEqualTo("applied migrations=3 schemaVersion=14");
    assertThat(history("12")).containsExactly("12 success=true");
    assertThat(invalidIndexes()).isEmpty();
    assertThat(validIndexes()).containsExactlyInAnyOrder(V12_INDEX, V13_INDEX, V14_INDEX);
    assertThat(indexId(V13_INDEX)).as("IF NOT EXISTS skipped the built index").isEqualTo(v13Before);
  }

  /** The migration function's Flyway: the application's configuration, logged in as the master. */
  private Supplier<Flyway> masterFlyway() {
    return MigrationHandler.asMaster(
        applicationFlyway, url, () -> new MasterSecret(username, password));
  }

  private void migrateTo(String version) {
    Flyway.configure(applicationFlyway.getConfiguration().getClassLoader())
        .configuration(masterFlyway().get().getConfiguration())
        .target(version)
        .load()
        .migrate();
  }

  /**
   * Runs V12 to V14 while another session holds an open write to the summaries table, with a
   * 3-second statement timeout: V12's build waits for that write, is cancelled, and leaves its
   * index invalid, so the migration fails.
   */
  private void failV12Build() throws SQLException {
    Flyway timedOut =
        Flyway.configure(applicationFlyway.getConfiguration().getClassLoader())
            .configuration(masterFlyway().get().getConfiguration())
            .initSql("SET statement_timeout = '3s'")
            .load();
    try (Connection writer = openTransaction()) {
      execute(writer, summaryInsert(1));
      assertThatThrownBy(
              () ->
                  new MigrationHandler(() -> timedOut, MigrationHandler::catalogOf)
                      .handleRequest(Map.of(), new FixedLambdaContext()))
          .isInstanceOf(FlywayException.class)
          .rootCause()
          .hasMessageContaining("statement timeout");
      writer.rollback();
    }
  }

  /** Cancels a concurrent build of an index outside V12 to V14 mid-way, leaving it invalid. */
  private void leaveOtherIndexInvalid() throws SQLException {
    try (Connection writer = openTransaction();
        Connection builder = DriverManager.getConnection(url, username, password)) {
      execute(
          writer,
          "INSERT INTO securities_data.security_listings (id, isin, exchange_name,"
              + " source_request_id, source_file, source_location, first_recorded_at)"
              + " VALUES (gen_random_uuid(), '"
              + ISIN
              + "', 'NSE', gen_random_uuid(), 'f.json', '$.x', now())");
      execute(builder, "SET statement_timeout = '1s'");
      assertThatThrownBy(
              () ->
                  execute(
                      builder,
                      "CREATE INDEX CONCURRENTLY security_listings_cancelled_build"
                          + " ON securities_data.security_listings (listing_date)"))
          .hasMessageContaining("statement timeout");
      writer.rollback();
    }
    assertThat(invalidIndexes()).contains(OTHER_INDEX);
  }

  /** Writes a BSE summary and an interest cash flow at a time, each in its own transaction. */
  private void writeUntilStopped(AtomicBoolean writing, AtomicInteger writes) {
    try (Connection writer = DriverManager.getConnection(url, username, password)) {
      while (writing.get()) {
        int n = writes.incrementAndGet();
        execute(writer, summaryInsert(n));
        execute(
            writer,
            "INSERT INTO securities_data.security_cash_flows (id, isin, event_type, due_date,"
                + " source_request_id, source_file, source_location, first_recorded_at) VALUES"
                + " (gen_random_uuid(), '"
                + ISIN
                + "', 'Interest', DATE '2027-01-01' + "
                + n
                + ", gen_random_uuid(), 'f.json', '$.x', now())");
      }
    } catch (SQLException e) {
      throw new IllegalStateException("The concurrent writer failed", e);
    }
  }

  private static String summaryInsert(int day) {
    return "INSERT INTO securities_data.security_daily_market_summaries (isin, trade_date,"
        + " exchange_name, close_price, source_request_id, source_file, source_location,"
        + " created_at, updated_at) VALUES ('"
        + ISIN
        + "', DATE '2020-01-01' + "
        + day
        + ", 'BSE', 100.25, gen_random_uuid(), 'BSE.csv', '2', now(), now())";
  }

  private void insertSecurity() {
    database
        .sql(
            "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                + " VALUES (?, now(), now())")
        .param(ISIN)
        .update();
  }

  private Connection openTransaction() throws SQLException {
    Connection connection = DriverManager.getConnection(url, username, password);
    connection.setAutoCommit(false);
    return connection;
  }

  private static void execute(Connection connection, String sql) throws SQLException {
    try (Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  private List<String> invalidIndexes() {
    return MigrationHandler.catalogOf(masterFlyway().get()).invalidIndexes();
  }

  /** The valid V12 to V14 indexes. */
  private List<String> validIndexes() {
    return database
        .sql(
            """
            SELECT 'securities_data.' || relname FROM pg_index
            JOIN pg_class ON pg_class.oid = indexrelid
            WHERE indisvalid AND relname IN ('security_daily_market_summaries_bse_by_isin',
              'security_cash_flows_interest_by_due_date', 'security_cash_flows_partial_redemptions')
            """)
        .query(String.class)
        .list();
  }

  private List<Long> indexIds() {
    return List.of(indexId(V12_INDEX), indexId(V13_INDEX), indexId(V14_INDEX));
  }

  private long indexId(String qualifiedName) {
    return database
        .sql("SELECT ?::regclass::oid::bigint")
        .param(qualifiedName)
        .query(Long.class)
        .single();
  }

  /** How the schema history records a version, one line per entry. */
  private List<String> history(String version) {
    return database
        .sql(
            "SELECT version || ' success=' || success FROM data_processing.flyway_schema_history"
                + " WHERE version = ? ORDER BY installed_rank")
        .param(version)
        .query(String.class)
        .list();
  }
}
