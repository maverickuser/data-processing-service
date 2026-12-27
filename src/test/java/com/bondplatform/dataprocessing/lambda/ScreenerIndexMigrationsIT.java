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
  private static final String LISTING_INSERT =
      "INSERT INTO securities_data.security_listings (id, isin, exchange_name, source_request_id,"
          + " source_file, source_location, first_recorded_at) VALUES (gen_random_uuid(), '"
          + ISIN
          + "', 'NSE', gen_random_uuid(), 'f.json', '$.x', now())";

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

    // Only V12 to V14 run beside the writer: V16's ALTER TABLEs lock the securities and the
    // summaries exclusively in one transaction and can deadlock with a concurrent write, which
    // the deploy rule for V16 (no job queued or processing, LLD 22.1) excludes.
    MigrationHandler indexesOnly =
        new MigrationHandler(() -> migrationTo("14"), MigrationHandler::catalogOf);
    String applied;
    try {
      applied =
          assertTimeoutPreemptively(
              HARD_TIMEOUT,
              () -> indexesOnly.handleRequest(Map.of(), new FixedLambdaContext()),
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
        .as("the later migrations follow")
        .isEqualTo("applied migrations=7 schemaVersion=21");
    assertThat(migration.handleRequest(Map.of(), new FixedLambdaContext()))
        .as("re-running migrate changes nothing")
        .isEqualTo("applied migrations=0 schemaVersion=21");
    assertThat(indexIds()).isEqualTo(built);
  }

  // I-DB-06
  @Test
  void anIndexLeftInvalidByACancelledBuildFailsTheMigration() throws SQLException {
    migration.handleRequest(Map.of(), new FixedLambdaContext());
    insertSecurity();

    leaveInvalid(OTHER_INDEX, LISTING_INSERT, "security_listings (listing_date)");

    assertThatThrownBy(() -> migration.handleRequest(Map.of(), new FixedLambdaContext()))
        .isInstanceOf(IllegalStateException.class)
        .as("the check before migrating finds it; the one after is unit-tested")
        .hasMessageStartingWith("Invalid index before migration, nothing migrated: " + OTHER_INDEX);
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
    assertThat(masterFlyway().get().validateWithResult().getAllErrorMessages())
        .as("Flyway itself refuses to migrate past the failed entry until it is repaired")
        .contains("Detected failed migration to version 12");
    assertThatThrownBy(() -> migration.handleRequest(Map.of(), new FixedLambdaContext()))
        .as("until repaired, the invocation stops before migrating and drops nothing")
        .isInstanceOf(IllegalStateException.class)
        .hasMessageStartingWith("Invalid index before migration, nothing migrated: " + V12_INDEX);
    assertThat(invalidIndexes()).containsExactly(V12_INDEX);
    leaveInvalid(OTHER_INDEX, LISTING_INSERT, "security_listings (listing_date)");

    String repaired = migration.handleRequest(Map.of("repair", true), new FixedLambdaContext());

    assertThat(repaired)
        .isEqualTo(
            "repaired droppedIndexes="
                + V12_INDEX
                + " removedMigrations=12 alignedMigrations=none");
    assertThat(history("12")).as("repair removes the failed entry").isEmpty();
    assertThat(invalidIndexes())
        .as("an index outside V12 to V14 is never dropped")
        .containsExactly(OTHER_INDEX);
    assertThat(indexId(V13_INDEX)).as("a valid index is never dropped").isEqualTo(v13Before);
    // The operator's own cleanup of the unrelated index, so the check can pass.
    database.sql("DROP INDEX " + OTHER_INDEX).update();

    assertThat(migration.handleRequest(Map.of(), new FixedLambdaContext()))
        .isEqualTo("applied migrations=10 schemaVersion=21");
    assertThat(history("12")).containsExactly("12 success=true");
    assertThat(invalidIndexes()).isEmpty();
    assertThat(validIndexes()).containsExactlyInAnyOrder(V12_INDEX, V13_INDEX, V14_INDEX);
    assertThat(indexId(V13_INDEX)).as("IF NOT EXISTS skipped the built index").isEqualTo(v13Before);
  }

  // Review R1: an index left invalid before Flyway recorded its script (a timed-out or terminated
  // invocation) stops the next migration before V12 is applied, so repair can rebuild it
  @Test
  void anIndexLeftInvalidBeforeItsScriptWasRecordedIsRebuiltAfterRepair() throws SQLException {
    migrateTo("11");
    insertSecurity();
    leaveInvalid(
        V12_INDEX,
        summaryInsert(1),
        "security_daily_market_summaries (isin, trade_date DESC)"
            + " INCLUDE (close_price, face_value, traded_volume, security_code)"
            + " WHERE exchange_name = 'BSE'");
    assertThat(history("12")).isEmpty();

    assertThatThrownBy(() -> migration.handleRequest(Map.of(), new FixedLambdaContext()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageStartingWith("Invalid index before migration, nothing migrated: " + V12_INDEX);
    assertThat(history("12")).as("V12 stays pending").isEmpty();

    assertThat(migration.handleRequest(Map.of("repair", true), new FixedLambdaContext()))
        .isEqualTo(
            "repaired droppedIndexes="
                + V12_INDEX
                + " removedMigrations=none alignedMigrations=none");
    assertThat(migration.handleRequest(Map.of(), new FixedLambdaContext()))
        .isEqualTo("applied migrations=10 schemaVersion=21");
    assertThat(history("12")).containsExactly("12 success=true");
    assertThat(invalidIndexes()).isEmpty();
    assertThat(validIndexes()).containsExactlyInAnyOrder(V12_INDEX, V13_INDEX, V14_INDEX);
  }

  // Review R2: repair never realigns the checksum of an applied migration
  @Test
  void repairIsRefusedWhenAnAppliedMigrationNoLongerMatchesItsChecksum() throws SQLException {
    migrateTo("11");
    insertSecurity();
    failV12Build();
    database
        .sql(
            "UPDATE data_processing.flyway_schema_history SET checksum = checksum + 1"
                + " WHERE version = '3'")
        .update();
    final int tampered = v3Checksum();

    assertThatThrownBy(
            () -> migration.handleRequest(Map.of("repair", true), new FixedLambdaContext()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Repair refused")
        .hasMessageContaining("3 CHECKSUM_MISMATCH");
    assertThat(history("12")).as("nothing was repaired").containsExactly("12 success=false");
    assertThat(invalidIndexes()).as("nothing was dropped").containsExactly(V12_INDEX);
    assertThat(v3Checksum()).as("the edited entry is not realigned").isEqualTo(tampered);
  }

  /** The migration function's Flyway: the application's configuration, logged in as the master. */
  private Supplier<Flyway> masterFlyway() {
    return MigrationHandler.asMaster(
        applicationFlyway, url, () -> new MasterSecret(username, password));
  }

  private void migrateTo(String version) {
    migrationTo(version).migrate();
  }

  /** The migration function's Flyway, stopping at the given version. */
  private Flyway migrationTo(String version) {
    return Flyway.configure(applicationFlyway.getConfiguration().getClassLoader())
        .configuration(masterFlyway().get().getConfiguration())
        .target(version)
        .load();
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

  /**
   * Cancels a concurrent build mid-way, leaving the index invalid: the build waits for another
   * session's open write to its table until a 1-second statement timeout cancels it.
   *
   * @param index the schema-qualified index to leave invalid
   * @param write the open write that the build waits for
   * @param definition the table and columns, as in {@code CREATE INDEX ... ON}
   */
  private void leaveInvalid(String index, String write, String definition) throws SQLException {
    try (Connection writer = openTransaction();
        Connection builder = DriverManager.getConnection(url, username, password)) {
      execute(writer, write);
      execute(builder, "SET statement_timeout = '1s'");
      assertThatThrownBy(
              () ->
                  execute(
                      builder,
                      "CREATE INDEX CONCURRENTLY "
                          + index.substring(index.indexOf('.') + 1)
                          + " ON securities_data."
                          + definition))
          .hasMessageContaining("statement timeout");
      writer.rollback();
    }
    assertThat(invalidIndexes()).contains(index);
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

  private int v3Checksum() {
    return database
        .sql("SELECT checksum FROM data_processing.flyway_schema_history WHERE version = '3'")
        .query(Integer.class)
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
