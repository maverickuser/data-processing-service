package com.bondplatform.dataprocessing.lambda;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.bondplatform.dataprocessing.DataProcessingApplication;
import com.bondplatform.dataprocessing.shared.adapter.database.IndexCatalog;
import com.bondplatform.dataprocessing.shared.adapter.database.JdbcIndexCatalog;
import com.bondplatform.dataprocessing.shared.adapter.database.MasterSecret;
import com.bondplatform.dataprocessing.shared.adapter.database.RepairableHistory;
import com.bondplatform.dataprocessing.shared.adapter.database.ScreenerIndexRepair;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.Configuration;
import org.flywaydb.core.api.output.MigrateResult;
import org.flywaydb.core.api.output.RepairResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;

/**
 * Lambda entry point for the migration function, invoked by the deployment workflow before the new
 * code version takes traffic (LLD sections 18, 22.1 and 23.6).
 *
 * <ul>
 *   <li>An event without {@code "repair": true}, such as {@code {}}, applies the pending Flyway
 *       migrations. It fails the invocation, naming the index, if any index of the service's two
 *       schemas is {@code INVALID}, before migrating (nothing is then migrated) and after. A failed
 *       concurrent build leaves such an index behind.
 *   <li>{@code {"repair": true}} only repairs, and only when the schema history needs nothing but
 *       the removal of failed V12 to V14 entries: it drops the invalid V12 to V14 indexes
 *       concurrently and runs Flyway {@code repair}. The workflow's {@code migrate} that follows
 *       rebuilds them.
 * </ul>
 *
 * <p>Any failure propagates, so the invocation fails and the deployment stops before the live
 * aliases move. The migrations run when the function is invoked, never while it initializes: with
 * SnapStart, initialization happens when a version is published, before the workflow decides to
 * migrate.
 */
public class MigrationHandler implements RequestHandler<Map<String, Object>, String> {

  private static final Logger LOG = LoggerFactory.getLogger(MigrationHandler.class);

  private final Supplier<Flyway> flyway;
  private final Function<Flyway, IndexCatalog> catalogs;

  /** Used by Lambda: starts the application context without a web server. */
  public MigrationHandler() {
    this(migratingFlyway(start(), MigrationHandler::secretsManager), MigrationHandler::catalogOf);
  }

  /**
   * Creates a handler.
   *
   * @param flyway gives the Flyway to run, logged in as the migrating user, at each invocation
   * @param catalogs gives the index catalog of the database that Flyway logs in to
   */
  MigrationHandler(Supplier<Flyway> flyway, Function<Flyway, IndexCatalog> catalogs) {
    this.flyway = flyway;
    this.catalogs = catalogs;
  }

  /**
   * Migrates, or repairs when the event holds {@code "repair": true}.
   *
   * @throws IllegalArgumentException if the event's {@code repair} field is not a boolean
   * @throws IllegalStateException if an index is invalid before or after the migration, or the
   *     schema history needs more repair than removing failed V12 to V14 entries
   */
  @Override
  public String handleRequest(Map<String, Object> event, Context context) {
    boolean repair = repairRequested(event);
    Flyway migrating = flyway.get();
    IndexCatalog catalog = catalogs.apply(migrating);
    return repair ? repair(migrating, catalog) : migrate(migrating, catalog);
  }

  private static String migrate(Flyway flyway, IndexCatalog catalog) {
    // Checked first too: an index left invalid before Flyway recorded its script would otherwise be
    // skipped by IF NOT EXISTS and its script recorded as applied, so repair could never rebuild
    // it.
    requireNoInvalidIndex(catalog, "Invalid index before migration, nothing migrated: ");
    MigrateResult result = flyway.migrate();
    String version =
        Objects.requireNonNullElse(
            result.targetSchemaVersion, Objects.toString(result.initialSchemaVersion, "none"));
    LOG.info(
        "Migrations applied, migrationsExecuted={}, schemaVersion={}",
        result.migrationsExecuted,
        version);
    requireNoInvalidIndex(catalog, "Migration left an invalid index: ");
    return "applied migrations=" + result.migrationsExecuted + " schemaVersion=" + version;
  }

  private static void requireNoInvalidIndex(IndexCatalog catalog, String problem) {
    List<String> invalid = catalog.invalidIndexes();
    if (!invalid.isEmpty()) {
      LOG.error("Invalid indexes, indexes={}", invalid);
      throw new IllegalStateException(
          problem
              + String.join(", ", invalid)
              + ". If no build of it is still running (LLD section 22.1), rerun the deploy"
              + " workflow with repair_screener_indexes set");
    }
  }

