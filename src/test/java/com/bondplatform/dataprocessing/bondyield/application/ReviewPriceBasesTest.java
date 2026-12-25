package com.bondplatform.dataprocessing.bondyield.application;

import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.NOW;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.bond;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.prices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeBases;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeInputs;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeStore;
import com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.CouponTerms;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** U-YLD-23: the price basis review of LLD section 26.6 against in-memory ports. */
class ReviewPriceBasesTest {

  private static final Isin BOND = Isin.of("INE000000001");
  private static final Isin OTHER = Isin.of("INE000000002");
  private static final LocalDate LATEST = LocalDate.parse("2026-10-02");

  private final FakeInputs inputs = new FakeInputs();
  private final FakeBases bases = new FakeBases();
  private final FakeStore store = new FakeStore();
  private final ReviewPriceBases review =
      new ReviewPriceBases(
          inputs,
          bases,
          store,
          new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver())),
          new PriceBasisDecider(new BondYieldCalculator(new DecimalMath(), new YieldSolver())));

  @BeforeEach
  void seedTheBond() {
    inputs.inputs.put(BOND, bond());
    inputs.summaries.add(prices(BOND.value(), "2025-09-30", "100.00"));
    inputs.summaries.add(prices(BOND.value(), "2026-10-01", "100.00"));
    inputs.summaries.add(prices(BOND.value(), "2026-10-02", "100.00"));
  }

  /** Two days with no reported price: the bond decides {@code CLEAN}, {@code DEFAULT}. */
  private void noReportedPrices() {
    inputs.evidence.put(BOND, List.of(day("2026-10-01", null), day("2026-10-02", null)));
  }

  /** Two days whose reported price equals the close: two clean votes, {@code CLEAN/SOURCE}. */
  private void cleanReportedPrices() {
    inputs.evidence.put(BOND, List.of(day("2026-10-01", "100.00"), day("2026-10-02", "100.00")));
  }

  /**
   * Two days whose reported price is the close less about the accrued interest at settlement (79
   * and 82 days of a 184-day period of 5): two dirty votes, {@code DIRTY/SOURCE}.
   */
  private void dirtyReportedPrices() {
    inputs.evidence.put(BOND, List.of(day("2026-10-01", "97.85"), day("2026-10-02", "97.77")));
  }

  private static BasisEvidenceDay day(String date, @Nullable String reported) {
    return new BasisEvidenceDay(
        LocalDate.parse(date),
        new BigDecimal("100.00"),
        new BigDecimal("100"),
        BigInteger.valueOf(1000),
        BigInteger.valueOf(3),
        reported == null ? null : new BigDecimal(reported));
  }

  private static PriceBasisDecision stored(PriceBasis basis, PriceBasisSource source) {
    return new PriceBasisDecision(basis, source, LATEST, 0, 0, 0, null, null);
  }

  private PriceBasisReview run(Set<LocalDate> callerDays) {
    return review.review(List.of(BOND, BOND), inputs.inputs, callerDays, NOW);
  }

  @Test
  void newDecisionIsStoredAndRecomputesNothing() {
    noReportedPrices();

    PriceBasisReview result = run(Set.of());

    PriceBasisDecision decided = Objects.requireNonNull(result.decisions().get(BOND));
    assertThat(decided.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(decided.source()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(decided.evidenceThrough()).isEqualTo(LATEST);
    assertThat(bases.upserts).containsExactly(Map.of(BOND, decided));
    assertThat(bases.times).containsExactly(NOW);
    assertThat(bases.relabels).isEmpty();
    assertThat(store.written).isEmpty();
    assertThat(result.counts())
        .isEqualTo(
            new PriceBasisCounts(
                Map.of(new PriceBasisCounts.Decision("CLEAN", "DEFAULT"), 1), Map.of("NEW", 1), 0));
  }

  @Test
  void unchangedDecisionWithTheSameEvidenceWritesNothing() {
    noReportedPrices();
    bases.stored.put(BOND, stored(PriceBasis.CLEAN, PriceBasisSource.DEFAULT));

    PriceBasisReview result = run(Set.of());

    assertThat(bases.upserts).isEmpty();
    assertThat(bases.relabels).isEmpty();
    assertThat(store.written).isEmpty();
    assertThat(result.counts().byChange()).containsExactly(Map.entry("UNCHANGED", 1));
  }

  @Test
  void unchangedDecisionIsStoredWhenOnlyItsEvidenceDateMoved() {
    noReportedPrices();
    bases.stored.put(
        BOND,
        new PriceBasisDecision(
            PriceBasis.CLEAN, PriceBasisSource.DEFAULT, LATEST.minusDays(1), 0, 0, 0, null, null));

    run(Set.of());

    assertThat(bases.upserts).hasSize(1);
    assertThat(Objects.requireNonNull(bases.upserts.get(0).get(BOND)).evidenceThrough())
        .isEqualTo(LATEST);
    assertThat(store.written).isEmpty();
  }

  @Test
  void unchangedDecisionIsStoredWhenOnlyOneVoteCountChanged() {
    cleanReportedPrices();
    bases.stored.put(
        BOND,
        new PriceBasisDecision(
            PriceBasis.CLEAN, PriceBasisSource.SOURCE, LATEST, 3, 0, 0, null, null));

    PriceBasisReview result = run(Set.of());

    assertThat(Objects.requireNonNull(result.decisions().get(BOND)).sourceCleanDays()).isEqualTo(2);
    assertThat(bases.upserts).hasSize(1);
    assertThat(bases.relabels).isEmpty();
    assertThat(result.counts().byChange()).containsExactly(Map.entry("UNCHANGED", 1));
  }

  @Test
  void unchangedDecisionIsStoredWhenOnlyTheSlopeOrItsErrorChanged() {
    noReportedPrices();
    bases.stored.put(
        BOND,
        new PriceBasisDecision(
            PriceBasis.CLEAN,
            PriceBasisSource.DEFAULT,
            LATEST,
            0,
            0,
            0,
            new BigDecimal("0.0700"),
            null));

    run(Set.of());

    assertThat(bases.upserts).hasSize(1);
  }

  @Test
  void sourceChangeRelabelsAndChangesNoFigure() {
    noReportedPrices();
    bases.stored.put(BOND, stored(PriceBasis.CLEAN, PriceBasisSource.SOURCE));

    PriceBasisReview result = run(Set.of());

    assertThat(bases.upserts).hasSize(1);
    assertThat(bases.relabels).containsExactly(BOND.value() + " CLEAN DEFAULT " + NOW);
    assertThat(store.written).isEmpty();
    assertThat(result.counts().byChange()).containsExactly(Map.entry("SOURCE_CHANGED", 1));
    assertThat(result.counts().recomputedSummaries()).isZero();
  }

  @Test
  void basisChangeRecomputesEveryStoredSummaryButTheCallersOwn() {
    dirtyReportedPrices();
    bases.stored.put(BOND, stored(PriceBasis.CLEAN, PriceBasisSource.DEFAULT));

    PriceBasisReview result = run(Set.of(LocalDate.parse("2026-10-02")));

    assertThat(inputs.lastFrom).as("all dates, not a window").isNull();
    assertThat(store.written)
        .extracting(r -> r.tradeDate().toString())
        .containsExactly("2025-09-30", "2026-10-01");
    assertThat(store.written)
        .allSatisfy(
            r -> {
              assertThat(r.priceBasis()).isEqualTo(PriceBasis.DIRTY);
              assertThat(r.priceBasisSource()).isEqualTo(PriceBasisSource.SOURCE);
            });
    assertThat(store.times).containsExactly(NOW);
    assertThat(bases.relabels).isEmpty();
    assertThat(Objects.requireNonNull(result.decisions().get(BOND)).basis())
        .isEqualTo(PriceBasis.DIRTY);
    assertThat(result.counts())
        .isEqualTo(
            new PriceBasisCounts(
                Map.of(new PriceBasisCounts.Decision("DIRTY", "SOURCE"), 1),
                Map.of("BASIS_CHANGED", 1),
                2));
  }

  @Test
  void basisChangeWithOnlyTheCallersSummariesRecomputesNothing() {
    dirtyReportedPrices();
    bases.stored.put(BOND, stored(PriceBasis.CLEAN, PriceBasisSource.DEFAULT));

    PriceBasisReview result =
        run(
            Set.of(
                LocalDate.parse("2025-09-30"),
                LocalDate.parse("2026-10-01"),
                LocalDate.parse("2026-10-02")));

    assertThat(store.written).isEmpty();
    assertThat(result.counts().recomputedSummaries()).isZero();
    assertThat(result.counts().byChange()).containsExactly(Map.entry("BASIS_CHANGED", 1));
  }

  @Test
  void calculationFailureInTheRecomputeIsContainedPerSummary() {
    dirtyReportedPrices();
    bases.stored.put(BOND, stored(PriceBasis.CLEAN, PriceBasisSource.DEFAULT));
    BondYieldCalculator real = new BondYieldCalculator(new DecimalMath(), new YieldSolver());
    BondYieldCalculator calculator = mock(BondYieldCalculator.class);
    when(calculator.calculate(any(), any(), any()))
        .thenAnswer(
            call -> {
              YieldPrices summary = call.getArgument(0);
              if (summary.tradeDate().equals(LocalDate.parse("2025-09-30"))) {
                throw new IllegalStateException("defect");
              }
              return real.calculate(summary, call.getArgument(1), call.getArgument(2));
            });
    ReviewPriceBases contained =
        new ReviewPriceBases(
            inputs,
            bases,
            store,
            new ContainedCalculation(calculator),
            new PriceBasisDecider(new BondYieldCalculator(new DecimalMath(), new YieldSolver())));

    PriceBasisReview result = contained.review(List.of(BOND), inputs.inputs, Set.of(), NOW);

    assertThat(store.written).hasSize(3);
    BondYieldRecord failed = store.written.get(0);
    assertThat(failed.xirr().reason()).isEqualTo(YieldReason.CALCULATION_ERROR);
    assertThat(failed.priceBasis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(store.written.get(1).xirr().reason()).isNotEqualTo(YieldReason.CALCULATION_ERROR);
    assertThat(result.counts().recomputedSummaries()).isEqualTo(3);
  }

  @Test
  void defectInOneBondsDecisionKeepsItsStoredOneAndTheReviewGoesOn() {
    noReportedPrices();
    PriceBasisDecision before = stored(PriceBasis.DIRTY, PriceBasisSource.SOURCE);
    bases.stored.put(BOND, before);
    inputs.inputs.put(
        BOND,
        new YieldInputs(
            bond().cashFlows(),
            null,
            null,
            null,
            new CouponTerms(
                0, List.of(BigDecimal.TEN), true, true, false, false, true, BigDecimal.TEN)));
    inputs.inputs.put(OTHER, bond());
    inputs.summaries.add(prices(OTHER.value(), "2026-10-02", "100.00"));
    inputs.evidence.put(OTHER, List.of(day("2026-10-02", null)));

    PriceBasisReview result = review.review(List.of(BOND, OTHER), inputs.inputs, Set.of(), NOW);

    assertThat(result.decisions()).containsEntry(BOND, before).containsKey(OTHER);
    assertThat(bases.upserts).hasSize(1);
    assertThat(bases.upserts.get(0)).containsOnlyKeys(OTHER);
  }

  // U-YLD-73: the repaired accrual turns the reported prices into votes and moves a stored basis
  @Test
  void repairMovesStoredBasisAndRecomputes() {
    Instant recorded = Instant.parse("2026-01-01T00:00:00Z");
    List<StoredCashFlow> gap =
        List.of(
            flow("Interest", "2025-03-01", "8", recorded),
            flow("Interest", "2027-03-01", "8", recorded),
            flow("Interest", "2028-03-01", "8", recorded),
            flow("Full Redemption", "2028-03-01", "100", recorded));
    // The close less the accrued interest from the added 1 Mar 2026 coupon.
    inputs.evidence.put(BOND, List.of(day("2026-06-01", "97.96"), day("2026-06-02", "97.94")));
    bases.stored.put(BOND, stored(PriceBasis.CLEAN, PriceBasisSource.DEFAULT));
    YieldInputs published = new YieldInputs(gap, null, null, null, null);

    inputs.inputs.put(BOND, published);
    assertThat(run(Set.of()).counts().byChange()).doesNotContainKey("BASIS_CHANGED");
    assertThat(store.written).isEmpty();
    bases.stored.put(BOND, stored(PriceBasis.CLEAN, PriceBasisSource.DEFAULT));
    CouponTerms terms =
        new CouponTerms(
            1, List.of(new BigDecimal("8")), true, true, false, false, true, new BigDecimal("100"));
    inputs.inputs.put(BOND, new YieldInputs(gap, null, null, null, terms));
    PriceBasisReview result = run(Set.of());

    assertThat(result.counts().byChange()).containsExactly(Map.entry("BASIS_CHANGED", 1));
    assertThat(store.written)
        .hasSize(3)
        .allSatisfy(
            r -> {
              assertThat(r.priceBasis()).isEqualTo(PriceBasis.DIRTY);
              assertThat(r.scheduleRepair()).isNotNull();
            });
  }

  @Test
  void bondWithoutBseSummaryIsNotReviewed() {
    noReportedPrices();

    PriceBasisReview result = review.review(List.of(OTHER, BOND), inputs.inputs, Set.of(), NOW);

    assertThat(result.decisions()).containsOnlyKeys(BOND);
    assertThat(bases.upserts.get(0)).containsOnlyKeys(BOND);
    assertThat(bases.reads).containsExactly(List.of(BOND, OTHER));
  }

  @Test
  void bondWithoutStoredInputsDecidesCleanDefault() {
    cleanReportedPrices();
    inputs.inputs.clear();

    PriceBasisReview result = run(Set.of());

    assertThat(Objects.requireNonNull(result.decisions().get(BOND)).source())
        .isEqualTo(PriceBasisSource.DEFAULT);
  }

  @Test
  void noBondsReadsNothing() {
    PriceBasisReview result = review.review(List.of(), Map.of(), Set.of(), NOW);

    assertThat(result.decisions()).isEmpty();
    assertThat(result.counts()).isEqualTo(PriceBasisCounts.none());
    assertThat(bases.reads).isEmpty();
  }

  @Test
  void portFailurePropagates() {
    noReportedPrices();
    bases.failure = new IllegalStateException("database down");

    assertThatThrownBy(() -> run(Set.of())).isSameAs(bases.failure);
  }

  @Test
  void storeFailureInTheRecomputePropagates() {
    dirtyReportedPrices();
    bases.stored.put(BOND, stored(PriceBasis.CLEAN, PriceBasisSource.DEFAULT));
    store.failure = new IllegalStateException("database down");

    assertThatThrownBy(() -> run(Set.of())).isSameAs(store.failure);
  }

  @Test
  void evidenceReadFailurePropagates() {
    inputs.failure = new IllegalStateException("database down");

    assertThatThrownBy(() -> run(Set.of())).isSameAs(inputs.failure);
  }

  @Test
  void reviewRunsOnlyInsideTheCallersTransaction() throws NoSuchMethodException {
    Method method =
        ReviewPriceBases.class.getMethod(
            "review", Collection.class, Map.class, Set.class, Instant.class);
    assertThat(method.getAnnotation(Transactional.class).propagation())
        .isEqualTo(Propagation.MANDATORY);
  }
}
