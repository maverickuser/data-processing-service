package com.bondplatform.dataprocessing.bondyield.application;

import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.NOW;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.bond;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.prices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeBases;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeInputs;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeStore;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The recompute used on an NSDL publish (U-YLD-10, recomputer side). */
class RecomputeBondYieldsTest {

  private static final String ISIN = "INE000000001";

  private final FakeInputs inputs = new FakeInputs();
  private final FakeStore store = new FakeStore();
  private final FakeBases bases = new FakeBases();
  private final RecomputeBondYields recomputer =
      new RecomputeBondYields(
          inputs,
          store,
          new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver())),
          YieldApplicationFixtures.review(inputs, bases, store),
          Clock.fixed(NOW.plusSeconds(3600), ZoneOffset.UTC));
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(RecomputeBondYields.class);

  @BeforeEach
  void setUp() {
    inputs.inputs.put(Isin.of(ISIN), bond());
    inputs.anchor = LocalDate.parse("2026-10-01");
    log.start();
    logger.addAppender(log);
  }

  @AfterEach
  void releaseLog() {
    logger.detachAppender(log);
  }

  @Test
  void recomputesOnlyTheTwelveMonthWindowAfterTheAnchorMinusTwelveMonths() {
    inputs.summaries.add(prices(ISIN, "2025-10-01", "100.00"));
    inputs.summaries.add(prices(ISIN, "2025-10-02", "100.00"));
    inputs.summaries.add(prices(ISIN, "2026-10-01", "100.00"));
    inputs.summaries.add(prices("INE000000002", "2026-10-01", "100.00"));

    YieldCounts counts = recomputer.recomputeFor(Isin.of(ISIN), NOW);

    assertThat(inputs.lastFrom).isEqualTo(LocalDate.parse("2025-10-01"));
    assertThat(store.written)
        .extracting(r -> r.tradeDate().toString())
        .containsExactly("2025-10-02", "2026-10-01");
    assertThat(store.times).containsExactly(NOW);
    assertThat(inputs.inputReads).containsExactly(java.util.List.of(Isin.of(ISIN)));
    assertThat(store.written).allSatisfy(r -> assertThat(r.isin().value()).isEqualTo(ISIN));
    assertThat(counts.total()).isEqualTo(2);
    assertThat(log.list.get(0).getFormattedMessage())
        .startsWith("Yields recomputed, isin=" + ISIN + ", summaries=2, available=2");
  }

  @Test
  void calculatorDefectStoresCalculationErrorAndTheRecomputeCompletes() {
    inputs.summaries.add(prices(ISIN, "2026-10-01", "100.00"));
    RecomputeBondYields failing =
        new RecomputeBondYields(
            inputs,
            store,
            new ContainedCalculation(
                org.mockito.Mockito.mock(
                    BondYieldCalculator.class,
                    invocation -> {
                      throw new IllegalStateException("defect");
                    })),
            YieldApplicationFixtures.review(inputs, bases, store),
            Clock.fixed(NOW, ZoneOffset.UTC));

    YieldCounts counts = failing.recomputeFor(Isin.of(ISIN), NOW);

    assertThat(counts.count("CALCULATION_ERROR")).isEqualTo(1);
    assertThat(store.written).hasSize(1);
  }

  @Test
  void withNoBseSummaryAnywhereNothingIsWritten() {
    inputs.anchor = null;

    assertThat(recomputer.recomputeFor(Isin.of(ISIN), NOW).total()).isZero();
    assertThat(store.times).isEmpty();
  }

  @Test
  void bondWithNothingInTheWindowWritesNothing() {
    inputs.summaries.add(prices(ISIN, "2024-01-01", "100.00"));

    assertThat(recomputer.recomputeFor(Isin.of(ISIN), NOW).total()).isZero();
    assertThat(store.times).isEmpty();
    assertThat(inputs.inputReads).isEmpty();
  }

  @Test
  void storeFailurePropagates() {
    inputs.summaries.add(prices(ISIN, "2026-10-01", "100.00"));
    store.failure = new IllegalStateException("upsert");

    assertThatThrownBy(() -> recomputer.recomputeFor(Isin.of(ISIN), NOW)).hasMessage("upsert");
  }

  @Test
  void runsOnlyInsideTheCallersTransaction() throws NoSuchMethodException {
    Method method = RecomputeBondYields.class.getMethod("recomputeFor", Isin.class, Instant.class);

    assertThat(method.getAnnotation(Transactional.class).propagation())
        .isEqualTo(Propagation.MANDATORY);
  }

  @Test
  void recomputeAllWritesEveryDateOfOneBondAfterLockingItsRowUnderThirtySecondWait() {
    inputs.summaries.add(prices(ISIN, "2024-01-01", "100.00"));
    inputs.summaries.add(prices(ISIN, "2026-10-01", "100.00"));
    inputs.summaries.add(prices("INE000000002", "2026-10-01", "100.00"));

    YieldCounts counts = recomputer.recomputeAll(Isin.of(ISIN), NOW);

    assertThat(counts.total()).isEqualTo(2);
    assertThat(store.written).extracting(r -> r.isin().value()).containsOnly(ISIN);
    assertThat(store.written).hasSize(2);
    assertThat(store.times).containsExactly(NOW);
    assertThat(inputs.lastFrom).isNull();
    assertThat(store.lockWait).isEqualTo(java.time.Duration.ofSeconds(30));
    assertThat(store.calls).containsExactly("limit", "lock " + ISIN, "upsert");
  }

  @Test
  void recomputeAllOfBondWithoutBseSummariesWritesNothing() {
    assertThat(recomputer.recomputeAll(Isin.of(ISIN), NOW).total()).isZero();
    assertThat(store.times).isEmpty();
    assertThat(inputs.inputReads).isEmpty();
  }

  @Test
  void recomputeAllPropagatesFailureAndRunsInItsOwnRequiredTransaction()
      throws NoSuchMethodException {
    inputs.summaries.add(prices(ISIN, "2026-10-01", "100.00"));
    inputs.failure = new IllegalStateException("read");

    assertThatThrownBy(() -> recomputer.recomputeAll(Isin.of(ISIN), NOW)).hasMessage("read");
    Method method = RecomputeBondYields.class.getMethod("recomputeAll", Isin.class, Instant.class);
    assertThat(method.getAnnotation(Transactional.class).propagation())
        .isEqualTo(Propagation.REQUIRED);
  }

  /** Two dirty votes in the bond's window: the review decides {@code DIRTY}, {@code SOURCE}. */
  private void dirtyEvidence() {
    inputs.evidence.put(
        Isin.of(ISIN),
        java.util.List.of(
            YieldApplicationFixtures.evidenceDay("2026-10-01", "97.85"),
            YieldApplicationFixtures.evidenceDay("2026-10-02", "97.77")));
  }

  private void storedCleanDefault() {
    bases.stored.put(
        Isin.of(ISIN),
        new PriceBasisDecision(
            PriceBasis.CLEAN,
            PriceBasisSource.DEFAULT,
            LocalDate.parse("2026-10-02"),
            0,
            0,
            0,
            null,
            null));
  }

  // U-YLD-24: the NSDL recompute reviews the bond and computes its window on the decision in force
  @Test
  void nsdlRecomputeComputesTheWindowOnTheDecisionInForceAndLogsItsCounts() {
    inputs.summaries.add(prices(ISIN, "2026-10-01", "100.00"));
    dirtyEvidence();

    YieldCounts counts = recomputer.recomputeFor(Isin.of(ISIN), NOW);

    assertThat(bases.upserts).hasSize(1);
    assertThat(store.written)
        .singleElement()
        .satisfies(r -> assertThat(r.priceBasis()).isEqualTo(PriceBasis.DIRTY));
    assertThat(counts.basis().byChange()).containsExactly(java.util.Map.entry("NEW", 1));
    // U-YLD-25: the decision fields, counts only
    assertThat(log.list.get(0).getFormattedMessage())
        .contains("basisClean=0, basisDirty=1", "sourceReported=1", "basisNew=1")
        .doesNotContain("97.85", "100.00");
  }

  // U-YLD-24: on a basis change the review recomputed every summary, so the window is not again
  @Test
  void nsdlRecomputeOnBasisChangeWritesEverySummaryOnce() {
    inputs.summaries.add(prices(ISIN, "2024-01-01", "100.00"));
    inputs.summaries.add(prices(ISIN, "2026-10-01", "100.00"));
    dirtyEvidence();
    storedCleanDefault();

    YieldCounts counts = recomputer.recomputeFor(Isin.of(ISIN), NOW);

    assertThat(store.calls).containsExactly("upsert");
    assertThat(store.written)
        .extracting(r -> r.tradeDate().toString())
        .containsExactly("2024-01-01", "2026-10-01");
    assertThat(counts.total()).isEqualTo(2);
    assertThat(counts.basis().recomputedSummaries()).isEqualTo(2);
    assertThat(counts.basis().byChange()).containsExactly(java.util.Map.entry("BASIS_CHANGED", 1));
  }

  // U-YLD-24: the full recompute reviews once and recomputes once, every date on the new basis
  @Test
  void recomputeAllReviewsOnceAndComputesEveryDateOnceOnTheDecisionInForce() {
    inputs.summaries.add(prices(ISIN, "2024-01-01", "100.00"));
    inputs.summaries.add(prices(ISIN, "2026-10-01", "100.00"));
    dirtyEvidence();
    storedCleanDefault();

    YieldCounts counts = recomputer.recomputeAll(Isin.of(ISIN), NOW);

    assertThat(bases.reads).hasSize(1);
    assertThat(store.calls).containsExactly("limit", "lock " + ISIN, "upsert");
    assertThat(store.written)
        .extracting(r -> r.tradeDate().toString())
        .containsExactly("2024-01-01", "2026-10-01");
    assertThat(store.written)
        .allSatisfy(r -> assertThat(r.priceBasis()).isEqualTo(PriceBasis.DIRTY));
    assertThat(counts.basis().byChange()).containsExactly(java.util.Map.entry("BASIS_CHANGED", 1));
    assertThat(counts.basis().recomputedSummaries()).isZero();
  }

  @Test
  void theRecomputedLineCountsPromotedRecords() {
    // U-YLD-13 extended (decision 0031)
    inputs.inputs.put(Isin.of(ISIN), YieldApplicationFixtures.partialOnlyBond());
    inputs.summaries.add(prices(ISIN, "2026-10-01", "99.00"));

    YieldCounts counts = recomputer.recomputeFor(Isin.of(ISIN), NOW);

    assertThat(counts.partialAsFinal()).isEqualTo(1);
    assertThat(log.list.get(0).getFormattedMessage())
        .startsWith("Yields recomputed, isin=" + ISIN + ", summaries=1, available=1")
        .contains(
            "calculationError=0, tooCloseToMaturity=0, priceBasisUnknown=0,"
                + " partialAsFinal=1, scaledAmounts=0, lowRedemptionTotal=0, "
                + "scheduleRepaired=0, scheduleMismatch=0, unitRedemptions=0, principalDerived=0")
        .doesNotContain("50.00", "99.00");
  }
}
