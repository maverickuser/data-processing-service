package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.shared.adapter.database.IndexCatalog;
import com.bondplatform.dataprocessing.shared.adapter.database.JdbcIndexCatalog;
import com.bondplatform.dataprocessing.shared.adapter.database.MasterSecret;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.CoreErrorCode;
import org.flywaydb.core.api.ErrorDetails;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.output.MigrateResult;
import org.flywaydb.core.api.output.RepairOutput;
import org.flywaydb.core.api.output.RepairResult;
import org.flywaydb.core.api.output.ValidateOutput;
import org.flywaydb.core.api.output.ValidateResult;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;

class MigrationHandlerTest {

  private static final String SECRET_ARN =
      "arn:aws:secretsmanager:ap-south-1:123456789012:secret:rds!db-1";
  private static final String V12_INDEX =
      "securities_data.security_daily_market_summaries_bse_by_isin";
  private static final String V13_INDEX =
      "securities_data.security_cash_flows_interest_by_due_date";

  private final Flyway flyway = mock(Flyway.class);
  private final RecordingCatalog catalog = new RecordingCatalog();
  private final MigrationHandler handler = new MigrationHandler(() -> flyway, given -> catalog);

  @Test
  void reportsHowManyMigrationsRanAndTheVersionReached() {
    when(flyway.migrate()).thenReturn(result("3", "5", 2));

    assertThat(handler.handleRequest(Map.of(), new FixedLambdaContext()))
        .isEqualTo("applied migrations=2 schemaVersion=5");
  }

  @Test
  void reportsTheCurrentVersionWhenNothingWasPending() {
    when(flyway.migrate()).thenReturn(result("5", null, 0));

    assertThat(handler.handleRequest(Map.of(), new FixedLambdaContext()))
        .isEqualTo("applied migrations=0 schemaVersion=5");
  }

  @Test
  void reportsNoneWhenTheDatabaseHasNoVersionAtAll() {
    when(flyway.migrate()).thenReturn(result(null, null, 0));

    assertThat(handler.handleRequest(Map.of(), new FixedLambdaContext()))
        .isEqualTo("applied migrations=0 schemaVersion=none");
  }

  @Test
  void failedMigrationFailsTheInvocation() {
    when(flyway.migrate()).thenThrow(new FlywayException("checksum mismatch"));

    assertThatThrownBy(() -> handler.handleRequest(Map.of(), new FixedLambdaContext()))
        .isInstanceOf(FlywayException.class);
    assertThat(catalog.reads).as("only the check before migrating ran").isEqualTo(1);
  }

