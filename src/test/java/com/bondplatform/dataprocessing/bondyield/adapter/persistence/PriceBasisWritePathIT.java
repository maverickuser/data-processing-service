package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.bondyield.application.ContainedCalculation;
import com.bondplatform.dataprocessing.bondyield.application.PriceBasisReview;
import com.bondplatform.dataprocessing.bondyield.application.RecordBondYields;
import com.bondplatform.dataprocessing.bondyield.application.ReviewPriceBases;
import com.bondplatform.dataprocessing.bondyield.application.ReviewReportedTradeBases;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.publication.domain.DailyMarketSummary;
import com.bondplatform.dataprocessing.publication.domain.SourceReference;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Test cases I-YLD-09 to I-YLD-12 (LLD section 26.6). I-YLD-10: the review through the real JDBC
 * adapters, logged in as {@code processing_yield_recompute}, in one transaction. I-YLD-09, I-YLD-11
 * and I-YLD-12: the bhavcopy's {@code RecordBondYields} and the reported trades' {@code
 * ReviewReportedTradeBases} as the worker runs them, each job one transaction that locks its bonds
 * in ISIN order and stores its day's rows first. A basis change recomputes every stored BSE summary
 * of the bond, one older than 12 months before the anchor included; a source-only change relabels
 * and changes no figure; a store failure rolls back the decisions and the records together.
 */
class PriceBasisWritePathIT extends PostgresIntegrationTest {

  private static final String ROLE = "processing_yield_recompute";
  private static final String PASSWORD = "yield-recompute";
  private static final Isin BOND = Isin.of("INE000000001");
  private static final Instant SEEDED = Instant.parse("2026-12-20T10:00:00Z");
  private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final Isin CLEAN_BOND = Isin.of("INE000000002");
  private static final Isin PLAIN_BOND = Isin.of("INE000000003");

  /** The anchor is 2 Oct 2026; 30 Sep 2025 lies before its 12-month window. */
  private static final List<String> TRADE_DATES = List.of("2025-09-30", "2026-10-01", "2026-10-02");

  @Value("${spring.datasource.url}")
  private String databaseUrl;

  /** The application's own pool, the role the worker's publications run as. */
  @Autowired private DataSource appDataSource;

  private SingleConnectionDataSource session;
  private TransactionTemplate worker;
  private JdbcBondYieldStore workerStore;
  private RecordBondYields bhavcopy;
  private ReviewReportedTradeBases reportedTrades;
  private NamedParameterJdbcTemplate template;
  private TransactionTemplate transaction;
  private ReviewPriceBases review;
  private JdbcBondYieldInputs inputs;
  private JdbcBondYieldStore store;
  private ContainedCalculation calculation;

