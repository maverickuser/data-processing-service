package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.NoYieldRules;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyLoader;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilder;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.github.dockerjava.api.model.Info;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.flywaydb.core.Flyway;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test case I-SCR-15a (LLD section 20.9): ten screener copy loads at the design's worst-case
 * volume, as a gate before the code that serves from the copy.
 *
 * <p>It seeds 10,000 securities, 250 BSE trade days of summaries for each (2.5 million rows), one
 * to three current ratings and 10 to 40 interest cash flows per security, with decision 0024's
 * names, industry, tax-free text, CIN and short names at their worst-case lengths, into its own
 * PostgreSQL 16 container, limited to 2 CPUs and 1 GiB with {@code shared_buffers} at 256 MB. It
 * never reads the application's datasource settings, so it cannot reach any other database. After
 * the seed the tables are vacuumed and analysed, as autovacuum keeps them in production, so the
 * plans are those of a settled table.
 *
 * <p>The loads run as {@code processing_reader} on one connection, as a read function does. For
 * each load it records the wall time, the container's cgroup CPU time over the load, and the heap
 * the copy retains: the used heap after a full collection with the copy held, minus the same with
 * none. Then it runs every load statement once under {@code EXPLAIN (ANALYZE, BUFFERS)} in the
 * load's own transaction settings. It fails when a load takes more than 10 seconds, when 10 loads
 * an hour would use more than half of the hourly CPU baseline, when one copy retains more than 200
 * MiB, or when a plan scans summaries or cash flows sequentially, sorts on disk, writes temporary
 * blocks, or reads the universe without {@code security_daily_market_summaries_bse_by_isin}. It
 * prints its numbers, the credit model and the size of the machine it ran on.
 */
@Tag("load")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Testcontainers
@EnabledIf("dockerAvailableOrRequired")
class ScreenerCopyRefreshLoadIT {

  private static final long MIB = 1024L * 1024L;
  private static final long DATABASE_MEMORY = 1024L * MIB;
  private static final long DATABASE_NANO_CPUS = 2_000_000_000L;
  private static final int SECURITIES = 10_000;
  private static final int TRADE_DAYS = 250;
  private static final int LOADS = 10;
  private static final LocalDate ANCHOR = LocalDate.parse("2026-11-27");
  private static final Instant LOADED_AT = Instant.parse("2026-11-30T04:00:00Z");
  private static final Duration LOAD_LIMIT = Duration.ofSeconds(10);
  private static final int FIRST_READS = 20;
  private static final int VOLUME_READS = 200;
  private static final Duration VOLUME_READ_LIMIT = Duration.ofMillis(300);
  private static final String READER = "processing_reader";
  private static final String READER_PASSWORD = "load-test-reader";

  /** The design's credit model (LLD section 20.9). */
  private static final BigDecimal BASELINE_CPU_SECONDS_PER_HOUR = new BigDecimal("720");

  private static final BigDecimal LOADS_PER_HOUR = BigDecimal.TEN;
  private static final BigDecimal SAFETY_FACTOR = new BigDecimal("2");
  private static final BigDecimal HEAP_GATE_MIB = new BigDecimal("200");
  private static final BigDecimal CREDIT_GATE_PERCENT = new BigDecimal("50");

  /** The V12 index the universe statement must read the summaries through (LLD section 20.9). */
  private static final String UNIVERSE_INDEX = "security_daily_market_summaries_bse_by_isin";

  @Container
  private static final PostgreSQLContainer DATABASE =
      new PostgreSQLContainer("postgres:16-alpine")
          .withCommand("postgres", "-c", "shared_buffers=256MB", "-c", "fsync=off")
          .withSharedMemorySize(256L * MIB)
          .withCreateContainerCmdModifier(
              command ->
                  Objects.requireNonNull(command.getHostConfig())
                      .withNanoCPUs(DATABASE_NANO_CPUS)
                      .withMemory(DATABASE_MEMORY)
                      .withMemorySwap(DATABASE_MEMORY));

  private final List<String> report = new ArrayList<>();
  private @Nullable SingleConnectionDataSource readerConnection;

  /** Docker is there, or the run is in CI, where a missing Docker must fail rather than skip. */
  static boolean dockerAvailableOrRequired() {
    return "true".equals(System.getenv("CI")) || DockerClientFactory.instance().isDockerAvailable();
  }

