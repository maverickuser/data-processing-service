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
 * Test case I-DB-20 (decision 0038, LLD 28.5): V20 adds the ten term columns and {@code
 * schedule_repair}, widens the three reason lists, leaves every grant usable and the previous
 * release's writes working, rewrites no row, and applies nothing when its lock is held.
 */
class ScheduleRepairMigrationIT extends PostgresIntegrationTest {

  private static final String DATABASE = "schedule_repair";
  private static final String ISIN = "INE831R08076";

  private static final List<String> TERMS =
      List.of(
          "coupon_basis",
          "coupon_rate_text",
          "coupon_reset_text",
          "interest_frequency_text",
          "day_count_convention",
          "step_up_available",
          "step_down_available",
          "redemption_premium",
          "perpetual_in_nature",
          "instrument_description");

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
  void createDatabaseAtV19() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
    jdbc.sql("CREATE DATABASE " + DATABASE).update();
    url = serverUrl.replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
    database = JdbcClient.create(new DriverManagerDataSource(url, username, password));
    migrationTo("19").migrate();
    seedRows();
  }

  @AfterEach
  void dropDatabase() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
  }

  // I-DB-20
  @Test
  void addsTheColumnsWithoutRewritingARow() {
    final List<String> filesBefore = tableFiles();
    final List<String> rowsBefore = rowVersions();
    final Map<String, String> before = checks();

    assertThat(migrate()).endsWith("schemaVersion=20");

    assertThat(checks()).containsOnlyKeys(before.keySet().toArray(String[]::new));
    assertThat(tableFiles()).isEqualTo(filesBefore);
    assertThat(rowVersions()).isEqualTo(rowsBefore);
    assertThat(columns("securities")).containsAll(TERMS);
    assertThat(columns("security_yields")).contains("schedule_repair");
  }

  // I-DB-20: the reason is stored without a value only, for each figure
  @ParameterizedTest
  @ValueSource(strings = {"xirr", "street_yield", "vwap_yield"})
  void acceptsTheNewReasonWithoutAValueOnly(String figure) {
    migrate();

    assertThatCode(() -> set(figure, null, "SCHEDULE_DIFFERS_FROM_TERMS"))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> set(figure, "0.1", "SCHEDULE_DIFFERS_FROM_TERMS"))
        .hasMessageContaining("security_yields_" + figure + "_value_reason");
  }

  // I-DB-20: each function role reads or writes what it needs through its existing table grants
  @Test
  void existingGrantsCoverTheNewColumns() {
    migrate();

    for (String column : TERMS) {
      assertThat(may("processing_worker", "securities", column, "UPDATE")).isTrue();
      assertThat(may("processing_reader", "securities", column, "SELECT")).isTrue();
      assertThat(may("processing_yield_recompute", "securities", column, "SELECT")).isTrue();
    }
    assertThat(may("processing_worker", "security_yields", "schedule_repair", "UPDATE")).isTrue();
    assertThat(may("processing_reader", "security_yields", "schedule_repair", "SELECT")).isTrue();
    assertThat(may("processing_yield_recompute", "security_yields", "schedule_repair", "INSERT"))
        .isTrue();
  }

  // I-DB-20: the previous release's yield upsert, which names no new column, still works
  @Test
  void thePreviousReleaseStillUpsertsYields() {
    migrate();

    assertThatCode(
            () ->
                database
                    .sql(
                        "INSERT INTO securities_data.security_yields (isin, trade_date,"
                            + " exchange_name, calculation_version, settlement_date, xirr_reason,"
                            + " street_yield_reason, vwap_yield_reason, computed_at)"
                            + " VALUES (?, DATE '2026-12-18', 'BSE', 5, DATE '2026-12-21',"
                            + " 'MATURED', 'MATURED', 'MATURED', now())"
                            + " ON CONFLICT (isin, trade_date, exchange_name) DO UPDATE SET"
                            + " xirr_reason = excluded.xirr_reason")
                    .param(ISIN)
                    .update())
        .doesNotThrowAnyException();
  }

  // I-DB-20: a held lock fails the script within its ten seconds with nothing applied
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
    assertThat(columns("securities")).doesNotContainAnyElementsOf(TERMS);
    assertThat(migrate()).as("rerun once the lock is free").endsWith("schemaVersion=20");
  }

  private List<String> columns(String table) {
    return database
        .sql(
            "SELECT column_name FROM information_schema.columns"
                + " WHERE table_schema = 'securities_data' AND table_name = ?")
        .param(table)
        .query(String.class)
        .list();
  }

  private boolean may(String role, String table, String column, String privilege) {
    return database
        .sql("SELECT has_column_privilege(?, ?, ?, ?)")
        .param(role)
        .param("securities_data." + table)
        .param(column)
        .param(privilege)
        .query(Boolean.class)
        .single();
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
