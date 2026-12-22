package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.shared.adapter.database.MasterSecret;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Test case I-DB-08 (migration part): V16 applied by the migration function to a database at V15
 * that holds rows, as in production, adds its columns and table without rewriting a row (LLD
 * section 22.1). The shapes are checked in {@code SecuritiesSchemaIT}, the grants in {@code
 * FunctionRolesIT}.
 */
class BondPageDataMigrationIT extends PostgresIntegrationTest {

  private static final String DATABASE = "bond_page_data";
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
  void createDatabase() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
    jdbc.sql("CREATE DATABASE " + DATABASE).update();
    url = serverUrl.replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
    database = JdbcClient.create(new DriverManagerDataSource(url, username, password));
  }

  @AfterEach
  void dropDatabase() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
  }

  // I-DB-08
  @Test
  void addsTheColumnsAndTheTableToADatabaseAtV15WithoutRewritingARow() {
    migrateTo("15");
    seedRows();
    List<String> filesBefore = tableFiles();
    List<String> rowsBefore = rowVersions();

    String applied =
        new MigrationHandler(() -> migrationTo("16"), MigrationHandler::catalogOf)
            .handleRequest(Map.of(), new FixedLambdaContext());

    assertThat(applied).isEqualTo("applied migrations=1 schemaVersion=16");
    assertThat(tableFiles()).as("no table was rewritten").isEqualTo(filesBefore);
    assertThat(rowVersions()).as("no row was rewritten").isEqualTo(rowsBefore);
    assertThat(
            database
                .sql(
                    "SELECT security_name IS NULL AND industry_basic IS NULL"
                        + " AND subscription_opening_date IS NULL"
                        + " AND put_option_price_basis IS NULL FROM securities_data.securities")
                .query(Boolean.class)
                .single())
        .isTrue();
    assertThat(
            database
                .sql(
                    "SELECT count(*) FROM securities_data.security_daily_market_summaries"
                        + " WHERE security_short_name IS NULL")
                .query(Long.class)
                .single())
        .isEqualTo(2);
    assertThat(
            database
                .sql("SELECT count(*) FROM securities_data.security_guarantees")
                .query(Long.class)
                .single())
        .isZero();
  }

  private void seedRows() {
    database
        .sql(
            "INSERT INTO securities_data.securities (isin, issuer_name, created_at, updated_at)"
                + " VALUES (?, 'Acme Finance Ltd', now(), now())")
        .param(ISIN)
        .update();
    for (String date : List.of("2026-12-17", "2026-12-18")) {
      database
          .sql(
              "INSERT INTO securities_data.security_daily_market_summaries"
                  + " (isin, trade_date, exchange_name, close_price, source_request_id,"
                  + " source_file, source_location, created_at, updated_at)"
                  + " VALUES (?, ?::date, 'BSE', 101.25, gen_random_uuid(), 'f.csv', '2',"
                  + " now(), now())")
          .params(ISIN, date)
          .update();
    }
  }

  /** Each table's data file: a rewrite gives the table a new one. */
  private List<String> tableFiles() {
    return database
        .sql(
            "SELECT pg_relation_filenode(t)::text FROM unnest(ARRAY["
                + "'securities_data.securities'::regclass,"
                + " 'securities_data.security_daily_market_summaries'::regclass]) AS t")
        .query(String.class)
        .list();
  }

  /** Each row's position and creating transaction: an update or a rewrite changes them. */
  private List<String> rowVersions() {
    return database
        .sql(
            "SELECT ctid::text || ' ' || xmin::text FROM securities_data.securities"
                + " UNION ALL SELECT ctid::text || ' ' || xmin::text"
                + " FROM securities_data.security_daily_market_summaries ORDER BY 1")
        .query(String.class)
        .list();
  }

  /** The migration function's Flyway: the application's configuration, logged in as the master. */
  private Supplier<Flyway> masterFlyway() {
    return MigrationHandler.asMaster(
        applicationFlyway, url, () -> new MasterSecret(username, password));
  }

  private void migrateTo(String version) {
    migrationTo(version).migrate();
  }

  /** The migration function's Flyway, stopping at the given version (V17 is not under test). */
  private Flyway migrationTo(String version) {
    return Flyway.configure(applicationFlyway.getConfiguration().getClassLoader())
        .configuration(masterFlyway().get().getConfiguration())
        .target(version)
        .load();
  }
}
