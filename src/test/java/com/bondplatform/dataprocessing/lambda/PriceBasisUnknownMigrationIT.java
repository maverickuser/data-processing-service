package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.shared.adapter.database.MasterSecret;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Test case I-DB-21 (decision 0041): V21 widens the reason checks and the value-with-reason checks
 * of {@code security_yields} to {@code PRICE_BASIS_UNKNOWN}; it rewrites no row.
 */
class PriceBasisUnknownMigrationIT extends PostgresIntegrationTest {

  private static final String DATABASE = "basis_unknown";
  private static final String ISIN = "INE831R08076";

  @Autowired private Flyway applicationFlyway;

  @Value("${spring.datasource.url}")
  private String serverUrl;

  @Value("${spring.datasource.username}")
  private String username;

  @Value("${spring.datasource.password}")
  private String password;

  private String url = "";
  private JdbcClient database = JdbcClient.create(new DriverManagerDataSource());

  @BeforeEach
  void createDatabaseAtV20() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
    jdbc.sql("CREATE DATABASE " + DATABASE).update();
    url = serverUrl.replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
    database = JdbcClient.create(new DriverManagerDataSource(url, username, password));
    migrationTo("20").migrate();
    seedRows();
  }

  @AfterEach
  void dropDatabase() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
  }

  // I-DB-21
  @Test
  void widensTheChecksWithoutRewritingARow() {
    final List<String> filesBefore = tableFiles();
    final List<String> rowsBefore = rowVersions();
    final Map<String, String> before = checks();

    assertThat(migrate()).endsWith("schemaVersion=21");

    assertThat(checks()).containsOnlyKeys(before.keySet().toArray(String[]::new));
    assertThat(tableFiles()).isEqualTo(filesBefore);
    assertThat(rowVersions()).isEqualTo(rowsBefore);
  }

  // I-DB-21
  @ParameterizedTest
  @ValueSource(strings = {"xirr", "street_yield", "vwap_yield"})
  void acceptsTheReasonWithAndWithoutAValue(String figure) {
    assertThatThrownBy(() -> set(figure, null, "PRICE_BASIS_UNKNOWN"))
        .hasMessageContaining("security_yields_" + figure);

    migrate();

    assertThatCode(() -> set(figure, "0.0059", "PRICE_BASIS_UNKNOWN")).doesNotThrowAnyException();
    assertThatCode(() -> set(figure, null, "PRICE_BASIS_UNKNOWN")).doesNotThrowAnyException();
    assertThatThrownBy(() -> set(figure, "0.0059", "NOT_CONVERGED"))
        .hasMessageContaining("security_yields_" + figure + "_value_reason");
  }

  // I-DB-21: a held lock fails the script with nothing applied
  @Test
  void lockNotGrantedRollsTheWholeScriptBack() throws SQLException {
    final Map<String, String> before = checks();
    try (Connection holder = DriverManager.getConnection(url, username, password);
        Statement statement = holder.createStatement()) {
      holder.setAutoCommit(false);
      statement.execute("SELECT count(*) FROM securities_data.security_yields");

      assertThatThrownBy(this::migrate)
          .isInstanceOf(FlywayException.class)
          .rootCause()
          .isInstanceOfSatisfying(
              SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("55P03"));
      holder.rollback();
    }

    assertThat(checks()).isEqualTo(before);
    assertThat(migrate()).as("rerun once the lock is free").endsWith("schemaVersion=21");
  }

  private String migrate() {
    return new MigrationHandler(masterFlyway(), MigrationHandler::catalogOf)
        .handleRequest(Map.of(), new FixedLambdaContext());
  }

  private void set(String figure, @Nullable String value, String reason) {
    database
        .sql(
            "UPDATE securities_data.security_yields SET "
                + figure
                + " = CAST(:value AS NUMERIC), "
                + figure
                + "_reason = :reason")
        .param("value", value)
        .param("reason", reason)
        .update();
  }

  private Map<String, String> checks() {
    return database
        .sql(
            "SELECT conname, pg_get_constraintdef(oid) FROM pg_constraint WHERE contype = 'c'"
                + " AND conrelid = 'securities_data.security_yields'::regclass")
        .query((row, number) -> Map.entry(row.getString(1), row.getString(2)))
        .list()
        .stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  private void seedRows() {
    database
        .sql(
            "INSERT INTO securities_data.securities (isin, issuer_name, created_at, updated_at)"
                + " VALUES (?, 'Acme Finance Ltd', now(), now())")
        .param(ISIN)
        .update();
    database
        .sql(
            "INSERT INTO securities_data.security_daily_market_summaries"
                + " (isin, trade_date, exchange_name, close_price, source_request_id,"
                + " source_file, source_location, created_at, updated_at)"
                + " VALUES (?, DATE '2026-12-18', 'BSE', 101.25, gen_random_uuid(), 'f.csv', '2',"
                + " now(), now())")
        .param(ISIN)
        .update();
    database
        .sql(
            "INSERT INTO securities_data.security_yields (isin, trade_date, exchange_name,"
                + " calculation_version, settlement_date, xirr_reason, street_yield_reason,"
                + " vwap_yield_reason, computed_at) VALUES (?, DATE '2026-12-18', 'BSE', 1,"
                + " DATE '2026-12-21', 'NO_PRICE', 'NO_PRICE', 'NO_PRICE', now())")
        .param(ISIN)
        .update();
  }

  /** Each table's data file: a rewrite gives the table a new one. */
  private List<String> tableFiles() {
    return database
        .sql(
            "SELECT pg_relation_filenode(t)::text FROM unnest(ARRAY["
                + "'securities_data.securities'::regclass,"
                + " 'securities_data.security_daily_market_summaries'::regclass,"
                + " 'securities_data.security_yields'::regclass]) AS t")
        .query(String.class)
        .list();
  }

  /** Each row's position and creating transaction: an update or a rewrite changes them. */
  private List<String> rowVersions() {
    return database
        .sql(
            "SELECT ctid::text || ' ' || xmin::text FROM securities_data.securities"
                + " UNION ALL SELECT ctid::text || ' ' || xmin::text"
                + " FROM securities_data.security_daily_market_summaries"
                + " UNION ALL SELECT ctid::text || ' ' || xmin::text"
                + " FROM securities_data.security_yields ORDER BY 1")
        .query(String.class)
        .list();
  }

  /** The migration function's Flyway: the application's configuration, logged in as the master. */
  private Supplier<Flyway> masterFlyway() {
    return MigrationHandler.asMaster(
        applicationFlyway, url, () -> new MasterSecret(username, password));
  }

  private Flyway migrationTo(String version) {
    return Flyway.configure(applicationFlyway.getConfiguration().getClassLoader())
        .configuration(masterFlyway().get().getConfiguration())
        .target(version)
        .load();
  }
}
