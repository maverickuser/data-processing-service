package com.bondplatform.dataprocessing.bondyield.application;

import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.NOW;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.bond;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.summary;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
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
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** U-YLD-09: recording a file (AC-1, AC-3, failure isolation). */
class RecordBondYieldsTest {

  private static final String ISIN = "INE000000001";

  private final FakeInputs inputs = new FakeInputs();
  private final FakeStore store = new FakeStore();
  private final FakeBases bases = new FakeBases();
  private final RecordBondYields recorder =
      new RecordBondYields(
          inputs,
          store,
          new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver())),
          YieldApplicationFixtures.review(inputs, bases, store),
          Clock.fixed(NOW.plusSeconds(3600), ZoneOffset.UTC));
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(RecordBondYields.class);

  @BeforeEach
  void captureLog() {
    inputs.inputs.put(Isin.of(ISIN), bond());
    log.start();
    logger.addAppender(log);
  }

  @AfterEach
  void releaseLog() {
    logger.detachAppender(log);
  }

  @Test
  void writesOneRecordPerBseSummaryAndNoneForAnotherExchange() {
    YieldCounts counts =
        recorder.recordFor(
            List.of(
                summary(ISIN, "2026-10-01", "BSE", "100.00"),
                summary(ISIN, "2026-09-30", "BSE", "99.00"),
                summary(ISIN, "2026-10-01", "NSE", "100.00")),
            NOW);

    assertThat(store.written).hasSize(2);
    assertThat(store.written).allSatisfy(r -> assertThat(r.exchangeName()).isEqualTo("BSE"));
    assertThat(store.times).containsExactly(NOW);
    assertThat(counts.total()).isEqualTo(2);
    assertThat(counts.count(YieldCounts.AVAILABLE)).isEqualTo(2);
    assertThat(inputs.inputReads).hasSize(1);
  }

  @Test
  void theVwapYieldUsesTurnoverOverVolumeInPaise() {
    recorder.recordFor(List.of(summary(ISIN, "2026-10-01", "BSE", "100.00")), NOW);

    assertThat(store.written.get(0).vwapPrice()).isEqualByComparingTo("100.00");
  }

  @Test
  void identicalInputsGiveIdenticalRecords() {
    List<com.bondplatform.dataprocessing.publication.domain.DailyMarketSummary> file =
        List.of(summary(ISIN, "2026-10-01", "BSE", "100.00"));

    recorder.recordFor(file, NOW);
    recorder.recordFor(file, NOW.plusSeconds(60));

    assertThat(store.written.get(0)).isEqualTo(store.written.get(1));
  }

  @Test
  void fileWithNoBseSummaryTouchesNoPort() {
    YieldCounts counts =
        recorder.recordFor(List.of(summary(ISIN, "2026-10-01", "NSE", "100.00")), NOW);

    assertThat(counts.total()).isZero();
    assertThat(store.written).isEmpty();
    assertThat(inputs.inputReads).isEmpty();
    assertThat(store.times).isEmpty();
  }

  @Test
  void bondWithNoStoredInputsGetsReasonNotFailure() {
    YieldCounts counts =
        recorder.recordFor(List.of(summary("INE000000009", "2026-10-01", "BSE", "100.00")), NOW);

    assertThat(counts.count("NO_CASH_FLOWS")).isEqualTo(1);
  }

  @Test
  void logsTheOutcomeCountsAndDurationButNoPrice() {
    recorder.recordFor(List.of(summary(ISIN, "2026-10-01", "BSE", "100.00")), NOW);

    ILoggingEvent event = log.list.get(0);
    assertThat(event.getLevel()).isEqualTo(Level.INFO);
    assertThat(event.getFormattedMessage())
        .startsWith("Yields recorded, summaries=1, available=1, outOfRange=0, noPrice=0")
        .contains("calculationError=0", "durationMs=0")
        .doesNotContain("100.00");
  }

  @Test
  void storeFailurePropagatesAndInputFailureToo() {
    store.failure = new IllegalStateException("upsert");
    assertThatThrownBy(
            () -> recorder.recordFor(List.of(summary(ISIN, "2026-10-01", "BSE", "100.00")), NOW))
        .hasMessage("upsert");

    inputs.failure = new IllegalStateException("read");
    assertThatThrownBy(
            () -> recorder.recordFor(List.of(summary(ISIN, "2026-10-01", "BSE", "100.00")), NOW))
        .hasMessage("read");
  }

  @Test
  void runsOnlyInsideTheCallersTransaction() throws NoSuchMethodException {
    Method method =
        RecordBondYields.class.getMethod("recordFor", List.class, java.time.Instant.class);

    assertThat(method.getAnnotation(Transactional.class).propagation())
        .isEqualTo(Propagation.MANDATORY);
  }

  private void dirtyEvidence() {
    inputs.evidence.put(
        Isin.of(ISIN),
        List.of(
            YieldApplicationFixtures.evidenceDay("2026-10-01", "97.85"),
            YieldApplicationFixtures.evidenceDay("2026-10-02", "97.77")));
  }

  // U-YLD-24: the bhavcopy reviews its bonds and computes the file on the decisions in force
  @Test
  void computesTheFileOnTheDecisionInForceAndLogsTheDecisionCounts() {
    dirtyEvidence();

    YieldCounts counts =
        recorder.recordFor(List.of(summary(ISIN, "2026-10-02", "BSE", "100.00")), NOW);

    assertThat(bases.stored)
        .extractingByKey(Isin.of(ISIN))
        .extracting(PriceBasisDecision::basis)
        .isEqualTo(PriceBasis.DIRTY);
    assertThat(store.written)
        .singleElement()
        .satisfies(
            r -> {
              assertThat(r.priceBasis()).isEqualTo(PriceBasis.DIRTY);
              assertThat(r.priceBasisSource()).isEqualTo(PriceBasisSource.SOURCE);
              assertThat(r.dirtyPrice()).isEqualByComparingTo("100.00");
            });
    assertThat(counts.basis().byDecision())
        .containsExactly(Map.entry(new PriceBasisCounts.Decision("DIRTY", "SOURCE"), 1));
    // U-YLD-25: the decision fields of LLD 26.8, counts only
    assertThat(log.list.get(0).getFormattedMessage())
        .contains(
            "calculationError=0, tooCloseToMaturity=0, priceBasisUnknown=0,"
                + " partialAsFinal=0, scaledAmounts=0, lowRedemptionTotal=0, "
                + "scheduleRepaired=0, scheduleMismatch=0, unitRedemptions=0, principalDerived=0,"
                + " basisClean=0, basisDirty=1, basisAccreted=0, sourceReported=1,"
                + " sourceInferred=0, sourceDefault=0, basisNew=1, basisSourceChanged=0,"
                + " basisChanged=0, basisRecomputedSummaries=0, durationMs=")
        .doesNotContain("97.77", "100.00", ISIN);
  }

  // U-YLD-24: a bond with no evidence is not decided and its record is CLEAN, DEFAULT
  @Test
  void bondWithoutEvidenceIsComputedCleanDefault() {
    recorder.recordFor(List.of(summary(ISIN, "2026-10-02", "BSE", "100.00")), NOW);

    assertThat(bases.upserts).isEmpty();
    assertThat(store.written.get(0).priceBasisSource()).isEqualTo(PriceBasisSource.DEFAULT);
  }

  // U-YLD-24: a basis change recomputes the bond's other days; the file's own day only once
  @Test
  void basisChangeRecomputesTheOtherDaysAndCountsThemWithTheFile() {
    inputs.summaries.add(YieldApplicationFixtures.prices(ISIN, "2026-10-01", "100.00"));
    inputs.summaries.add(YieldApplicationFixtures.prices(ISIN, "2026-10-02", "100.00"));
    bases.stored.put(
        Isin.of(ISIN),
        new PriceBasisDecision(
            PriceBasis.CLEAN,
            PriceBasisSource.DEFAULT,
            java.time.LocalDate.parse("2026-10-01"),
            0,
            0,
            0,
            null,
            null));
    dirtyEvidence();
    Logger reviewLogger = (Logger) LoggerFactory.getLogger(ReviewPriceBases.class);
    ListAppender<ILoggingEvent> reviewLog = new ListAppender<>();
    reviewLog.start();
    reviewLogger.addAppender(reviewLog);
    try {
      YieldCounts counts =
          recorder.recordFor(List.of(summary(ISIN, "2026-10-02", "BSE", "100.00")), NOW);

      assertThat(store.written)
          .extracting(r -> r.tradeDate().toString())
          .containsExactly("2026-10-01", "2026-10-02");
      assertThat(counts.total()).isEqualTo(2);
      assertThat(counts.basis().recomputedSummaries()).isOne();
      assertThat(log.list.get(0).getFormattedMessage())
          .startsWith("Yields recorded, summaries=2,")
          .contains("basisChanged=1, basisRecomputedSummaries=1");
      // U-YLD-25: the one line that names the bond, with enum names only
      assertThat(reviewLog.list)
          .singleElement()
          .satisfies(
              e -> {
                assertThat(e.getLevel()).isEqualTo(Level.INFO);
                assertThat(e.getFormattedMessage())
                    .isEqualTo(
                        "Price basis changed, isin="
                            + ISIN
                            + ", from=CLEAN, to=DIRTY,"
                            + " source=SOURCE");
              });
    } finally {
      reviewLogger.detachAppender(reviewLog);
    }
  }
}