  // I-DB-06 (the check's logic; the IT leaves a real index invalid)
  @Test
  void anInvalidIndexAfterMigrationFailsTheInvocationNamingEveryInvalidIndex() {
    when(flyway.migrate())
        .thenAnswer(
            invocation -> {
              catalog.invalid.addAll(List.of(V12_INDEX, "data_processing.some_other_index"));
              return result("11", "14", 3);
            });

    assertThatThrownBy(() -> handler.handleRequest(Map.of(), new FixedLambdaContext()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageStartingWith(
            "Migration left an invalid index: " + V12_INDEX + ", data_processing.some_other_index")
        .hasMessageContaining("If no build of it is still running (LLD section 22.1)");
    assertThat(catalog.dropped).isEmpty();
    verify(flyway, never()).repair();
  }

  // Review R1: an invalid index found before migrating stops the migration, so its script stays
  // pending and repair can rebuild it
  @Test
  void anInvalidIndexBeforeMigrationFailsTheInvocationWithoutMigrating() {
    catalog.invalid.add(V12_INDEX);

    assertThatThrownBy(
            () -> handler.handleRequest(Map.of("repair", false), new FixedLambdaContext()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageStartingWith("Invalid index before migration, nothing migrated: " + V12_INDEX)
        .hasMessageEndingWith(
            ". If no build of it is still running (LLD section 22.1), rerun the deploy workflow"
                + " with repair_screener_indexes set");
    verify(flyway, never()).migrate();
    verify(flyway, never()).repair();
    assertThat(catalog.dropped).isEmpty();
  }

  // I-DB-07 (the mode's logic; the IT repairs a real failed build)
  @Test
  void repairDropsOnlyInvalidScreenerIndexesThenRepairsTheHistoryWithoutMigrating() {
    catalog.invalid.addAll(List.of("data_processing.some_other_index", V12_INDEX, V13_INDEX));
    when(flyway.validateWithResult())
        .thenReturn(validation(finding("12", CoreErrorCode.FAILED_VERSIONED_MIGRATION)));
    RepairResult repaired = new RepairResult("12.4.0", "data_processing");
    repaired.migrationsRemoved =
        List.of(new RepairOutput("12", "index bse summaries by isin", "V12.sql"));
    when(flyway.repair()).thenReturn(repaired);

    assertThat(handler.handleRequest(Map.of("repair", true), new FixedLambdaContext()))
        .isEqualTo(
            "repaired droppedIndexes="
                + V12_INDEX
                + ","
                + V13_INDEX
                + " removedMigrations=12 alignedMigrations=none");
    assertThat(catalog.dropped).containsExactly(V12_INDEX, V13_INDEX);
    verify(flyway, never()).migrate();
  }

  @Test
  void repairWithNothingToRepairSaysSo() {
    when(flyway.validateWithResult()).thenReturn(validation());
    when(flyway.repair()).thenReturn(new RepairResult("12.4.0", "data_processing"));

    assertThat(handler.handleRequest(Map.of("repair", true), new FixedLambdaContext()))
        .isEqualTo("repaired droppedIndexes=none removedMigrations=none alignedMigrations=none");
  }

  // Review R2: repair never realigns an applied migration's checksum
  @Test
  void repairIsRefusedBeforeTouchingAnythingWhenAnAppliedMigrationChanged() {
    catalog.invalid.add(V12_INDEX);
    when(flyway.validateWithResult())
        .thenReturn(
            validation(
                finding("12", CoreErrorCode.FAILED_VERSIONED_MIGRATION),
                finding("10", CoreErrorCode.CHECKSUM_MISMATCH)));

    assertThatThrownBy(
            () -> handler.handleRequest(Map.of("repair", true), new FixedLambdaContext()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Repair refused")
        .hasMessageContaining("10 CHECKSUM_MISMATCH");
    assertThat(catalog.dropped).isEmpty();
    verify(flyway, never()).repair();
  }

  // Review R2: should repair still change more than the gate allowed, the deployment stops
  @Test
  void repairThatAlignedAnAppliedMigrationFailsTheInvocation() {
    when(flyway.validateWithResult()).thenReturn(validation());
    RepairResult repaired = new RepairResult("12.4.0", "data_processing");
    repaired.migrationsAligned = List.of(new RepairOutput("10", "remove", "V10.sql"));
    when(flyway.repair()).thenReturn(repaired);

    assertThatThrownBy(
            () -> handler.handleRequest(Map.of("repair", true), new FixedLambdaContext()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("aligned 10");
  }

  @Test
  void repairFieldThatIsNotBooleanIsRefusedBeforeTheDatabaseIsTouched() {
    assertThatThrownBy(
            () -> handler.handleRequest(Map.of("repair", "true"), new FixedLambdaContext()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("The migration event's repair field must be true or false");
    verifyNoInteractions(flyway);
    assertThat(catalog.reads).isZero();
  }

  @Test
  void migratesWithTheConfiguredLoginWhenNoMasterSecretIsNamed() {
    assertThat(
            MigrationHandler.migratingFlyway(
                    context(flyway, ""),
                    (environment, arn) -> {
                      throw new AssertionError("no secret is read");
                    })
                .get())
        .isSameAs(flyway);
  }

  @Test
  void readsTheNamedMasterSecretOnlyWhenTheMigrationRuns() {
    List<String> reads = new ArrayList<>();

    Supplier<Flyway> migrating =
        MigrationHandler.migratingFlyway(
            context(flyway, SECRET_ARN),
            (environment, arn) ->
                () -> {
                  reads.add(arn);
                  throw new IllegalStateException("The master secret has no username or password");
                });

    assertThat(reads).isEmpty();
    assertThatThrownBy(migrating::get).hasMessageContaining("no username or password");
    assertThat(reads).containsExactly(SECRET_ARN);
    verify(flyway, never()).migrate();
  }

  @Test
  void theMasterFlywayKeepsTheSessionLevelLockAndLogsInAsTheMaster() {
    Flyway configured =
        Flyway.configure().dataSource("jdbc:postgresql://db.internal.example/x", "app", "").load();
    configured
        .getConfiguration()
        .getPluginRegister()
        .getExact(PostgreSQLConfigurationExtension.class)
        .setTransactionalLock(false);

    Flyway master =
        MigrationHandler.asMaster(
                configured,
                "jdbc:postgresql://db.internal.example/x",
                () -> new MasterSecret("master", "secret"))
            .get();

    assertThat(
            master
                .getConfiguration()
                .getPluginRegister()
                .getExact(PostgreSQLConfigurationExtension.class)
                .isTransactionalLock())
        .isFalse();
    assertThat(master.getConfiguration().getUser()).isEqualTo("master");
  }

  @Test
  void theIndexCatalogReadsTheDatabaseFlywayLogsInTo() {
    Flyway configured =
        Flyway.configure().dataSource("jdbc:postgresql://db.internal.example/x", "app", "").load();

    assertThat(MigrationHandler.catalogOf(configured)).isInstanceOf(JdbcIndexCatalog.class);
  }

  @Test
  void secretsManagerIsNotCalledUntilTheSecretIsRead() {
    MockEnvironment environment =
        new MockEnvironment().withProperty("data-processing.database.region", "ap-south-1");

    assertThat(MigrationHandler.secretsManager(environment, SECRET_ARN)).isNotNull();
  }

  private static ConfigurableApplicationContext context(Flyway flyway, String secretArn) {
    ConfigurableApplicationContext context = mock(ConfigurableApplicationContext.class);
    when(context.getBean(Flyway.class)).thenReturn(flyway);
    when(context.getEnvironment())
        .thenReturn(
            new MockEnvironment()
                .withProperty("data-processing.database.master-secret-arn", secretArn)
                .withProperty("data-processing.database.region", "ap-south-1")
                .withProperty("spring.flyway.url", "jdbc:postgresql://db.internal.example/x"));
    return context;
  }

  /** Flyway leaves the target version unset when nothing ran. */
  private static MigrateResult result(
      @Nullable String initial, @Nullable String target, int executed) {
    MigrateResult result =
        new MigrateResult("11", "data_processing", "data_processing", "PostgreSQL");
    result.initialSchemaVersion = initial;
    result.targetSchemaVersion = target;
    result.migrationsExecuted = executed;
    return result;
  }

  private static ValidateResult validation(ValidateOutput... findings) {
    return new ValidateResult(
        "12.4.0", "data_processing", null, findings.length == 0, 14, List.of(findings), List.of());
  }

  private static ValidateOutput finding(String version, CoreErrorCode code) {
    return new ValidateOutput(
        version, "migration", "V" + version + ".sql", new ErrorDetails(code, ""));
  }

  /** Holds a fixed list of invalid indexes and records what is dropped. */
  private static final class RecordingCatalog implements IndexCatalog {

    final List<String> invalid = new ArrayList<>();
    final List<String> dropped = new ArrayList<>();
    int reads;

    @Override
    public List<String> invalidIndexes() {
      reads++;
      return List.copyOf(invalid);
    }

    @Override
    public void dropConcurrently(String qualifiedIndexName) {
      dropped.add(qualifiedIndexName);
    }
  }
}
