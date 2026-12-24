package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Test case I-DB-09 (migration part): V17 applied by the migration function to a database at V16
 * that holds rows, as in production, rewrites no row and leaves the existing yield records without
 * a basis; and a lock it cannot get within its 10-second {@code lock_timeout} rolls the whole
 * script back (LLD sections 22.1 and 26.2). The shapes are checked in {@code SecuritiesSchemaIT},
 * the grants in {@code FunctionRolesIT} and {@code BondYieldStorageIT}.
 */
class PriceBasisMigrationIT extends PostgresIntegrationTest {

  private static final String DATABASE = "price_basis";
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
  void createDatabaseAtV16() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
    jdbc.sql("CREATE DATABASE " + DATABASE).update();
    url = serverUrl.replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
    database = JdbcClient.create(new DriverManagerDataSource(url, username, password));
    migrationTo("16").migrate();
    seedRows();
  }

  @AfterEach
  void dropDatabase() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
  }

  // I-DB-09
  @Test
  void addsTheTablesAndColumnsWithoutRewritingARowAndLeavesRecordsWithoutABasis() {
    List<String> filesBefore = tableFiles();
    List<String> rowsBefore = rowVersions();

    String applied =
        new MigrationHandler(() -> migrationTo("18"), MigrationHandler::catalogOf)
            .handleRequest(Map.of(), new FixedLambdaContext());

    assertThat(applied).isEqualTo("applied migrations=2 schemaVersion=18");
    assertThat(tableFiles()).as("no table was rewritten").isEqualTo(filesBefore);
    assertThat(rowVersions()).as("no row was rewritten").isEqualTo(rowsBefore);
    assertThat(
            database
                .sql(
                    "SELECT price_basis IS NULL AND price_basis_source IS NULL"
                        + " FROM securities_data.security_yields")
                .query(Boolean.class)
                .single())
        .isTrue();
    assertThat(tableCount()).isEqualTo(2);
  }

  // I-DB-09, AC-1 failure mode: nothing is applied when a lock is not granted
  @Test
  void lockNotGrantedWithinTheTimeoutRollsTheWholeScriptBack() throws SQLException {
    try (Connection holder = DriverManager.getConnection(url, username, password);
        Statement statement = holder.createStatement()) {
      holder.setAutoCommit(false);
      // A reader of the yield table, as a long running query would be: ALTER TABLE must wait.
      statement.execute("SELECT count(*) FROM securities_data.security_yields");
      MigrationHandler handler =
          new MigrationHandler(() -> migrationTo("18"), MigrationHandler::catalogOf);

      assertThatThrownBy(() -> handler.handleRequest(Map.of(), new FixedLambdaContext()))
          .isInstanceOf(FlywayException.class)
          .rootCause()
          .hasMessageContaining("lock timeout");
      holder.rollback();
    }

    assertThat(tableCount()).as("the two new tables were rolled back too").isZero();
    assertThat(
            database
                .sql(
                    "SELECT count(*) FROM information_schema.columns WHERE table_name ="
                        + " 'security_yields' AND column_name LIKE 'price_basis%'")
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            new MigrationHandler(() -> migrationTo("18"), MigrationHandler::catalogOf)
                .handleRequest(Map.of(), new FixedLambdaContext()))
        .as("rerun once the lock is free")
        .isEqualTo("applied migrations=2 schemaVersion=18");
  }

  private long tableCount() {
    return database
        .sql(
            "SELECT count(*) FROM information_schema.tables WHERE table_name IN"
                + " ('security_reported_trade_summaries', 'security_price_bases')")
        .query(Long.class)
        .single();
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
