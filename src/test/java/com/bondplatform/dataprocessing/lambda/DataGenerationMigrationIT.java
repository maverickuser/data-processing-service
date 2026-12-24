package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.shared.adapter.database.MasterSecret;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Test case I-DB-11: V18 applied by the migration function to a database at V17 with rows. */
class DataGenerationMigrationIT extends PostgresIntegrationTest {

  private static final String DATABASE = "data_generation";

  @Autowired private Flyway applicationFlyway;

  @Value("${spring.datasource.url}")
  private String serverUrl;

  @Value("${spring.datasource.username}")
  private String username;

  @Value("${spring.datasource.password}")
  private String password;

  @AfterEach
  void dropDatabase() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
  }

  // I-DB-11
  @Test
  void addsOneRowOfZeroWithItsGrantsAndChangesNoOtherTable() {
    jdbc.sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
    jdbc.sql("CREATE DATABASE " + DATABASE).update();
    String url = serverUrl.replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
    JdbcClient database = JdbcClient.create(new DriverManagerDataSource(url, username, password));
    Supplier<Flyway> flyway =
        MigrationHandler.asMaster(
            applicationFlyway, url, () -> new MasterSecret(username, password));
    Flyway.configure(applicationFlyway.getConfiguration().getClassLoader())
        .configuration(flyway.get().getConfiguration())
        .target("17")
        .load()
        .migrate();
    database
        .sql(
            "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                + " VALUES ('INE831R08076', now(), now())")
        .update();
    List<String> before = shape(database);

    String applied =
        new MigrationHandler(
                () ->
                    Flyway.configure(applicationFlyway.getConfiguration().getClassLoader())
                        .configuration(flyway.get().getConfiguration())
                        .target("18")
                        .load(),
                MigrationHandler::catalogOf)
            .handleRequest(Map.of(), new FixedLambdaContext());

    assertThat(applied).isEqualTo("applied migrations=1 schemaVersion=18");
    assertThat(shape(database)).isEqualTo(before);
    assertThat(
            database
                .sql("SELECT generation FROM securities_data.screener_data_generation")
                .query(Long.class)
                .list())
        .containsExactly(0L);
    for (String id : List.of("TRUE", "FALSE")) {
      assertThatThrownBy(
              () ->
                  database
                      .sql(
                          "INSERT INTO securities_data.screener_data_generation VALUES ("
                              + id
                              + ", 0)")
                      .update())
          .hasMessageContaining("violates");
    }
    assertThat(
            database
                .sql(
                    "SELECT grantee || ' ' || privilege_type FROM"
                        + " information_schema.role_table_grants WHERE table_name ="
                        + " 'screener_data_generation' AND grantee LIKE 'processing%' ORDER BY 1")
                .query(String.class)
                .list())
        .containsExactly("processing_reader SELECT", "processing_yield_recompute SELECT");
    assertThat(
            database
                .sql(
                    "SELECT grantee || ' ' || column_name FROM"
                        + " information_schema.column_privileges WHERE table_name ="
                        + " 'screener_data_generation' AND grantee LIKE 'processing%'"
                        + " AND privilege_type = 'UPDATE'")
                .query(String.class)
                .list())
        .containsExactly("processing_yield_recompute generation");
  }

  // I-DB-11: CREATE TABLE and GRANT wait for no existing table's lock, so the setting is read
  @Test
  void theScriptSetsTenSecondLockTimeout() throws IOException {
    assertThat(
            new ClassPathResource("db/migration/V18__create_screener_data_generation.sql")
                .getContentAsString(StandardCharsets.UTF_8))
        .contains("SET LOCAL lock_timeout = '10s';");
  }

  /** Every other table's columns, data file and grants, and the securities row's version. */
  private static List<String> shape(JdbcClient database) {
    return database
        .sql(
            """
            SELECT table_schema || '.' || table_name || ' ' || column_name || ' ' || data_type
              FROM information_schema.columns
             WHERE table_schema IN ('securities_data', 'data_processing')
               AND table_name NOT IN ('screener_data_generation', 'flyway_schema_history')
            UNION ALL
            SELECT grantee || ' ' || table_name || ' ' || privilege_type
              FROM information_schema.role_table_grants
             WHERE grantee LIKE 'processing%' AND table_name <> 'screener_data_generation'
            UNION ALL
            SELECT ctid::text || ' ' || xmin::text FROM securities_data.securities
            ORDER BY 1
            """)
        .query(String.class)
        .list();
  }
}
