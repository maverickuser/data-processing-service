package com.bondplatform.dataprocessing.bondyield.application;

import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.bond;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.prices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.CouponTerms;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.MaturityProximityRule;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** U-YLD-09 (containment) and U-YLD-10 (the calculator that throws). */
class ContainedCalculationTest {

  private static final String BAD = "INE000000002";
  private static final String GOOD = "INE000000001";

  private final BondYieldCalculator calculator = mock(BondYieldCalculator.class);
  private final ContainedCalculation contained = new ContainedCalculation(calculator);
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(ContainedCalculation.class);

  @BeforeEach
  void captureLog() {
    log.start();
    logger.addAppender(log);
  }

  @AfterEach
  void releaseLog() {
    logger.detachAppender(log);
  }

  private void badBondThrows(RuntimeException failure) {
    BondYieldCalculator real = new BondYieldCalculator(new DecimalMath(), new YieldSolver());
    when(calculator.calculate(any(), any(), any()))
        .thenAnswer(
            call -> {
              YieldPrices p = call.getArgument(0);
              if (p.isin().equals(Isin.of(BAD))) {
                throw failure;
              }
              return real.calculate(p, call.getArgument(1), PriceBasisDecision.cleanDefault());
            });
  }

  @Test
  void failingBondGetsCalculationErrorAndTheRestCompute() {
    badBondThrows(new IllegalStateException("secret 123.45"));
    List<YieldPrices> input =
        List.of(
            prices(GOOD, "2026-10-01", "100.00"),
            prices(BAD, "2026-10-01", "100.00"),
            prices(BAD, "2026-09-30", "100.00"),
            prices(BAD, "2026-09-29", "100.00"));

    List<BondYieldRecord> records =
        contained.calculate(input, Map.of(Isin.of(GOOD), bond(), Isin.of(BAD), bond()), Map.of());

    assertThat(records).hasSize(4);
    assertThat(records.get(0).xirr().reason()).isNull();
    assertThat(records.get(0).xirr().value()).isNotNull();
    for (int i = 1; i < 4; i++) {
      BondYieldRecord failed = records.get(i);
      assertThat(failed.xirr().reason()).isEqualTo(YieldReason.CALCULATION_ERROR);
      assertThat(failed.streetYield().reason()).isEqualTo(YieldReason.CALCULATION_ERROR);
      assertThat(failed.vwapYield().reason()).isEqualTo(YieldReason.CALCULATION_ERROR);
      assertThat(failed.cleanPrice()).isNull();
      assertThat(failed.isin()).isEqualTo(Isin.of(BAD));
      assertThat(failed.tradeDate()).isEqualTo(input.get(i).tradeDate());
    }
    assertThat(records.get(1).settlementDate()).isEqualTo(LocalDate.parse("2026-10-02"));
  }

  @Test
  void oneWarnLinePerBondNamesIsinCountFirstDateClassAndFrameButNoMessage() {
    badBondThrows(new IllegalStateException("secret 123.45"));

    contained.calculate(
        List.of(
            prices(BAD, "2026-10-01", "100.00"),
            prices(BAD, "2026-09-30", "100.00"),
            prices(BAD, "2026-09-29", "100.00"),
            prices(GOOD, "2026-10-01", "100.00")),
        Map.of(),
        Map.of());

    assertThat(log.list).hasSize(1);
    ILoggingEvent event = log.list.get(0);
    assertThat(event.getLevel()).isEqualTo(Level.WARN);
    String line = event.getFormattedMessage();
    assertThat(line)
        .startsWith("Yield calculation failed")
        .contains("isin=" + BAD, "summaries=3", "firstTradeDate=2026-10-01")
        .contains("exceptionClass=java.lang.IllegalStateException")
        .contains("topFrame=" + ContainedCalculationTest.class.getName())
        .doesNotContain("secret")
        .doesNotContain("123.45");
    assertThat(event.getThrowableProxy()).isNull();
  }