  @BeforeEach
  void seedOneHalfYearlyBondWithThreeSummaries() {
    jdbc.sql("ALTER ROLE " + ROLE + " PASSWORD '" + PASSWORD + "'").update();
    seedBond(BOND, TRADE_DATES);
    session = new SingleConnectionDataSource(databaseUrl, ROLE, PASSWORD, true);
    template = new NamedParameterJdbcTemplate(session);
    transaction = new TransactionTemplate(new DataSourceTransactionManager(session));
    inputs = new JdbcBondYieldInputs(template);
    store = new JdbcBondYieldStore(template);
    calculation =
        new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));
    review = reviewOn(template);
    NamedParameterJdbcTemplate app = new NamedParameterJdbcTemplate(appDataSource);
    worker = new TransactionTemplate(new DataSourceTransactionManager(appDataSource));
    workerStore = new JdbcBondYieldStore(app);
    ReviewPriceBases workerReview = reviewOn(app);
    bhavcopy =
        new RecordBondYields(
            new JdbcBondYieldInputs(app), workerStore, calculation, workerReview, CLOCK);
    reportedTrades =
        new ReviewReportedTradeBases(new JdbcBondYieldInputs(app), workerReview, CLOCK);
  }

  private static ReviewPriceBases reviewOn(NamedParameterJdbcTemplate on) {
    BondYieldCalculator calculator = new BondYieldCalculator(new DecimalMath(), new YieldSolver());
    return new ReviewPriceBases(
        new JdbcBondYieldInputs(on),
        new JdbcBondPriceBases(on),
        new JdbcBondYieldStore(on),
        new ContainedCalculation(calculator),
        new PriceBasisDecider(calculator));
  }

  /** A half-yearly bond of 5 a coupon, redeemed 15 Jan 2028, with a close of 100 on each date. */
  private void seedBond(Isin isin, List<String> dates) {
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, allotment_date, redemption_date,"
                + " created_at, updated_at) VALUES (:isin, DATE '2024-07-15', DATE '2028-01-15',"
                + " now(), now())")
        .param("isin", isin.value())
        .update();
    jdbc.sql(
            """
            INSERT INTO securities_data.security_cash_flows (id, isin, event_type, due_date,
              amount_payable, source_request_id, source_file, source_location, first_recorded_at,
              source_category)
            SELECT gen_random_uuid(), :isin, 'Interest', d::date, 5, gen_random_uuid(), 'f.json',
                   '$', now(), 'SCHEDULE'
            FROM generate_series(DATE '2025-01-15', DATE '2028-01-15', interval '6 months') d
            UNION ALL
            SELECT gen_random_uuid(), :isin, 'Full Redemption', DATE '2028-01-15', 100,
                   gen_random_uuid(), 'f.json', '$', now(), 'SCHEDULE'
            """)
        .param("isin", isin.value())
        .update();
    dates.forEach(date -> storeSummary(jdbc, isin, date));
  }

  /** Stores (or, on a rerun, rewrites) one BSE summary with a close of 100. */
  private static void storeSummary(JdbcClient on, Isin isin, String date) {
    on.sql(
            "INSERT INTO securities_data.security_daily_market_summaries (isin, trade_date,"
                + " exchange_name, close_price, face_value, traded_volume, number_of_trades,"
                + " turnover, source_request_id, source_file, source_location, created_at,"
                + " updated_at) VALUES (:isin, CAST(:date AS date), 'BSE', 100, 100, 1000, 3,"
                + " 100000, :request, 'b.csv', '2', now(), now())"
                + " ON CONFLICT (isin, trade_date, exchange_name) DO UPDATE"
                + " SET close_price = EXCLUDED.close_price")
        .param("isin", isin.value())
        .param("date", date)
        .param("request", UUID.randomUUID())
        .update();
  }

  @AfterEach
  void closeTheSessionAndDropTheTrigger() {
    session.destroy();
    jdbc.sql("DROP TRIGGER IF EXISTS refuse_decision ON securities_data.security_price_bases")
        .update();
    jdbc.sql("DROP FUNCTION IF EXISTS securities_data.refuse_decision()").update();
    jdbc.sql("DROP TRIGGER IF EXISTS refuse_yield ON securities_data.security_yields").update();
    jdbc.sql("DROP FUNCTION IF EXISTS securities_data.refuse_yield()").update();
  }

  /**
   * Stores the reported prices that vote dirty on 1 and 2 Oct 2026: the close less about the
   * accrued interest at settlement (79 and 82 days of the 184-day period of 5).
   */
  private void reportDirtyPrices() {
    reportPrice("2026-10-01", "97.85");
    reportPrice("2026-10-02", "97.77");
  }

  private void reportPrice(String date, String price) {
    reportPrice(jdbc, BOND, date, price);
  }

  /** Stores (or rewrites) one reported weighted average price per 100 of face value. */
  private static void reportPrice(JdbcClient on, Isin isin, String date, String price) {
    on.sql(
            "INSERT INTO securities_data.security_reported_trade_summaries (isin, trade_date,"
                + " exchange_name, weighted_average_price, face_value, source_request_id,"
                + " source_file, source_location, created_at, updated_at) VALUES (:isin,"
                + " CAST(:date AS date), 'BSE', CAST(:price AS numeric), 100, gen_random_uuid(),"
                + " 'i.csv', '2', now(), now()) ON CONFLICT (isin, trade_date, exchange_name)"
                + " DO UPDATE SET weighted_average_price = EXCLUDED.weighted_average_price")
        .param("isin", isin.value())
        .param("date", date)
        .param("price", price)
        .update();
  }

  /** Stores a decision and the bond's three records computed on it, as an earlier review did. */
  private void storeDecisionAndRecords(PriceBasis basis, PriceBasisSource source) {
    PriceBasisDecision decision =
        new PriceBasisDecision(basis, source, LocalDate.of(2026, 10, 2), 0, 0, 0, null, null);
    transaction.executeWithoutResult(
        status -> {
          new JdbcBondPriceBases(template).upsert(Map.of(BOND, decision), SEEDED);
          Map<Isin, YieldInputs> stored = inputs.inputsFor(List.of(BOND));
          store.upsert(
              calculation.calculate(
                  inputs.bseSummaries(BOND, null), stored, Map.of(BOND, decision)),
              SEEDED);
        });
  }

  private PriceBasisReview runReview() {
    return Objects.requireNonNull(
        transaction.execute(
            status ->
                review.review(List.of(BOND), inputs.inputsFor(List.of(BOND)), Set.of(), NOW)));
  }

  private List<Map<String, Object>> records() {
    return jdbc.sql(
            "SELECT trade_date::text AS trade_date, price_basis, price_basis_source,"
                + " clean_price::text AS clean_price, accrued_interest::text AS accrued,"
                + " xirr::text AS xirr, computed_at = CAST(:now AS timestamptz) AS rewritten"
                + " FROM securities_data.security_yields ORDER BY trade_date")
        .param("now", NOW.toString())
        .query()
        .listOfRows();
  }

  private @Nullable Map<String, Object> storedDecision() {
    return jdbc
        .sql(
            "SELECT price_basis, price_basis_source, source_dirty_days, calculation_version,"
                + " decided_at = CAST(:now AS timestamptz) AS decided_now"
                + " FROM securities_data.security_price_bases")
        .param("now", NOW.toString())
        .query()
        .listOfRows()
        .stream()
        .findFirst()
        .orElse(null);
  }

  // I-YLD-10, AC-6
  @Test
  void basisChangeRecomputesEveryStoredSummaryOlderThanTheWindowIncluded() {
    storeDecisionAndRecords(PriceBasis.CLEAN, PriceBasisSource.DEFAULT);
    final List<Map<String, Object>> before = records();
    reportDirtyPrices();

    PriceBasisReview result = runReview();

    assertThat(result.counts().byChange()).containsExactly(Map.entry("BASIS_CHANGED", 1));
    assertThat(result.counts().recomputedSummaries()).isEqualTo(3);
    List<Map<String, Object>> after = records();
    assertThat(after)
        .extracting(row -> row.get("trade_date"))
        .containsExactlyElementsOf(TRADE_DATES);
    assertThat(after)
        .allSatisfy(
            row -> {
              assertThat(row).containsEntry("price_basis", "DIRTY");
              assertThat(row).containsEntry("price_basis_source", "SOURCE");
              assertThat(row).containsEntry("rewritten", true);
            });
    for (int i = 0; i < before.size(); i++) {
      assertThat(after.get(i).get("clean_price"))
          .as("a dirty close loses its accrued interest")
          .isNotEqualTo(before.get(i).get("clean_price"));
    }
    assertThat(storedDecision())
        .containsEntry("price_basis", "DIRTY")
        .containsEntry("price_basis_source", "SOURCE")
        .containsEntry("source_dirty_days", 2)
        .containsEntry("calculation_version", 4)
        .containsEntry("decided_now", true);
  }

  // I-YLD-10, AC-6
  @Test
  void sourceOnlyChangeRelabelsAndChangesNoFigure() {
    storeDecisionAndRecords(PriceBasis.DIRTY, PriceBasisSource.INFERRED);
    final List<Map<String, Object>> before = records();
    reportDirtyPrices();

    PriceBasisReview result = runReview();

    assertThat(result.counts().byChange()).containsExactly(Map.entry("SOURCE_CHANGED", 1));
    assertThat(result.counts().recomputedSummaries()).isZero();
    List<Map<String, Object>> after = records();
    for (int i = 0; i < before.size(); i++) {
      assertThat(after.get(i))
          .containsEntry("price_basis", "DIRTY")
          .containsEntry("price_basis_source", "SOURCE")
          .containsEntry("rewritten", true)
          .containsEntry("clean_price", before.get(i).get("clean_price"))
          .containsEntry("accrued", before.get(i).get("accrued"))
          .containsEntry("xirr", before.get(i).get("xirr"));
    }
    assertThat(storedDecision()).containsEntry("price_basis_source", "SOURCE");
  }

  // I-YLD-10, AC-6
  @Test
  void newDecisionIsStoredAndRecomputesNothing() {
    reportDirtyPrices();

    PriceBasisReview result = runReview();

    assertThat(result.counts().byChange()).containsExactly(Map.entry("NEW", 1));
    assertThat(records()).isEmpty();
    assertThat(storedDecision()).containsEntry("price_basis", "DIRTY");
  }

  // I-YLD-10, AC-6, injected failure
  @Test
  void storeFailureRollsBackTheDecisionsAndTheRecordsTogether() {
    storeDecisionAndRecords(PriceBasis.CLEAN, PriceBasisSource.DEFAULT);
    final List<Map<String, Object>> before = records();
    final Map<String, Object> decisionBefore = storedDecision();
    reportDirtyPrices();
    jdbc.sql(
            """
            CREATE FUNCTION securities_data.refuse_decision() RETURNS trigger LANGUAGE plpgsql AS
            $$ BEGIN RAISE EXCEPTION 'injected decision store failure'; END $$
            """)
        .update();
    jdbc.sql(
            "CREATE TRIGGER refuse_decision BEFORE INSERT OR UPDATE ON"
                + " securities_data.security_price_bases FOR EACH ROW EXECUTE FUNCTION"
                + " securities_data.refuse_decision()")
        .update();

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      // The caller's own write in the same transaction, as a bhavcopy's records.
                      Map<Isin, YieldInputs> stored = inputs.inputsFor(List.of(BOND));
                      store.upsert(
                          calculation.calculate(inputs.bseSummaries(BOND, null), stored, Map.of()),
                          NOW);
                      review.review(List.of(BOND), stored, Set.of(), NOW);
                    }))
        .hasMessageContaining("injected decision store failure");

    assertThat(records()).isEqualTo(before);
    assertThat(storedDecision()).isEqualTo(decisionBefore);
  }

  // AC-6, injected failure: the basis change's recompute fails after its decision row is written
  @Test
  void failedBasisChangeRecomputeRollsBackTheDecisionAndTheRecords() {
    storeDecisionAndRecords(PriceBasis.CLEAN, PriceBasisSource.DEFAULT);
    final List<Map<String, Object>> before = records();
    final Map<String, Object> decisionBefore = storedDecision();
    reportDirtyPrices();
    // The trigger names whether the new decision was already written in the same transaction.
    jdbc.sql(
            """
            CREATE FUNCTION securities_data.refuse_yield() RETURNS trigger LANGUAGE plpgsql AS
            $$ BEGIN
              IF EXISTS (SELECT 1 FROM securities_data.security_price_bases
                         WHERE price_basis = 'DIRTY') THEN
                RAISE EXCEPTION 'injected yield store failure after the decision';
              END IF;
              RAISE EXCEPTION 'injected yield store failure before the decision';
            END $$
            """)
        .update();
    jdbc.sql(
            "CREATE TRIGGER refuse_yield BEFORE INSERT OR UPDATE ON"
                + " securities_data.security_yields FOR EACH ROW EXECUTE FUNCTION"
                + " securities_data.refuse_yield()")
        .update();

    assertThatThrownBy(this::runReview)
        .hasMessageContaining("injected yield store failure after the decision");

    assertThat(records()).isEqualTo(before);
    assertThat(storedDecision()).isEqualTo(decisionBefore);
  }

  // I-YLD-09, AC-2
  @Test
  void bhavcopyDecidesEachBondFromItsStoredEvidenceAndComputesOnIt() {
    seedBond(CLEAN_BOND, TRADE_DATES);
    seedBond(PLAIN_BOND, TRADE_DATES);
    reportDirtyPrices();
    reportPrice(jdbc, CLEAN_BOND, "2026-10-01", "100.00");
    reportPrice(jdbc, CLEAN_BOND, "2026-10-02", "100.00");

    YieldCounts counts = processBhavcopy("2026-10-02", BOND, CLEAN_BOND, PLAIN_BOND);

    assertThat(counts.basis().byChange()).containsExactly(Map.entry("NEW", 3));
    assertThat(decisions())
        .containsExactly(
            BOND.value() + " DIRTY SOURCE clean=0 dirty=2",
            CLEAN_BOND.value() + " CLEAN SOURCE clean=2 dirty=0",
            PLAIN_BOND.value() + " CLEAN DEFAULT clean=0 dirty=0");
    List<Map<String, Object>> rows =
        jdbc.sql(
                "SELECT isin, price_basis, price_basis_source, calculation_version,"
                    + " dirty_price = 100 AS dirty_is_close, clean_price = 100 AS clean_is_close"
                    + " FROM securities_data.security_yields ORDER BY isin")
            .query()
            .listOfRows();
    assertThat(rows).hasSize(3);
    assertThat(rows.get(0))
        .containsEntry("price_basis", "DIRTY")
        .containsEntry("price_basis_source", "SOURCE")
        .containsEntry("dirty_is_close", true)
        .containsEntry("clean_is_close", false);
    assertThat(rows.get(1))
        .containsEntry("price_basis", "CLEAN")
        .containsEntry("price_basis_source", "SOURCE")
        .containsEntry("clean_is_close", true);
    assertThat(rows.get(2))
        .containsEntry("price_basis", "CLEAN")
        .containsEntry("price_basis_source", "DEFAULT")
        .containsEntry("calculation_version", 4);
  }

  // I-YLD-12: no reported-trades file at all leaves the decision to the other evidence
  @Test
  void missingReportedTradesFileLeavesTheDecisionToTheOtherEvidence() {
    processBhavcopy("2026-10-02", BOND);

    assertThat(decisions()).containsExactly(BOND.value() + " CLEAN DEFAULT clean=0 dirty=0");
    assertThat(records())
        .singleElement()
        .satisfies(row -> assertThat(row).containsEntry("price_basis_source", "DEFAULT"));
  }

  // I-YLD-11, AC-6
  @Test
  void fgroupAndIcdmOfOneDateInEitherOrderLeaveIdenticalDecisionsAndRecords() {
    dayBeforeTheTwoJobs();
    processBhavcopy("2026-10-02", BOND);
    processReportedTrades("2026-10-02", Map.of(BOND, "97.77"));
    final List<String> fgroupFirst = snapshot();

    dayBeforeTheTwoJobs();
    processReportedTrades("2026-10-02", Map.of(BOND, "97.77"));
    processBhavcopy("2026-10-02", BOND);

    assertThat(snapshot()).isEqualTo(fgroupFirst);
    assertThat(decisions()).containsExactly(BOND.value() + " DIRTY SOURCE clean=0 dirty=2");
    assertThat(records())
        .hasSize(3)
        .allSatisfy(row -> assertThat(row).containsEntry("price_basis", "DIRTY"));
  }

  // I-YLD-11: jobs of two trade dates sharing bonds, at once, both commit without deadlock
  @Test
  void jobsOfTwoTradeDatesSharingBondsBothCommitWithoutDeadlock() throws Exception {
    seedBond(CLEAN_BOND, TRADE_DATES);
    ExecutorService threads = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      Future<YieldCounts> fgroup =
          threads.submit(
              () -> {
                start.await();
                return processBhavcopy("2026-10-02", CLEAN_BOND, BOND);
              });
      Future<YieldWrite> icdm =
          threads.submit(
              () -> {
                start.await();
                return processReportedTrades(
                    "2026-10-01", Map.of(BOND, "97.85", CLEAN_BOND, "100.00"));
              });
      start.countDown();

      assertThat(fgroup.get(60, TimeUnit.SECONDS).total()).isEqualTo(2);
      assertThat(icdm.get(60, TimeUnit.SECONDS)).isNotNull();
    } finally {
      threads.shutdownNow();
    }
    assertThat(decisions()).hasSize(2);
  }

  // I-YLD-12, AC-6
  @Test
  void reprocessingEitherFileRewritesIdenticalRowsAndDecisions() {
    dayBeforeTheTwoJobs();
    processBhavcopy("2026-10-02", BOND);
    processReportedTrades("2026-10-02", Map.of(BOND, "97.77"));
    final List<String> before = snapshot();

    YieldCounts bhavcopyAgain = processBhavcopy("2026-10-02", BOND);
    YieldWrite icdmAgain = processReportedTrades("2026-10-02", Map.of(BOND, "97.77"));

    assertThat(bhavcopyAgain.basis().byChange()).containsExactly(Map.entry("UNCHANGED", 1));
    assertThat(icdmAgain.counts().basis().byChange()).containsExactly(Map.entry("UNCHANGED", 1));
    assertThat(snapshot()).isEqualTo(before);
  }

  // I-YLD-12, AC-6: an older file processed late decides again and recomputes every summary
  @Test
  void olderFileProcessedLateDecidesAgainAndRecomputesEveryStoredSummary() {
    reportPrice("2026-10-02", "97.77");
    processBhavcopy("2026-10-02", BOND);
    assertThat(decisions()).containsExactly(BOND.value() + " CLEAN DEFAULT clean=0 dirty=1");

    YieldWrite late = processReportedTrades("2026-10-01", Map.of(BOND, "97.85"));

    assertThat(late.counts().basis().byChange()).containsExactly(Map.entry("BASIS_CHANGED", 1));
    assertThat(late.counts().basis().recomputedSummaries()).isEqualTo(3);
    assertThat(late.counts().total()).isEqualTo(3);
    assertThat(records())
        .extracting(row -> row.get("trade_date"))
        .containsExactlyElementsOf(TRADE_DATES);
    assertThat(records()).allSatisfy(row -> assertThat(row).containsEntry("price_basis", "DIRTY"));
  }

  /**
   * The state before the two jobs of 2 Oct 2026: nothing derived, no summary of that day, the dirty
   * reported price of 1 Oct, and 1 Oct's bhavcopy processed (one dirty vote: undecided).
   */
  private void dayBeforeTheTwoJobs() {
    jdbc.sql("DELETE FROM securities_data.security_yields").update();
    jdbc.sql("DELETE FROM securities_data.security_price_bases").update();
    jdbc.sql("DELETE FROM securities_data.security_reported_trade_summaries").update();
    jdbc.sql(
            "DELETE FROM securities_data.security_daily_market_summaries"
                + " WHERE trade_date = DATE '2026-10-02'")
        .update();
    reportPrice("2026-10-01", "97.85");
    processBhavcopy("2026-10-01", BOND);
  }

  /**
   * One bhavcopy job, as its publication runs it as the worker: in one transaction, locks the bonds
   * in ISIN order, stores their summaries of the day and records their yields.
   */
  private YieldCounts processBhavcopy(String date, Isin... bonds) {
    List<Isin> ordered = Stream.of(bonds).sorted(Comparator.comparing(Isin::value)).toList();
    return Objects.requireNonNull(
        worker.execute(
            status -> {
              ordered.forEach(workerStore::lockSecurity);
              ordered.forEach(isin -> storeSummary(jdbc, isin, date));
              return bhavcopy.recordFor(
                  ordered.stream().map(isin -> summary(isin, date)).toList(), NOW);
            }));
  }

  /** One reported-trades job: locks in ISIN order, stores the prices and reviews the bonds. */
  private YieldWrite processReportedTrades(String date, Map<Isin, String> prices) {
    List<Isin> ordered =
        prices.keySet().stream().sorted(Comparator.comparing(Isin::value)).toList();
    return Objects.requireNonNull(
        worker.execute(
            status -> {
              ordered.forEach(workerStore::lockSecurity);
              ordered.forEach(
                  isin -> reportPrice(jdbc, isin, date, Objects.requireNonNull(prices.get(isin))));
              return reportedTrades.reviewFor(ordered, NOW);
            }));
  }

  private static DailyMarketSummary summary(Isin isin, String date) {
    return new DailyMarketSummary(
        isin,
        TradeDate.parseIso(date),
        ExchangeName.of("BSE"),
        null,
        null,
        null,
        null,
        new BigDecimal("100"),
        BigInteger.valueOf(1000),
        BigInteger.valueOf(3),
        new BigDecimal("100000"),
        new BigDecimal("100"),
        null,
        new SourceReference(new JobId(UUID.randomUUID()), "b.csv", "2"));
  }

  private List<String> decisions() {
    return jdbc.sql(
            "SELECT isin || ' ' || price_basis || ' ' || price_basis_source || ' clean='"
                + " || source_clean_days || ' dirty=' || source_dirty_days"
                + " FROM securities_data.security_price_bases ORDER BY isin")
        .query(String.class)
        .list();
  }

  /** Every record and decision without the two times a rewrite changes (LLD 26.6). */
  private List<String> snapshot() {
    List<String> rows =
        new ArrayList<>(
            jdbc.sql(
                    "SELECT (to_jsonb(y) - 'computed_at')::text FROM"
                        + " securities_data.security_yields y ORDER BY isin, trade_date")
                .query(String.class)
                .list());
    rows.addAll(
        jdbc.sql(
                "SELECT (to_jsonb(b) - 'decided_at')::text FROM"
                    + " securities_data.security_price_bases b ORDER BY isin")
            .query(String.class)
            .list());
    return rows;
  }
}