  private static String repair(Flyway flyway, IndexCatalog catalog) {
    RepairableHistory.requireOnlyFailedScreenerMigrations(flyway.validateWithResult());
    List<String> dropped = new ScreenerIndexRepair(catalog).dropInvalidIndexes();
    RepairResult repaired = flyway.repair();
    String removed = RepairableHistory.versions(repaired.migrationsRemoved);
    String aligned = RepairableHistory.versions(repaired.migrationsAligned);
    LOG.info(
        "Screener indexes repaired, droppedIndexes={}, removedMigrations={}, alignedMigrations={}",
        dropped,
        removed,
        aligned);
    RepairableHistory.requireOnlyScreenerChanges(repaired);
    return "repaired droppedIndexes="
        + (dropped.isEmpty() ? "none" : String.join(",", dropped))
        + " removedMigrations="
        + removed
        + " alignedMigrations="
        + aligned;
  }

  /**
   * Returns whether the event asks for repair mode: {@code true} only for {@code "repair": true}; a
   * missing or {@code false} field migrates.
   *
   * @throws IllegalArgumentException if the field holds anything but a boolean
   */
  static boolean repairRequested(Map<String, Object> event) {
    Object repair = event.get("repair");
    if (repair == null || repair instanceof Boolean) {
      return Boolean.TRUE.equals(repair);
    }
    throw new IllegalArgumentException("The migration event's repair field must be true or false");
  }

  /** Starts the application context with Flyway configured but not yet migrating. */
  static ConfigurableApplicationContext start() {
    return new SpringApplicationBuilder(DataProcessingApplication.class)
        .web(WebApplicationType.NONE)
        .initializers(MigrationHandler::deferMigration)
        .run("--spring.flyway.enabled=true");
  }

  /**
   * Returns the Flyway that migrates the started context's database. In AWS the master secret is
   * named, and Flyway logs in as the master user read from it when invoked, never at
   * initialization. Without one, as in tests, it logs in with the configured user and password.
   *
   * @param masterSecret given the environment and the secret's ARN, reads the secret when called
   */
  static Supplier<Flyway> migratingFlyway(
      ConfigurableApplicationContext application,
      BiFunction<Environment, String, Supplier<MasterSecret>> masterSecret) {
    Flyway flyway = application.getBean(Flyway.class);
    Environment environment = application.getEnvironment();
    String secretArn = environment.getProperty("data-processing.database.master-secret-arn", "");
    if (secretArn.isBlank()) {
      return () -> flyway;
    }
    return asMaster(
        flyway,
        environment.getRequiredProperty("spring.flyway.url"),
        masterSecret.apply(environment, secretArn));
  }

  /** Returns the index catalog of the database the Flyway logs in to, with the same login. */
  static IndexCatalog catalogOf(Flyway flyway) {
    return new JdbcIndexCatalog(flyway.getConfiguration().getDataSource());
  }

  /** Reads the master secret from Secrets Manager each time it is called. */
  static Supplier<MasterSecret> secretsManager(Environment environment, String secretArn) {
    SecretsManagerClient secrets =
        SecretsManagerClient.builder()
            .region(Region.of(environment.getRequiredProperty("data-processing.database.region")))
            .httpClientBuilder(UrlConnectionHttpClient.builder())
            .build();
    return () ->
        MasterSecret.parse(
            secrets.getSecretValue(request -> request.secretId(secretArn)).secretString());
  }

  /**
   * Gives, at each call, a Flyway with the given one's configuration (the PostgreSQL lock setting
   * included), logged in as the master user the secret names.
   */
  static Supplier<Flyway> asMaster(Flyway flyway, String url, Supplier<MasterSecret> secret) {
    return () -> {
      MasterSecret master = secret.get();
      Configuration configuration = flyway.getConfiguration();
      return Flyway.configure(configuration.getClassLoader())
          .configuration(configuration)
          .dataSource(url, master.username(), master.password())
          .load();
    };
  }

  /** Keeps Flyway from migrating as the context starts; the invocation migrates instead. */
  private static void deferMigration(ConfigurableApplicationContext application) {
    FlywayMigrationStrategy deferred = flyway -> {};
    application.getBeanFactory().registerSingleton("deferredMigration", deferred);
  }
}