  @Test
  void invariantViolationWhileBuildingTheRecordIsContained() {
    when(calculator.calculate(any(), any(), any()))
        .thenAnswer(
            call -> {
              YieldPrices p = call.getArgument(0);
              return new BondYieldRecord(
                  p.isin(),
                  p.tradeDate(),
                  p.exchangeName(),
                  0,
                  p.tradeDate(),
                  null,
                  null,
                  null,
                  null,
                  null,
                  com.bondplatform.dataprocessing.screener.domain.YieldFigure.absent(
                      YieldReason.NO_PRICE),
                  com.bondplatform.dataprocessing.screener.domain.YieldFigure.absent(
                      YieldReason.NO_PRICE),
                  com.bondplatform.dataprocessing.screener.domain.YieldFigure.absent(
                      YieldReason.NO_PRICE),
                  null,
                  null);
            });

    List<BondYieldRecord> records =
        contained.calculate(List.of(prices(BAD, "2026-10-01", "100.00")), Map.of(), Map.of());

    assertThat(records.get(0).xirr().reason()).isEqualTo(YieldReason.CALCULATION_ERROR);
    assertThat(log.list.get(0).getFormattedMessage())
        .contains("exceptionClass=java.lang.IllegalArgumentException");
  }

  @Test
  void exceptionWithoutStackStillLogs() {
    RuntimeException bare =
        new RuntimeException("x", null, false, false) {
          private static final long serialVersionUID = 1L;
        };
    badBondThrows(bare);

    contained.calculate(List.of(prices(BAD, "2026-10-01", "100.00")), Map.of(), Map.of());

    assertThat(log.list.get(0).getFormattedMessage()).contains("topFrame=unknown");
  }

  @Test
  void errorIsNotCaught() {
    when(calculator.calculate(any(), any(), any())).thenThrow(new StackOverflowError());

    assertThatThrownBy(
            () ->
                contained.calculate(
                    List.of(prices(BAD, "2026-10-01", "100.00")), Map.of(), Map.of()))
        .isInstanceOf(StackOverflowError.class);
  }

  @Test
  void bondWithNoEntryGetsEmptyInputs() {
    when(calculator.calculate(any(), any(), any()))
        .thenAnswer(
            call -> {
              YieldInputs in = call.getArgument(1);
              assertThat(in.cashFlows()).isEmpty();
              return BondYieldRecord.failed(
                  call.getArgument(0),
                  LocalDate.parse("2026-10-02"),
                  PriceBasisDecision.cleanDefault());
            });

    assertThat(
            contained.calculate(List.of(prices(GOOD, "2026-10-01", "100.00")), Map.of(), Map.of()))
        .hasSize(1);
  }

  @Test
  void countsGroupByHeadlineOutcome() {
    BondYieldCalculator real = new BondYieldCalculator(new DecimalMath(), new YieldSolver());
    ContainedCalculation realContained = new ContainedCalculation(real);

    List<BondYieldRecord> records =
        realContained.calculate(
            List.of(prices(GOOD, "2026-10-01", "100.00"), prices(BAD, "2026-10-01", null)),
            Map.of(Isin.of(GOOD), bond()),
            Map.of());
    YieldCounts counts = ContainedCalculation.countsOf(records);

    assertThat(counts.count(YieldCounts.AVAILABLE)).isEqualTo(1);
    assertThat(counts.count("NO_PRICE")).isEqualTo(1);
    assertThat(counts.total()).isEqualTo(2);
  }

  @Test
  void eachSummaryIsCalculatedOnItsBondsDecisionAndFailuresKeepIt() {
    PriceBasisDecision dirty =
        new PriceBasisDecision(
            com.bondplatform.dataprocessing.screener.domain.PriceBasis.DIRTY,
            com.bondplatform.dataprocessing.screener.domain.PriceBasisSource.SOURCE,
            null,
            0,
            2,
            0,
            null,
            null);
    BondYieldCalculator real = new BondYieldCalculator(new DecimalMath(), new YieldSolver());
    when(calculator.calculate(any(), any(), any()))
        .thenAnswer(
            call -> {
              YieldPrices p = call.getArgument(0);
              if (p.isin().equals(Isin.of(BAD))) {
                throw new IllegalStateException("defect");
              }
              return real.calculate(p, call.getArgument(1), call.getArgument(2));
            });

    List<BondYieldRecord> records =
        contained.calculate(
            List.of(prices(GOOD, "2026-10-01", "100.00"), prices(BAD, "2026-10-01", "100.00")),
            Map.of(Isin.of(GOOD), bond()),
            Map.of(Isin.of(GOOD), dirty, Isin.of(BAD), dirty));
    List<BondYieldRecord> defaults =
        contained.calculate(
            List.of(prices(GOOD, "2026-10-01", "100.00")), Map.of(Isin.of(GOOD), bond()), Map.of());

    assertThat(records.get(0).priceBasis()).isEqualTo(dirty.basis());
    assertThat(records.get(0).dirtyPrice()).isEqualByComparingTo("100.00");
    assertThat(records.get(1).xirr().reason()).isEqualTo(YieldReason.CALCULATION_ERROR);
    assertThat(records.get(1).priceBasis()).isEqualTo(dirty.basis());
    assertThat(records.get(1).priceBasisSource()).isEqualTo(dirty.source());
    assertThat(defaults.get(0).priceBasis()).isEqualTo(PriceBasisDecision.cleanDefault().basis());
    assertThat(defaults.get(0).priceBasisSource())
        .isEqualTo(PriceBasisDecision.cleanDefault().source());
  }

