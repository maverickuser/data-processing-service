package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.application.ContainedCalculation;
import com.bondplatform.dataprocessing.bondyield.application.PriceBasisReview;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeBondYields;
import com.bondplatform.dataprocessing.bondyield.application.RecordBondYields;
import com.bondplatform.dataprocessing.bondyield.application.ReviewPriceBases;
import com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.publication.domain.DailyMarketSummary;
import com.bondplatform.dataprocessing.publication.domain.SourceReference;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import com.github.dockerjava.api.model.Info;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Test case I-YLD-07 (LLD sections 24.6 and 24.7): the yield write path at the design's worst case.
 *
 * <p>Into its own PostgreSQL 16 container, limited to 2 CPUs and 1 GiB, it seeds 450 bonds of 120
 * monthly cash flows each with 250 daily BSE summaries up to the latest trade day and a reported
 * price on every fifth day, and one more bond of 120 cash flows with 250 BSE summaries. It then
 * runs, as one file, the history read of LLD 26.6 for the 450 bonds, a {@code PriceBasisDecider}
 * decision for each (task D-2a3) and {@code RecordBondYields} over the 450 summaries of the day (a
 * bhavcopy) and, with the bond's price basis review first (task D-2b1), {@code RecomputeBondYields}
 * over the 250 (an NSDL publish), each in one transaction on one connection, through the real JDBC
 * adapters. For each it prints the wall time, the thread's CPU time ({@code ThreadMXBean}) and that
 * CPU time scaled to the worker's share of a vCPU, with the runner's size. The scaled time is the
 * one gated: Lambda gives one vCPU at 1,769 MB and the worker has 1,024 MB, so its CPU time is the
 * measured one times 1,769 / 1,024.
 *
 * <p>It fails when the scaled CPU time passes 4 seconds for the bhavcopy or 1.5 seconds for the
 * recompute (the requirement's 2 and 1 seconds, raised on 2026-12-21, the bhavcopy to 4 seconds on
 * 2026-12-23; LLD 24.6), and prints a warning above the design's 1 second and 0.5 seconds. Each
 * workload runs once cold and three times warm. The cold pass (JIT compilation of this code) and is
 * printed for information only; the median of the three warm passes is gated, because the worker is
 * mostly warm and the cold first-invoke gap is JIT warm-up, not the calculation's cost. A
 * cold-start figure is not gated. Two basis changes of the bond, each recomputing its 250 summaries
 * inside the review, are printed and not gated.
 */
@Tag("load")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Testcontainers
@EnabledIf("dockerAvailableOrRequired")
class BondYieldLoadIT {

  private static final long MIB = 1024L * 1024L;
  private static final int BONDS = 450;
  private static final int CASH_FLOWS = 120;
  private static final int SUMMARIES = 250;
  private static final String TRADE_DAY = "2026-12-18";
  private static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");

  /** Warm passes per workload; the gate takes the median scaled CPU of these. */
  private static final int WARM_PASSES = 3;

  private static final BigDecimal LAMBDA_SCALE =
      new BigDecimal(1769).divide(new BigDecimal(1024), 6, java.math.RoundingMode.HALF_EVEN);
  private static final Duration BHAVCOPY_LIMIT = Duration.ofSeconds(4);
  private static final Duration RECOMPUTE_LIMIT = Duration.ofMillis(1500);
  private static final Duration BHAVCOPY_WARNING = Duration.ofSeconds(1);
  private static final Duration RECOMPUTE_WARNING = Duration.ofMillis(500);
  private static final String HEAVY_ISIN = "INE0HEAVY001";

  @Container
  private static final PostgreSQLContainer DATABASE =
      new PostgreSQLContainer("postgres:16-alpine")
          .withCommand("postgres", "-c", "shared_buffers=256MB", "-c", "fsync=off")
          .withSharedMemorySize(256L * MIB)
          .withCreateContainerCmdModifier(
              command ->
                  Objects.requireNonNull(command.getHostConfig())
                      .withNanoCPUs(2_000_000_000L)
                      .withMemory(1024L * MIB)
                      .withMemorySwap(1024L * MIB));