  @BeforeAll
  void seedTheWorstCase() {
    Flyway.configure()
        .dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
        .defaultSchema("data_processing")
        .schemas("data_processing", "securities_data")
        .locations("classpath:db/migration")
        .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
        .load()
        .migrate();
    JdbcTemplate master =
        new JdbcTemplate(
            new DriverManagerDataSource(
                DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
    long seedStart = System.nanoTime();
    LoadSeed.statements(SECURITIES, TRADE_DAYS, ANCHOR).forEach(master::execute);
    master.execute("ALTER ROLE " + READER + " PASSWORD '" + READER_PASSWORD + "'");
    report.add(
        "Seed: %d securities, %d summaries, %d current ratings, %d interest cash flows (%d s)"
            .formatted(
                count(master, "securities WHERE true"),
                count(master, "security_daily_market_summaries WHERE exchange_name = 'BSE'"),
                count(master, "security_ratings WHERE source_category = 'CURRENT'"),
                count(master, "security_cash_flows WHERE upper(btrim(event_type)) = 'INTEREST'"),
                Duration.ofNanos(System.nanoTime() - seedStart).toSeconds()));
    report.add(
        "Database: PostgreSQL %s, shared_buffers %s, container cpu.max '%s', memory.max '%s'"
            .formatted(
                master.queryForObject("SHOW server_version", String.class),
                master.queryForObject("SHOW shared_buffers", String.class),
                containerFile("/sys/fs/cgroup/cpu.max"),
                containerFile("/sys/fs/cgroup/memory.max")));
    assertThat(master.queryForObject("SHOW shared_buffers", String.class)).isEqualTo("256MB");
    readerConnection =
        new SingleConnectionDataSource(DATABASE.getJdbcUrl(), READER, READER_PASSWORD, true);
  }

  @AfterAll
  void printTheReport() {
    if (readerConnection != null) {
      readerConnection.destroy();
    }
    System.out.println(
        String.join(System.lineSeparator(), List.of("", "=== I-SCR-15a (LLD 20.9) ===")));
    report.forEach(System.out::println);
  }

  @Test
  void tenLoadsEachFinishWithinTenSeconds() {
    SingleConnectionDataSource readerConnection = reader();
    ScreenerCopyLoader loader =
        new ScreenerCopyLoader(
            new JdbcScreenerSource(
                new NamedParameterJdbcTemplate(readerConnection),
                new DataSourceTransactionManager(readerConnection),
                new RecordedMetrics()),
            new ScreenerRowBuilder(new NoYieldRules()),
            Clock.fixed(LOADED_AT, ZoneOffset.UTC));
    List<Measurement> measurements = new ArrayList<>();
    for (int load = 1; load <= LOADS; load++) {
      long heapWithoutCopy = settledHeapBytes();
      long cpuBefore = databaseCpuMicros();
      long start = System.nanoTime();
      ScreenerCopy copy = loader.load();
      Duration wallTime = Duration.ofNanos(System.nanoTime() - start);
      long cpuMicros = databaseCpuMicros() - cpuBefore;
      long retainedBytes = settledHeapBytes() - heapWithoutCopy;
      // Used after the second measurement, so the copy is reachable while it is taken.
      assertThat(copy.rows()).hasSize(SECURITIES);
      assertThat(copy.anchor()).contains(ANCHOR);
      measurements.add(new Measurement(load, wallTime, cpuMicros, retainedBytes));
      assertWorstCaseFields(copy);
    }
    Gate gate = report(measurements);

    assertThat(measurements)
        .as("every load finishes within %s", LOAD_LIMIT)
        .allSatisfy(measurement -> assertThat(measurement.wallTime()).isLessThan(LOAD_LIMIT));
    assertThat(gate.creditSharePercent())
        .as("share of the hourly CPU baseline that 10 loads use (D11 gate)")
        .isLessThanOrEqualTo(CREDIT_GATE_PERCENT);
    assertThat(gate.heapMib())
        .as("retained heap of one copy in MiB (D11 gate)")
        .isLessThanOrEqualTo(HEAP_GATE_MIB);
  }

  @Test
  void loadStatementsScanByIndexAndSortInMemory() {
    SingleConnectionDataSource readerConnection = reader();
    TransactionTemplate snapshot =
        new TransactionTemplate(new DataSourceTransactionManager(readerConnection));
    snapshot.setReadOnly(true);
    snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    Map<String, String> statements = new LinkedHashMap<>();
    statements.put("anchor", ScreenerSql.ANCHOR);
    statements.put("cash flows", ScreenerSql.CASH_FLOWS);
    statements.put("current ratings", ScreenerSql.CURRENT_RATINGS);
    statements.put("universe", ScreenerSql.UNIVERSE);
    statements.put("scheduled flows", ScreenerSql.SCHEDULED_FLOWS);
    MapSqlParameterSource parameters =
        loadParameters()
            .addValue(
                ScreenerSql.ISINS,
                new SqlParameterValue(
                    Types.ARRAY,
                    IntStream.rangeClosed(1, SECURITIES)
                        .filter(n -> n % 10 < 3)
                        .mapToObj(n -> "INE%07d01".formatted(n))
                        .toArray(String[]::new)));
    List<String> findings = new ArrayList<>();
    NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(readerConnection);
    snapshot.executeWithoutResult(
        status -> {
          jdbc.queryForMap(ScreenerSql.LOCAL_LIMITS, Map.of());
          statements.forEach(
              (name, sql) -> {
                String json =
                    Objects.requireNonNull(
                        jdbc.queryForObject(
                            "EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + sql,
                            parameters,
                            String.class));
                JsonNode plan = JsonMapper.builder().build().readTree(json).get(0);
                PlanInspection inspection = PlanInspection.of(plan.get("Plan"));
                report.add(
                    "Plan %-15s %s ms; scans %s; temp blocks written %d"
                        .formatted(
                            name,
                            plan.get("Execution Time").asString(),
                            inspection.scans(),
                            inspection.tempBlocksWritten()));
                List<String> violations = new ArrayList<>(inspection.violations());
                if (name.equals("universe")
                    && inspection.scans().stream()
                        .noneMatch(scan -> scan.endsWith("(" + UNIVERSE_INDEX + ")"))) {
                  violations.add("no scan reads " + UNIVERSE_INDEX);
                }
                violations.forEach(violation -> findings.add(name + ": " + violation));
                if (!violations.isEmpty()) {
                  report.add("Plan of " + name + ", which breaks a rule:");
                  jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + sql, parameters, String.class)
                      .forEach(line -> report.add("  " + line));
                }
              });
        });

    assertThat(findings)
        .as(
            "no sequential scan of summaries or cash flows, no sort on disk, no temporary blocks"
                + " written, and the universe read through %s",
            UNIVERSE_INDEX)
        .isEmpty();
  }

  /**
   * I-SCR-32's measurement (decision 0045): the volume read of one bond over the twelve months
   * held, on the seed's worst case. It prints the first read of each of {@value #FIRST_READS}
   * bonds, then one bond's repeated reads with and without its trades. It fails when the trades are
   * read by a sequential scan or the repeated reads' median reaches the route's 300 ms p95 target.
   *
   * <p>A first read finds only part of its blocks in shared buffers, as the printed counts show.
   * The operating system may still hold the others, so it is not a read from a cold disk.
   */
  @Test
  void twelveMonthTradesOfBondAreReadThroughIndexesWithinTheLatencyTarget() {
    SingleConnectionDataSource readerConnection = reader();
    NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(readerConnection);
    LocalDate fromExclusive = VolumePeriod.TWELVE_MONTHS.windowStartExclusive(ANCHOR);
    // A bond no read below touches, so its block counts are those of a first read
    JsonNode plan =
        JsonMapper.builder()
            .build()
            .readTree(
                Objects.requireNonNull(
                    jdbc.queryForObject(
                        "EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + JdbcVolumeSource.DAILY_TRADES,
                        Map.of(
                            "detailed",
                            repairedBond(FIRST_READS).value(),
                            "fromExclusive",
                            fromExclusive,
                            "to",
                            ANCHOR),
                        String.class)))
            .get(0);
    PlanInspection inspection = PlanInspection.of(plan.get("Plan"));
    report.add(
        "Volume trades, a bond's first read: %s ms; shared blocks hit %s, read %s; scans %s"
            .formatted(
                plan.get("Execution Time").asString(),
                plan.get("Plan").get("Shared Hit Blocks").asString(),
                plan.get("Plan").get("Shared Read Blocks").asString(),
                inspection.scans()));
    assertThat(inspection.violations()).isEmpty();

    JdbcVolumeSource source =
        new JdbcVolumeSource(
            jdbc, new DataSourceTransactionManager(readerConnection), new RecordedMetrics());
    Isin bond = repairedBond(0);
    volumeReads(
        "first read of each bond, with trades",
        IntStream.range(0, FIRST_READS).mapToObj(ScreenerCopyRefreshLoadIT::repairedBond).toList(),
        read -> source.read(Set.of(read), fromExclusive, ANCHOR, read));
    assertThat(source.read(Set.of(bond), fromExclusive, ANCHOR, bond).trades())
        .hasSizeBetween(240, TRADE_DAYS);
    List<Isin> repeated = Collections.nCopies(VOLUME_READS, bond);
    volumeReads(
        "repeated, volumes only",
        repeated,
        read -> source.read(Set.of(read), fromExclusive, ANCHOR, null));
    assertThat(
            volumeReads(
                "repeated, with trades",
                repeated,
                read -> source.read(Set.of(read), fromExclusive, ANCHOR, read)))
        .isLessThan(VOLUME_READ_LIMIT);
  }

  /** A bond whose yield records all hold a schedule repair in the seed; each index another. */
  private static Isin repairedBond(int index) {
    return Isin.of("INE%07d01".formatted(5_005 + index * 100));
  }

  /** Times one read of each bond in turn, prints the times and returns their median. */
  private Duration volumeReads(String name, List<Isin> bonds, Consumer<Isin> reading) {
    List<Duration> times = new ArrayList<>();
    for (Isin bond : bonds) {
      long start = System.nanoTime();
      reading.accept(bond);
      times.add(Duration.ofNanos(System.nanoTime() - start));
    }
    times.sort(Comparator.naturalOrder());
    Duration median = times.get(times.size() / 2);
    report.add(
        "Volume read, 12 months, %s, %d reads, microseconds: min %d, median %d, p95 %d, max %d"
            .formatted(
                name,
                times.size(),
                times.getFirst().toNanos() / 1000,
                median.toNanos() / 1000,
                times.get(times.size() * 95 / 100 - 1).toNanos() / 1000,
                times.getLast().toNanos() / 1000));
    return median;
  }

  /** The one reader connection every load uses, as a read function's pool of one. */
  private SingleConnectionDataSource reader() {
    return Objects.requireNonNull(readerConnection, "the seed did not finish");
  }

  /** The statements' parameters, bound as {@link JdbcScreenerSource} binds them for the load. */
  private static MapSqlParameterSource loadParameters() {
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue(ScreenerSql.ANCHOR_DATE, ANCHOR)
            .addValue(
                ScreenerSql.UNIVERSE_START, VolumePeriod.TWELVE_MONTHS.windowStartExclusive(ANCHOR))
            .addValue(ScreenerSql.AS_OF_DATE, ScreenerCopy.asOfDateAt(LOADED_AT));
    for (VolumePeriod period : VolumePeriod.values()) {
      parameters.addValue(
          ScreenerSql.windowStartParameter(period), period.windowStartExclusive(ANCHOR));
    }
    return parameters;
  }

  /** Prints the measurements and the credit model, and returns the figures the D11 gate checks. */
  private Gate report(List<Measurement> measurements) {
    measurements.forEach(measurement -> report.add(measurement.line()));
    List<Duration> wallTimes = measurements.stream().map(Measurement::wallTime).sorted().toList();
    List<Long> cpu = measurements.stream().map(Measurement::cpuMicros).sorted().toList();
    long maxRetained =
        measurements.stream().mapToLong(Measurement::retainedBytes).max().orElseThrow();
    long cpuSum = cpu.stream().mapToLong(Long::longValue).sum();
    long wallSum = wallTimes.stream().mapToLong(Duration::toMillis).sum();
    report.add(
        "Wall time ms: min %d, median %d, mean %d, max %d"
            .formatted(
                wallTimes.getFirst().toMillis(),
                (wallTimes.get(LOADS / 2 - 1).toMillis() + wallTimes.get(LOADS / 2).toMillis()) / 2,
                wallSum / LOADS,
                wallTimes.getLast().toMillis()));
    report.add(
        "Database CPU-s per load: min %s, median %s, mean %s, max %s"
            .formatted(
                seconds(cpu.getFirst()),
                seconds((cpu.get(LOADS / 2 - 1) + cpu.get(LOADS / 2)) / 2),
                seconds(cpuSum / LOADS),
                seconds(cpu.getLast())));
    BigDecimal cpuPerLoad = new BigDecimal(cpu.getLast()).movePointLeft(6);
    BigDecimal hourly = LOADS_PER_HOUR.multiply(SAFETY_FACTOR).multiply(cpuPerLoad);
    BigDecimal share =
        hourly
            .multiply(new BigDecimal("100"))
            .divide(BASELINE_CPU_SECONDS_PER_HOUR, 2, RoundingMode.HALF_UP);
    BigDecimal sustained =
        cpuPerLoad.signum() == 0
            ? BigDecimal.ZERO
            : BASELINE_CPU_SECONDS_PER_HOUR.divide(
                SAFETY_FACTOR.multiply(cpuPerLoad), 0, RoundingMode.DOWN);
    BigDecimal heapMib =
        new BigDecimal(maxRetained).divide(new BigDecimal(MIB), 1, RoundingMode.HALF_UP);
    report.add(
        ("Credit model: %s loads/h x %s x %s CPU-s (max per load) = %s CPU-s/h of the %s CPU-s/h"
                + " baseline (0.2 x 3,600): %s%%; the baseline sustains %s loads/h")
            .formatted(
                LOADS_PER_HOUR,
                SAFETY_FACTOR,
                cpuPerLoad.setScale(3, RoundingMode.HALF_UP),
                hourly.setScale(3, RoundingMode.HALF_UP),
                BASELINE_CPU_SECONDS_PER_HOUR,
                share,
                sustained));
    report.add("Retained heap of one copy, max of the loads: %s MiB".formatted(heapMib));
    boolean creditWithinGate = share.compareTo(CREDIT_GATE_PERCENT) <= 0;
    boolean heapWithinGate = heapMib.compareTo(HEAP_GATE_MIB) <= 0;
    report.add(
        "D11 gate: credit share <= 50%%: %s; heap <= 200 MiB: %s"
            .formatted(creditWithinGate ? "yes" : "NO, stop", heapWithinGate ? "yes" : "NO, stop"));
    report.add(runnerSize());
    return new Gate(share, heapMib);
  }

  /** The D11 gate's figures: the credit share in percent and one copy's retained heap in MiB. */
  private record Gate(BigDecimal creditSharePercent, BigDecimal heapMib) {}

  private static String runnerSize() {
    var os =
        (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    Info docker = DockerClientFactory.instance().getInfo();
    return ("Runner: %d vCPUs, %d MiB memory, %s, %s %s; Docker host: %d vCPUs, %d MiB memory, %s;"
            + " test JVM max heap %d MiB")
        .formatted(
            Runtime.getRuntime().availableProcessors(),
            os.getTotalMemorySize() / MIB,
            System.getProperty("os.arch"),
            System.getProperty("os.name"),
            System.getProperty("os.version"),
            docker.getNCPU(),
            Objects.requireNonNullElse(docker.getMemTotal(), 0L) / MIB,
            docker.getArchitecture(),
            Runtime.getRuntime().maxMemory() / MIB);
  }

  /** Decision 0024: the copy holds every new field at its worst-case length. */
  private static void assertWorstCaseFields(ScreenerCopy copy) {
    ScreenerBond first = copy.rows().getFirst();
    assertThat(first.bondName()).hasSize(LoadSeed.BOND_NAME_LENGTH);
    assertThat(first.bseShortName()).hasSize(LoadSeed.SHORT_NAME_LENGTH);
    assertThat(first.formerIssuerNames())
        .hasSize(3)
        .allSatisfy(name -> assertThat(name).hasSize(LoadSeed.FORMER_NAME_LENGTH));
    assertThat(copy.rows().stream().map(ScreenerBond::industry).distinct())
        .hasSize(LoadSeed.INDUSTRY_LEVELS);
  }

  /** The used heap after full collections, so only reachable objects count. */
  @SuppressWarnings("ExplicitGc") // The retained-heap measurement needs a settled heap.
  private static long settledHeapBytes() {
    for (int collection = 0; collection < 3; collection++) {
      System.gc();
    }
    return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
  }

  /** The database container's total CPU time, from its cgroup (v2, or v1 as a fallback). */
  private static long databaseCpuMicros() {
    String stat = containerFile("/sys/fs/cgroup/cpu.stat");
    for (String line : stat.lines().toList()) {
      if (line.startsWith("usage_usec ")) {
        return Long.parseLong(line.substring("usage_usec ".length()).strip());
      }
    }
    return Long.parseLong(containerFile("/sys/fs/cgroup/cpuacct/cpuacct.usage").strip()) / 1000L;
  }

  private static String containerFile(String path) {
    try {
      ExecResult result = DATABASE.execInContainer("cat", path);
      return result.getExitCode() == 0 ? result.getStdout().strip() : "";
    } catch (IOException e) {
      throw new IllegalStateException("Cannot read " + path + " in the database container", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted reading " + path, e);
    }
  }

  private static long count(JdbcTemplate master, String tableAndCondition) {
    return Objects.requireNonNull(
        master.queryForObject(
            "SELECT count(*) FROM securities_data." + tableAndCondition, Long.class));
  }

  private static String seconds(long micros) {
    return new BigDecimal(micros)
        .movePointLeft(6)
        .setScale(3, RoundingMode.HALF_UP)
        .toPlainString();
  }

  /** One load's numbers. */
  private record Measurement(int load, Duration wallTime, long cpuMicros, long retainedBytes) {

    String line() {
      return "Load %2d: wall %5d ms, database CPU %s s, retained heap %s MiB"
          .formatted(
              load,
              wallTime.toMillis(),
              seconds(cpuMicros),
              new BigDecimal(retainedBytes)
                  .divide(new BigDecimal(MIB), 1, RoundingMode.HALF_UP)
                  .toPlainString());
    }
  }

  /** What one {@code EXPLAIN (FORMAT JSON)} plan scans and whether it breaks the load's rules. */
  record PlanInspection(List<String> scans, List<String> violations, long tempBlocksWritten) {

    private static final List<String> NEVER_SCANNED_SEQUENTIALLY =
        List.of("security_daily_market_summaries", "security_cash_flows", "security_yields");

    /** Inspects the plan tree under {@code node}. */
    static PlanInspection of(JsonNode node) {
      List<String> scans = new ArrayList<>();
      List<String> violations = new ArrayList<>();
      visit(node, scans, violations);
      // The root's buffer counts include every node under it, so this is the whole plan's total.
      JsonNode written = node.get("Temp Written Blocks");
      long tempBlocksWritten = written == null ? 0 : written.asLong();
      if (tempBlocksWritten > 0) {
        violations.add("writes " + tempBlocksWritten + " temporary blocks");
      }
      return new PlanInspection(
          scans.stream().distinct().sorted(Comparator.naturalOrder()).toList(),
          violations,
          tempBlocksWritten);
    }

    private static void visit(JsonNode node, List<String> scans, List<String> violations) {
      if (node.isArray()) {
        node.forEach(child -> visit(child, scans, violations));
        return;
      }
      if (!node.isObject()) {
        return;
      }
      String nodeType = text(node, "Node Type");
      String relation = text(node, "Relation Name");
      if (!relation.isEmpty()) {
        String index = text(node, "Index Name");
        scans.add(
            nodeType.toLowerCase(Locale.ROOT)
                + " "
                + relation
                + (index.isEmpty() ? "" : " (" + index + ")"));
        if (nodeType.equals("Seq Scan") && NEVER_SCANNED_SEQUENTIALLY.contains(relation)) {
          violations.add("Seq Scan on " + relation);
        }
      }
      if (text(node, "Sort Space Type").equals("Disk")) {
        violations.add(nodeType + " sorts on disk (" + text(node, "Sort Method") + ")");
      }
      node.properties().forEach(entry -> visit(entry.getValue(), scans, violations));
    }

    private static String text(JsonNode node, String field) {
      JsonNode value = node.get(field);
      return value == null ? "" : value.asString();
    }
  }
}