  @Test
  void countsOfCountsTheVersionThreeFlags() {
    // U-YLD-31, U-YLD-34: the counts beside the outcomes, never among them
    ContainedCalculation real =
        new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));
    List<BondYieldRecord> records =
        real.calculate(
            List.of(
                prices(GOOD, "2026-10-01", "99.00"),
                prices(BAD, "2026-10-01", "99.00"),
                prices("INE000000003", "2026-10-01", "99.00")),
            Map.of(
                Isin.of(GOOD), YieldApplicationFixtures.partialOnlyBond(),
                Isin.of(BAD), YieldApplicationFixtures.lowTotalBond(),
                Isin.of("INE000000003"), bond()),
            Map.of());

    YieldCounts counts = ContainedCalculation.countsOf(records);
    assertThat(counts.partialAsFinal()).isEqualTo(1);
    assertThat(counts.scaledAmounts()).isZero();
    assertThat(counts.lowRedemptionTotal()).isEqualTo(1);
    assertThat(counts.byOutcome())
        .containsEntry("AVAILABLE", 2)
        .containsEntry("MISSING_FUTURE_AMOUNTS", 1);
    assertThat(ContainedCalculation.countsOf(List.of()).partialAsFinal()).isZero();
  }

  // U-YLD-38 (decision 0032): the rule runs on every record returned and is counted by the XIRR
  @Test
  void theProximityRuleRunsOnEveryRecordAndIsCountedByItsHeadlineReason() {
    ContainedCalculation real =
        new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));
    // bond() redeems 2028-01-15: a trade of 2027-10-15 settles 89 days before it and one of
    // 2027-10-14 settles 92 days before.
    List<BondYieldRecord> records =
        real.calculate(
            List.of(prices(GOOD, "2027-10-15", "100.00"), prices(GOOD, "2027-10-14", "100.00")),
            Map.of(Isin.of(GOOD), bond()),
            Map.of());

    assertThat(records.get(0).xirr().reason()).isEqualTo(YieldReason.TOO_CLOSE_TO_MATURITY);
    assertThat(records.get(0).xirr().value()).isNotNull();
    assertThat(records.get(1).xirr().reason()).isNull();
    YieldCounts counts = ContainedCalculation.countsOf(records);
    assertThat(counts.byOutcome())
        .containsOnly(Map.entry("TOO_CLOSE_TO_MATURITY", 1), Map.entry(YieldCounts.AVAILABLE, 1));
    assertThat(counts.logFields()).contains("tooCloseToMaturity=1");
  }

  // U-YLD-37: a partial-only bond is measured to its confirmed partial final redemption
  @Test
  void partialOnlyBondIsMeasuredToItsConfirmedFinalRedemption() {
    ContainedCalculation real =
        new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));
    Instant recorded = Instant.parse("2026-01-01T00:00:00Z");
    YieldInputs partialOnly =
        new YieldInputs(
            List.of(
                flow("Interest", "2027-11-18", "5.00", recorded),
                flow("Partial Redemption", "2027-11-18", "50.00", recorded),
                flow("Interest", "2028-01-18", "2.50", recorded),
                flow("Partial Redemption", "2028-01-18", "50.00", recorded)),
            LocalDate.parse("2026-07-18"),
            LocalDate.parse("2028-01-18"));
    // settlement is the next weekday: 90 and 91 days before 2028-01-18
    List<BondYieldRecord> records =
        real.calculate(
            List.of(prices(GOOD, "2027-10-19", "100.00"), prices(GOOD, "2027-10-18", "100.00")),
            Map.of(Isin.of(GOOD), partialOnly),
            Map.of());

    assertThat(records).allSatisfy(r -> assertThat(r.partialAsFinal()).isTrue());
    assertThat(records.get(0).xirr().reason()).isEqualTo(YieldReason.TOO_CLOSE_TO_MATURITY);
    assertThat(records.get(1).xirr().reason()).isNotEqualTo(YieldReason.TOO_CLOSE_TO_MATURITY);
    assertThat(records.get(1).xirr().reason()).isNotEqualTo(YieldReason.CALCULATION_ERROR);
  }

  // U-YLD-38: a defect inside the rule is contained like a calculation defect
  @Test
  void throwInsideTheProximityRuleGivesThatSummaryCalculationError() {
    when(calculator.calculate(any(), any(), any()))
        .thenAnswer(
            call -> {
              YieldPrices p = call.getArgument(0);
              YieldFigure shown = YieldFigure.shown(new BigDecimal("0.1"));
              // a shown figure without a final redemption date
              return new BondYieldRecord(
                  p.isin(),
                  p.tradeDate(),
                  p.exchangeName(),
                  BondYieldCalculator.VERSION,
                  p.tradeDate(),
                  null,
                  null,
                  null,
                  null,
                  null,
                  shown,
                  shown,
                  shown,
                  PriceBasisDecision.cleanDefault().basis(),
                  PriceBasisDecision.cleanDefault().source());
            });

    List<BondYieldRecord> records =
        contained.calculate(List.of(prices(BAD, "2026-10-01", "100.00")), Map.of(), Map.of());

    assertThat(records.get(0).xirr().reason()).isEqualTo(YieldReason.CALCULATION_ERROR);
    assertThat(log.list.get(0).getFormattedMessage())
        .contains("exceptionClass=java.lang.IllegalStateException")
        .contains("topFrame=" + MaturityProximityRule.class.getName() + ".applyTo");
  }

  // U-YLD-69: the record carries the repair, the counts and the check per bond
  @Test
  void countsRepairsAndMismatchesAndNamesEachBondsLatest() {
    ContainedCalculation real =
        new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));
    YieldCounts counts =
        ContainedCalculation.countsOf(
            real.calculate(
                List.of(
                    repairPrices(GOOD, "2026-12-16"),
                    repairPrices(GOOD, "2026-12-17"),
                    repairPrices(BAD, "2026-12-17")),
                Map.of(
                    Isin.of(GOOD), repairable(1, "87.5"),
                    Isin.of(BAD), repairable(1, "50")),
                Map.of()));

    assertThat(counts.scheduleRepaired()).isEqualTo(2);
    assertThat(counts.scheduleMismatch()).isEqualTo(1);
    assertThat(counts.count("SCHEDULE_DIFFERS_FROM_TERMS")).isEqualTo(1);
    assertThat(counts.logFields()).contains("scheduleRepaired=2, scheduleMismatch=1");
    assertThat(counts.scheduleChecks().values())
        .extracting(check -> check.isin() + " " + check.status() + " " + check.code())
        .containsExactly(GOOD + " REPAIRED FINAL_COUPON_ADDED", BAD + " MISMATCH COUPON_AMOUNT");
    assertThat(counts.scheduleChecks().get(GOOD))
        .extracting(check -> check.tradeDate())
        .isEqualTo(LocalDate.parse("2026-12-17"));
  }

  @Test
  void checkDefectIsContainedWithNoRepair() {
    ContainedCalculation real =
        new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));

    List<BondYieldRecord> records =
        real.calculate(
            List.of(repairPrices(BAD, "2026-12-17")),
            Map.of(Isin.of(BAD), repairable(0, "87.5")),
            Map.of());

    assertThat(records.getFirst().xirr().reason()).isEqualTo(YieldReason.CALCULATION_ERROR);
    assertThat(records.getFirst().scheduleRepair()).isNull();
  }

  private static YieldPrices repairPrices(String isin, String tradeDate) {
    return new YieldPrices(
        Isin.of(isin),
        LocalDate.parse(tradeDate),
        "BSE",
        new BigDecimal("1100"),
        new BigDecimal("1000"),
        null,
        null);
  }

  /** One year's gap to the redemption with no final coupon; {@code last} is the coupon before. */
  private static YieldInputs repairable(int frequency, String last) {
    Instant recorded = Instant.parse("2026-01-01T00:00:00Z");
    BigDecimal face = new BigDecimal("1000");
    return new YieldInputs(
        List.of(
            new StoredCashFlow(
                "Interest",
                LocalDate.parse("2027-03-15"),
                LocalDate.parse("2027-02-28"),
                new BigDecimal("87.5"),
                null,
                recorded),
            new StoredCashFlow(
                "Interest",
                LocalDate.parse("2028-03-15"),
                LocalDate.parse("2028-02-28"),
                new BigDecimal(last),
                null,
                recorded),
            flow("Full Redemption", "2029-02-05", "1000", recorded)),
        LocalDate.parse("2026-03-15"),
        null,
        null,
        new CouponTerms(
            frequency, List.of(new BigDecimal("8.75")), true, true, false, false, true, face));
  }
}