  private final List<String> report = new ArrayList<>();
  private final AtomicReference<Map<PriceBasis, Integer>> decided = new AtomicReference<>(Map.of());
  private SingleConnectionDataSource connection;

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
    master.execute(
        """
        INSERT INTO securities_data.securities (isin, allotment_date, redemption_date, created_at, updated_at)
        SELECT 'INE0' || lpad(n::text, 8, '0'), DATE '2026-12-15', DATE '2036-12-15', now(), now()
        FROM generate_series(1, %d) n
        UNION ALL SELECT '%s', DATE '2026-12-15', DATE '2036-12-15', now(), now()
        """
            .formatted(BONDS, HEAVY_ISIN));
    // A mix, by n mod 8: two par 9% bonds, a deep discount, a premium, an amortising bond, a
    // zero-coupon bond, one priced far below its cash flows (out of range) and a long low coupon.
    // Every bond has 120 monthly cash flows except the zero-coupon bond's single payment.
    master.execute(
        """
        INSERT INTO securities_data.security_cash_flows (id, isin, event_type, due_date, amount_payable,
          source_request_id, source_file, source_location, first_recorded_at, source_category)
        SELECT gen_random_uuid(), s.isin,
               CASE WHEN m = %1$d THEN 'Full Redemption'
                    WHEN k = 4 AND m > 108 THEN 'Partial Redemption'
                    ELSE 'Interest' END,
               (DATE '2026-12-15' + (m || ' month')::interval)::date,
               CASE WHEN m = %1$d AND k = 5 THEN 250
                    WHEN m = %1$d THEN 100
                    WHEN k = 4 AND m > 108 THEN 8
                    WHEN k = 3 THEN 1.25
                    WHEN k = 7 THEN 0.20
                    ELSE 0.75 END,
               gen_random_uuid(), 'f.json', '$', now(), 'SCHEDULE'
        FROM (SELECT isin, CASE WHEN isin = '%2$s' THEN 0 ELSE substr(isin, 5)::int %% 8 END k
              FROM securities_data.securities) s,
             generate_series(1, %1$d) m
        WHERE k <> 5 OR m = %1$d
        """
            .formatted(CASH_FLOWS, HEAVY_ISIN));
    master.execute(
        """
        INSERT INTO securities_data.security_daily_market_summaries (isin, trade_date, exchange_name,
          close_price, face_value, traded_volume, number_of_trades, turnover, source_request_id,
          source_file, source_location, created_at, updated_at)
        SELECT s.isin, d::date, 'BSE',
               CASE WHEN s.isin = '%2$s' THEN 96 + (d::date - DATE '%3$s') %% 9
                    ELSE CASE substr(s.isin, 5)::int %% 8
                      WHEN 2 THEN 62.5 WHEN 3 THEN 121 WHEN 4 THEN 104.2 WHEN 5 THEN 95
                      WHEN 6 THEN 15 WHEN 7 THEN 88 ELSE 100.5 END END,
               100, 1000, 3, 100000, gen_random_uuid(), 'b.csv', '2', now(), now()
        FROM securities_data.securities s,
             generate_series(DATE '%3$s' - %1$d, DATE '%3$s', interval '1 day') d
        """
            .formatted(SUMMARIES - 1, HEAVY_ISIN, TRADE_DAY));
    // A reported price on every fifth day of every bond: the history read joins them (LLD 26.6).
    master.execute(
        """
        INSERT INTO securities_data.security_reported_trade_summaries (isin, trade_date,
          exchange_name, weighted_average_price, face_value, source_request_id, source_file,
          source_location, created_at, updated_at)
        SELECT isin, trade_date, 'BSE', close_price, face_value, gen_random_uuid(), 'i.csv', '2',
               now(), now()
        FROM securities_data.security_daily_market_summaries
        WHERE (trade_date - DATE '%s') %% 5 = 0
        """
            .formatted(TRADE_DAY));
    report.add(
        "Seed: %d bonds (a mix of 8 kinds) of up to %d cash flows, %d BSE summaries (%d on %s, %d for each bond), a reported price every fifth day"
            .formatted(
                BONDS + 1,
                CASH_FLOWS,
                master.queryForObject(
                    "SELECT count(*) FROM securities_data.security_daily_market_summaries",
                    Long.class),
                BONDS + 1,
                TRADE_DAY,
                SUMMARIES));
    connection =
        new SingleConnectionDataSource(
            DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword(), true);
  }

  @AfterAll
  void printTheReport() {
    if (connection != null) {
      connection.destroy();
    }
    System.out.println(
        String.join(System.lineSeparator(), List.of("", "=== I-YLD-07 (LLD 24.6) ===")));
    report.forEach(System.out::println);
  }

  @Test
  void bhavcopyOf450BondsAndRecomputeOf250SummariesStayWithinTheirBudgets() {
    NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(connection);
    TransactionTemplate transaction =
        new TransactionTemplate(new DataSourceTransactionManager(connection));
    ContainedCalculation calculation =
        new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));
    RecordBondYields record =
        new RecordBondYields(
            new JdbcBondYieldInputs(jdbc),
            new JdbcBondYieldStore(jdbc),
            calculation,
            Clock.systemUTC());
    final RecomputeBondYields recompute =
        new RecomputeBondYields(
            new JdbcBondYieldInputs(jdbc),
            new JdbcBondYieldStore(jdbc),
            calculation,
            Clock.systemUTC());

    List<DailyMarketSummary> file = bhavcopy(jdbc);
    JdbcBondYieldInputs reads = new JdbcBondYieldInputs(jdbc);
    List<Isin> traded = file.stream().map(DailyMarketSummary::isin).toList();
    measure(
        "reading the inputs of the %d bonds only".formatted(BONDS),
        () -> {
          transaction.execute(status -> reads.inputsFor(traded));
          return YieldCounts.none();
        });
    // The first pass of each workload is cold (JIT compilation) and is reported only; the budget
    // is gated on the median of three warm passes, as a warm worker runs (LLD 24.6). One slow pass
    // on a shared runner then cannot fail the gate, and all passes are printed.
    // From D-2a3 the gated file run also reads every bond's evidence window (450 x 250 days, the
    // history read of LLD 26.6) and decides each bond, as the review of D-2b will; the decisions
    // are not yet passed to the records (no write calls the decider before D-2b).
    PriceBasisDecider decider =
        new PriceBasisDecider(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));
    Supplier<YieldCounts> fileRun =
        () ->
            transaction.execute(
                status -> {
                  Map<Isin, List<BasisEvidenceDay>> evidence = reads.evidenceFor(traded);
                  Map<Isin, YieldInputs> inputs = reads.inputsFor(traded);
                  Map<PriceBasis, Integer> bases = new EnumMap<>(PriceBasis.class);
                  for (Isin isin : traded) {
                    PriceBasisDecision decision =
                        decider.decide(
                            Objects.requireNonNull(inputs.get(isin)),
                            Objects.requireNonNull(evidence.get(isin)));
                    bases.merge(decision.basis(), 1, Integer::sum);
                  }
                  decided.set(bases);
                  return record.recordFor(file, NOW);
                });
    measure(
        "history read of %d bonds x %d days only".formatted(BONDS, SUMMARIES),
        () -> {
          transaction.execute(status -> reads.evidenceFor(traded));
          return YieldCounts.none();
        });
    measure("bhavcopy with decisions, cold first run (not gated)", fileRun);
    measure(
        "recompute, cold first run (not gated)",
        () -> transaction.execute(status -> recompute.recomputeFor(Isin.of(HEAVY_ISIN), NOW)));
    final Measurement bhavcopy =
        medianOfWarmPasses(
            "bhavcopy with history read and decisions, warm: %d bonds x up to %d cash flows x %d days"
                .formatted(BONDS, CASH_FLOWS, SUMMARIES),
            fileRun);
    // From D-2b1 the gated 250-summary run includes the review of the bond (LLD 26.6): its
    // first pass stores the decision (NEW), the later ones find it UNCHANGED.
    ReviewPriceBases review =
        new ReviewPriceBases(
            reads,
            new JdbcBondPriceBases(jdbc),
            new JdbcBondYieldStore(jdbc),
            calculation,
            decider);
    Isin heavy = Isin.of(HEAVY_ISIN);
    Supplier<YieldCounts> reviewedRecompute =
        () ->
            transaction.execute(
                status -> {
                  review.review(List.of(heavy), reads.inputsFor(List.of(heavy)), Set.of(), NOW);
                  return recompute.recomputeFor(heavy, NOW);
                });
    final Measurement nsdl =
        medianOfWarmPasses(
            "recompute with the review, warm: %d summaries of one bond".formatted(SUMMARIES),
            reviewedRecompute);
    // Two basis changes, ungated (LLD 26.6, 26.10): the stored decision is set to another basis,
    // so each review recomputes every stored summary of the bond.
    for (int change = 1; change <= 2; change++) {
      forceAnotherStoredBasis(jdbc);
      AtomicReference<PriceBasisReview> changed = new AtomicReference<>();
      Measurement basisChange =
          measure(
              "one basis change, %d of 2 (not gated): review recomputing %d summaries"
                  .formatted(change, SUMMARIES),
              () ->
                  transaction.execute(
                      status -> {
                        changed.set(
                            review.review(
                                List.of(heavy), reads.inputsFor(List.of(heavy)), Set.of(), NOW));
                        return YieldCounts.none();
                      }));
      assertThat(Objects.requireNonNull(changed.get()).counts().byChange())
          .as("change %d is a basis change", change)
          .containsExactly(Map.entry("BASIS_CHANGED", 1));
      assertThat(changed.get().counts().recomputedSummaries()).isEqualTo(SUMMARIES);
      report.add(
          "Cost of one basis change: %d ms scaled".formatted(basisChange.scaledCpu().toMillis()));
    }
    report.add("Decisions of the file's bonds by basis: " + decided.get());
    report.add(runnerSize());

    assertThat(bhavcopy.counts().total()).isEqualTo(BONDS);
    assertThat(nsdl.counts().total()).isEqualTo(SUMMARIES);
    assertThat(
            Objects.requireNonNull(decided.get()).values().stream()
                .mapToInt(Integer::intValue)
                .sum())
        .as("every bond of the file is decided")
        .isEqualTo(BONDS);
    assertThat(bhavcopy.counts().count(YieldCounts.AVAILABLE))
        .as("most of the mix computes, the rest has a reason")
        .isBetween(BONDS * 6 / 10, BONDS - 1);
    assertThat(bhavcopy.counts().count("OUT_OF_RANGE"))
        .as("the mix includes bonds whose yield is out of range")
        .isPositive();
    assertThat(bhavcopy.counts().count("CALCULATION_ERROR"))
        .as("no bond of the mix fails its calculation")
        .isZero();
    assertThat(nsdl.counts().count(YieldCounts.AVAILABLE)).isEqualTo(SUMMARIES);
    assertThat(bhavcopy.scaledCpu())
        .as("worker-scaled thread CPU of a bhavcopy of %d bonds", BONDS)
        .isLessThan(BHAVCOPY_LIMIT);
    assertThat(nsdl.scaledCpu())
        .as("worker-scaled thread CPU of a recompute of %d summaries", SUMMARIES)
        .isLessThan(RECOMPUTE_LIMIT);
    warnAbove(bhavcopy, BHAVCOPY_WARNING);
    warnAbove(nsdl, RECOMPUTE_WARNING);
  }

  /** Stores a decision of another basis than the heavy bond's, as if its evidence had changed. */
  private static void forceAnotherStoredBasis(NamedParameterJdbcTemplate jdbc) {
    jdbc.update(
        """
        UPDATE securities_data.security_price_bases
        SET price_basis = CASE price_basis WHEN 'ACCRETED' THEN 'CLEAN' ELSE 'ACCRETED' END,
            price_basis_source = CASE price_basis WHEN 'ACCRETED' THEN 'DEFAULT' ELSE 'INFERRED' END
        WHERE isin = :isin
        """,
        Map.of("isin", HEAVY_ISIN));
  }

  /** Runs the work {@link #WARM_PASSES} times and returns the pass with the median scaled CPU. */
  private Measurement medianOfWarmPasses(String label, Supplier<YieldCounts> work) {
    List<Measurement> passes = new ArrayList<>();
    for (int pass = 1; pass <= WARM_PASSES; pass++) {
      passes.add(measure("%s, pass %d of %d".formatted(label, pass, WARM_PASSES), work));
    }
    Measurement median =
        passes.stream()
            .sorted(Comparator.comparing(Measurement::scaledCpu))
            .toList()
            .get(WARM_PASSES / 2);
    report.add(
        "%s: median of %d warm passes is %d ms scaled"
            .formatted(label, WARM_PASSES, median.scaledCpu().toMillis()));
    return new Measurement(
        label + " (median)", median.wall(), median.cpu(), median.scaledCpu(), median.counts());
  }

  private void warnAbove(Measurement measurement, Duration design) {
    if (measurement.scaledCpu().compareTo(design) > 0) {
      report.add("WARNING: %s is above the design's %s".formatted(measurement.label(), design));
    }
  }

  private Measurement measure(String label, Supplier<YieldCounts> work) {
    var threads = ManagementFactory.getThreadMXBean();
    long cpuStart = threads.getCurrentThreadCpuTime();
    long wallStart = System.nanoTime();
    YieldCounts counts = work.get();
    Duration wall = Duration.ofNanos(System.nanoTime() - wallStart);
    Duration cpu = Duration.ofNanos(threads.getCurrentThreadCpuTime() - cpuStart);
    Duration scaled =
        Duration.ofNanos(new BigDecimal(cpu.toNanos()).multiply(LAMBDA_SCALE).longValue());
    Measurement measurement =
        new Measurement(label, wall, cpu, scaled, Objects.requireNonNull(counts));
    report.add(
        "%s: wall %d ms, thread CPU %d ms, scaled to the worker (x 1769/1024) %d ms; outcomes %s"
            .formatted(
                label, wall.toMillis(), cpu.toMillis(), scaled.toMillis(), counts.byOutcome()));
    return measurement;
  }

  private record Measurement(
      String label, Duration wall, Duration cpu, Duration scaledCpu, YieldCounts counts) {}

  /** The 450 summaries of the trade day, as the file of a bhavcopy would hand them over. */
  private List<DailyMarketSummary> bhavcopy(NamedParameterJdbcTemplate jdbc) {
    SourceReference source = new SourceReference(new JobId(UUID.randomUUID()), "b.csv", "2");
    return jdbc.query(
        "SELECT isin, close_price FROM securities_data.security_daily_market_summaries"
            + " WHERE trade_date = :day AND isin <> :heavy ORDER BY isin",
        Map.of("day", java.sql.Date.valueOf(TRADE_DAY), "heavy", HEAVY_ISIN),
        (row, number) ->
            new DailyMarketSummary(
                Isin.of(row.getString("isin")),
                TradeDate.parseIso(TRADE_DAY),
                ExchangeName.of("BSE"),
                null,
                null,
                null,
                null,
                row.getBigDecimal("close_price"),
                BigInteger.valueOf(1000),
                null,
                new BigDecimal("100000.00"),
                new BigDecimal("100.00"),
                null,
                source));
  }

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
}
