package com.bondplatform.dataprocessing.bondyield.application;

import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.NOW;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.bond;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.evidenceDay;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.prices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeBases;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeInputs;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeStore;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** U-YLD-24 (reported-trades part): the reviewer behind the reported-trades publication. */
class ReviewReportedTradeBasesTest {

  private static final Isin TRADED = Isin.of("INE000000001");
  private static final Isin NO_SUMMARY = Isin.of("INE000000002");

  private final FakeInputs inputs = new FakeInputs();
  private final FakeBases bases = new FakeBases();
  private final FakeStore store = new FakeStore();
  private final ReviewReportedTradeBases reviewer =
      new ReviewReportedTradeBases(
          inputs,
          YieldApplicationFixtures.review(inputs, bases, store),
          Clock.fixed(NOW, ZoneOffset.UTC));

  private void dirtyEvidence() {
    inputs.inputs.put(TRADED, bond());
    inputs.evidence.put(
        TRADED, List.of(evidenceDay("2026-10-01", "97.85"), evidenceDay("2026-10-02", "97.77")));
  }

  @Test
  void reviewsOnlyTheLockedBondsWithSomeBseSummary() {
    dirtyEvidence();

    YieldWrite write = reviewer.reviewFor(List.of(TRADED, NO_SUMMARY), NOW);

    assertThat(inputs.inputReads).containsExactly(List.of(TRADED, NO_SUMMARY));
    assertThat(bases.stored).containsOnlyKeys(TRADED);
    assertThat(write.counts().basis().byDecision())
        .containsExactly(Map.entry(new PriceBasisCounts.Decision("DIRTY", "SOURCE"), 1));
    assertThat(write.counts().total()).isZero();
    assertThat(store.written).isEmpty();
  }

  @Test
  void basisChangeRecomputesEveryStoredSummaryTheFilesDayIncluded() {
    dirtyEvidence();
    inputs.summaries.add(prices(TRADED.value(), "2026-10-01", "100.00"));
    inputs.summaries.add(prices(TRADED.value(), "2026-10-02", "100.00"));
    bases.stored.put(
        TRADED,
        new PriceBasisDecision(
            PriceBasis.CLEAN,
            PriceBasisSource.DEFAULT,
            LocalDate.parse("2026-10-01"),
            0,
            0,
            0,
            null,
            null));

    YieldWrite write = reviewer.reviewFor(List.of(TRADED), NOW);

    assertThat(store.written)
        .extracting(r -> r.tradeDate().toString())
        .containsExactly("2026-10-01", "2026-10-02");
    assertThat(write.counts().count(YieldCounts.AVAILABLE)).isEqualTo(2);
    assertThat(write.counts().basis().recomputedSummaries()).isEqualTo(2);
    assertThat(write.durationMillis()).isZero();
  }

  @Test
  void noLockedBondReadsNothing() {
    assertThat(reviewer.reviewFor(List.of(), NOW)).isEqualTo(YieldWrite.NONE);
    assertThat(inputs.inputReads).isEmpty();
    assertThat(bases.reads).isEmpty();
  }

  @Test
  void readFailurePropagates() {
    inputs.failure = new IllegalStateException("read");

    assertThatThrownBy(() -> reviewer.reviewFor(List.of(TRADED), NOW)).hasMessage("read");
  }

  @Test
  void runsOnlyInsideTheCallersTransaction() throws NoSuchMethodException {
    Method method =
        ReviewReportedTradeBases.class.getMethod("reviewFor", List.class, Instant.class);

    assertThat(method.getAnnotation(Transactional.class).propagation())
        .isEqualTo(Propagation.MANDATORY);
  }
}
