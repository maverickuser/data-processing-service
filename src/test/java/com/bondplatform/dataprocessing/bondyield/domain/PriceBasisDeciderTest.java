package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.full;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.inputs;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.interest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider.Point;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test cases U-YLD-20 (reported-price votes and the window), U-YLD-21 (price-path inference) and
 * U-YLD-22 (decision order) of LLD section 26.4, on fixed and generated inputs. The real histories
 * are in {@link DeciderHistoriesTest}.
 */
class PriceBasisDeciderTest {

  private static final MathContext CONTEXT = new MathContext(20, RoundingMode.HALF_EVEN);

  /** 10% half-yearly on 1,000: coupons of 50 on 1 March and 1 September, redeemed 2029-09-01. */
  private static final YieldInputs HALF_YEARLY =
      inputs(
          "2024-09-01",
          "2029-09-01",
          interest("2025-03-01", "50.00"),
          interest("2025-09-01", "50.00"),
          interest("2026-03-01", "50.00"),
          interest("2026-09-01", "50.00"),
          interest("2027-03-01", "50.00"),
          interest("2027-09-01", "50.00"),
          interest("2028-03-01", "50.00"),
          interest("2028-09-01", "50.00"),
          interest("2029-03-01", "50.00"),
          interest("2029-09-01", "50.00"),
          full("2029-09-01", "1000.00"));

  private final PriceBasisDecider decider =
      new PriceBasisDecider(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));

  // ---- U-YLD-20: votes ----

  @ParameterizedTest
  @CsvSource({
    "-0.35, CLEAN",
    "-0.3500001, ",
    "0.35, CLEAN",
    "0.3500001, ",
    "0.65, DIRTY",
    "0.6499999, ",
    "1.35, DIRTY",
    "1.3500001, "
  })
  void ratioOnEachBandEdgeVotesAndJustOutsideDoesNot(String ratio, @Nullable PriceBasis vote) {
    assertThat(PriceBasisDecider.voteOf(new BigDecimal(ratio)))
        .isEqualTo(Optional.ofNullable(vote));
  }

  @ParameterizedTest
  @CsvSource({
    "0, 0, ",
    "1, 0, ",
    "0, 1, ",
    "1, 1, ",
    "3, 2, ",
    "2, 3, ",
    "2, 0, CLEAN",
    "0, 2, DIRTY",
    "2, 1, CLEAN",
    "1, 2, DIRTY",
    "4, 2, CLEAN"
  })
  void votesDecideWithTwoOrMoreAndTwoToOneMajority(
      int clean, int dirty, @Nullable PriceBasis decided) {
    assertThat(PriceBasisDecider.majority(clean, dirty)).isEqualTo(Optional.ofNullable(decided));
  }

  @Test
  void accruedJustBelowOnePerHundredCastsNoVoteAndAtOneItDoes() {
    // 2026-03-01 + 36 days: A = 50 * 36 / 184 = 9.78 per 1,000, a = 0.978; + 37 days a = 1.005.
    LocalDate below = tradeDayBefore(date("2026-04-06"));
    LocalDate above = tradeDayBefore(date("2026-04-09"));
    PriceBasisDecision decision =
        decider.decide(
            HALF_YEARLY,
            List.of(
                reportedDirty(below),
                reportedDirty(tradeDayBefore(date("2026-04-10"))),
                reportedDirty(above)));

    assertThat(decision.sourceDirtyDays()).isEqualTo(2);
    assertThat(decision.basis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.SOURCE);
  }

  @Test
  void exactAccrualOfOneCastsVote() {
    // A face value of 5,000 with the 1,000-bond's coupons: a = A ÷ 50; settle so that A = 50.00.
    LocalDate trade = date("2026-03-01").plusDays(184).minusDays(1);
    Point point = point(trade, "5000", "50", "100.00");
    assertThat(point.accrued()).isEqualByComparingTo("1");
    assertThat(point.vote()).contains(PriceBasis.DIRTY);
  }

  @Test
  void negativeAccrualCastsNoVote() {
    YieldInputs exInterest =
        inputs(
            "2025-09-01",
            "2027-09-01",
            new com.bondplatform.dataprocessing.screener.domain.StoredCashFlow(
                "Interest",
                date("2026-09-01"),
                date("2026-08-15"),
                new BigDecimal("50.00"),
                null,
                YieldFixtures.RECORDED),
            interest("2027-03-01", "50.00"),
            interest("2027-09-01", "50.00"),
            full("2027-09-01", "1000.00"));
    // Settling 2026-08-20 to 2026-08-28: after the record date, so the seller keeps the coupon.
    List<BasisEvidenceDay> days = new ArrayList<>();
    for (LocalDate day = date("2026-08-17"); day.isBefore(date("2026-08-28")); day = next(day)) {
      days.add(day(day, "990.00", "1000.00", 10, 3, "100.00"));
    }

    PriceBasisDecision decision = decider.decide(exInterest, days);

    assertThat(decision.sourceCleanDays() + decision.sourceDirtyDays()).isZero();
    assertThat(decision.source()).isEqualTo(PriceBasisSource.DEFAULT);
  }

  @Test
  void dayThatDoesNotBuildCastsNoVote() {
    PriceBasisDecision decision =
        decider.decide(
            HALF_YEARLY,
            List.of(
                reportedDirty(date("2029-06-01")),
                // after the redemption: MATURED, no vote however dirty it looks
                day(date("2029-09-03"), "1030.00", "1000.00", 10, 3, "100.00"),
                day(date("2029-09-04"), "1030.00", "1000.00", 10, 3, "100.00")));

    assertThat(decision.sourceDirtyDays()).isEqualTo(1);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.DEFAULT);
  }

  @Test
  void dayWithoutPositiveCloseOrReportedPriceCastsNoVote() {
    PriceBasisDecision decision =
        decider.decide(
            HALF_YEARLY,
            List.of(
                day(date("2026-06-01"), null, "1000.00", 10, 3, "100.00"),
                day(date("2026-06-02"), "0", "1000.00", 10, 3, "100.00"),
                day(date("2026-06-03"), "1030.00", "1000.00", 10, 3, "0"),
                day(date("2026-06-04"), "1030.00", "1000.00", 10, 3, null)));

    assertThat(decision.sourceCleanDays() + decision.sourceDirtyDays()).isZero();
  }

  @Test
  void singleTradeDaysVote() {
    PriceBasisDecision decision =
        decider.decide(
            HALF_YEARLY,
            List.of(
                day(date("2026-06-01"), "1000.00", "1000.00", 1, 1, "100.00"),
                day(date("2026-06-02"), "1000.00", "1000.00", 1, 1, "100.00")));

    assertThat(decision.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.SOURCE);
    assertThat(decision.sourceCleanDays()).isEqualTo(2);
    assertThat(decision.inferredPoints()).isZero();
    assertThat(decision.inferredSlope()).isNull();
    assertThat(decision.evidenceThrough()).isEqualTo(date("2026-06-02"));
  }

  @ParameterizedTest
  @CsvSource({"2028-02-29, 2027-02-28", "2027-03-31, 2026-03-31", "2026-12-31, 2025-12-31"})
  void windowIsTheBondsOwnTwelveMonthsAndAgreesWithTheVolumePeriod(
      String latest, String startExclusive) {
    assertThat(VolumePeriod.TWELVE_MONTHS.windowStartExclusive(date(latest)))
        .isEqualTo(date(startExclusive));
    YieldInputs longBond =
        inputs(
            "2024-01-15",
            "2031-01-15",
            interest("2025-01-15", "100.00"),
            interest("2026-01-15", "100.00"),
            interest("2027-01-15", "100.00"),
            interest("2028-01-15", "100.00"),
            interest("2029-01-15", "100.00"),
            interest("2030-01-15", "100.00"),
            interest("2031-01-15", "100.00"),
            full("2031-01-15", "1000.00"));
    LocalDate start = date(startExclusive);
    // Two dirty votes on the window's first excluded day and one before it; one clean inside.
    List<BasisEvidenceDay> days =
        List.of(
            dirtyVote(longBond, start.minusDays(1)),
            dirtyVote(longBond, start),
            day(start.plusDays(1), "1000.00", "1000.00", 5, 2, "100.00"),
            day(date(latest), "1000.00", "1000.00", 5, 2, "100.00"));

    PriceBasisDecision decision = decider.decide(longBond, days);

    assertThat(decision.sourceDirtyDays()).as("days at or before the start are outside").isZero();
    assertThat(decision.sourceCleanDays()).isEqualTo(2);
    assertThat(decision.evidenceThrough()).isEqualTo(date(latest));
  }

  // ---- U-YLD-21: price-path inference ----

  @Test
  void dirtyBondWithSteadyTrendAcrossTwoPeriodsIsInferredDirty() {
    for (String trend : List.of("2", "-2")) {
      PriceBasisDecision decision =
          decider.decide(HALF_YEARLY, path(true, new BigDecimal(trend), 40, day -> true));

      assertThat(decision.basis()).as("trend %s", trend).isEqualTo(PriceBasis.DIRTY);
      assertThat(decision.source()).isEqualTo(PriceBasisSource.INFERRED);
      assertThat(decision.inferredPoints()).isEqualTo(40);
      assertThat(decision.inferredSlope()).isEqualByComparingTo("1.0000");
      assertThat(java.util.Objects.requireNonNull(decision.inferredSlope()).scale()).isEqualTo(4);
      assertThat(java.util.Objects.requireNonNull(decision.inferredSlopeError()).scale())
          .isEqualTo(4);
    }
  }

  @Test
  void cleanBondWithTheSameTrendIsInferredClean() {
    PriceBasisDecision decision =
        decider.decide(HALF_YEARLY, path(false, new BigDecimal("2"), 40, day -> true));

    assertThat(decision.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.INFERRED);
    assertThat(decision.inferredSlope()).isEqualByComparingTo("0");
  }

  @Test
  void trendInsideOnePeriodDecidesNothing() {
    // 40 trading days from 2026-06-01 stay before the 2026-09-01 coupon: no boundary.
    PriceBasisDecision decision =
        decider.decide(
            HALF_YEARLY,
            path(new BigDecimal("2"), 40, date("2026-06-01"), day -> true, BigDecimal.ZERO));

    assertThat(decision.source()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(decision.inferredPoints()).isZero();
  }

  @Test
  void fewerThanEightPointsDecideNothing() {
    // 7 days across the boundary of 2026-09-01.
    List<BasisEvidenceDay> days = path(true, BigDecimal.ZERO, 7, date("2026-08-27"), d -> true);
    assertThat(decider.decide(HALF_YEARLY, days).source()).isEqualTo(PriceBasisSource.DEFAULT);

    List<BasisEvidenceDay> eight = path(true, BigDecimal.ZERO, 8, date("2026-08-26"), d -> true);
    assertThat(decider.decide(HALF_YEARLY, eight).source()).isEqualTo(PriceBasisSource.INFERRED);
  }

  @Test
  void periodNeedsTwoPointsToCountAsBoundary() {
    // 7 points before the coupon and 1 after: one period with two points or more.
    List<BasisEvidenceDay> days = path(true, BigDecimal.ZERO, 8, date("2026-08-20"), d -> true);
    assertThat(days.getLast().tradeDate()).isEqualTo(date("2026-08-31"));

    assertThat(decider.decide(HALF_YEARLY, days).source()).isEqualTo(PriceBasisSource.DEFAULT);
  }

  @Test
  void noisyDaysAndDaysThatDoNotBuildAreNotPoints() {
    List<BasisEvidenceDay> days = new ArrayList<>();
    int index = 0;
    for (BasisEvidenceDay day : path(true, BigDecimal.ZERO, 40, d -> true)) {
      days.add(
          switch (index++ % 4) {
            case 0 -> withTrades(day, BigInteger.ONE, BigInteger.ONE);
            case 1 -> withTrades(day, null, BigInteger.TEN);
            case 2 -> withTrades(day, BigInteger.TEN, null);
            default -> day;
          });
    }
    days.add(day(date("2026-10-06"), "1000.00", null, 10, 3, null)); // no face value

    PriceBasisDecision decision = decider.decide(HALF_YEARLY, days);

    assertThat(decision.inferredPoints()).isEqualTo(10);
  }

  @Test
  void oneTradeOfManyBondsIsNotNoisy() {
    List<BasisEvidenceDay> days = new ArrayList<>();
    for (BasisEvidenceDay day : path(true, BigDecimal.ZERO, 40, d -> true)) {
      days.add(withTrades(day, BigInteger.ONE, BigInteger.TWO));
    }
    assertThat(decider.decide(HALF_YEARLY, days).inferredPoints()).isEqualTo(40);
  }

  @ParameterizedTest
  @CsvSource({
    "1.0, 0.10, DIRTY",
    "1.0, 0.15, DIRTY",
    "1.0, 0.16, ",
    "0.7, 0, DIRTY",
    "0.6999, 0, ",
    "1.3, 0, DIRTY",
    "1.3001, 0, ",
    "0, 0.10, CLEAN",
    "0, 0.15, CLEAN",
    "0, 0.16, ",
    "-0.3, 0, CLEAN",
    "-0.3001, 0, ",
    "0.3, 0, CLEAN",
    "0.3001, 0, ",
    "0.5, 0, "
  })
  void theWholeTwoStandardErrorIntervalMustLieInsideOneBand(
      String slope, String error, @Nullable PriceBasis basis) {
    assertThat(PriceBasisDecider.basisOf(new BigDecimal(slope), new BigDecimal(error)))
        .isEqualTo(Optional.ofNullable(basis));
  }

  @Test
  void fitRecoversSlopeAndStandardErrorOfNoisySeries() {
    // c = 98 + 1.5 t + 0.8 a + e, with e a fixed pseudo-random noise of up to ±0.2.
    Random noise = new Random(7);
    List<Point> points = new ArrayList<>();
    LocalDate day = date("2026-05-04");
    for (int i = 0; i < 120; i++, day = next(day)) {
      BigDecimal t = BigDecimal.valueOf(i).divide(BigDecimal.valueOf(365), CONTEXT);
      BigDecimal a = BigDecimal.valueOf((i * 7) % 50).divide(BigDecimal.TEN, CONTEXT);
      BigDecimal e = BigDecimal.valueOf(noise.nextInt(401) - 200, 3);
      BigDecimal c =
          new BigDecimal("98")
              .add(new BigDecimal("1.5").multiply(t))
              .add(new BigDecimal("0.8").multiply(a))
              .add(e);
      points.add(new Point(day(day, null, null, 5, 2, null), day, null, c, a));
    }

    PriceBasisDecider.Fit fit = java.util.Objects.requireNonNull(PriceBasisDecider.fitted(points));

    assertThat(fit.points()).isEqualTo(120);
    assertThat(fit.slope()).isBetween(new BigDecimal("0.78"), new BigDecimal("0.82"));
    assertThat(fit.slopeError()).isBetween(new BigDecimal("0.005"), new BigDecimal("0.02"));
  }

  @Test
  void singularFitOrArithmeticFailureMeansNoInference() {
    List<Point> constantAccrual = new ArrayList<>();
    List<Point> threePoints = new ArrayList<>();
    LocalDate day = date("2026-05-04");
    for (int i = 0; i < 10; i++, day = next(day)) {
      constantAccrual.add(
          new Point(
              day(day, null, null, 5, 2, null),
              day,
              null,
              BigDecimal.valueOf(100 + i),
              BigDecimal.ONE));
      if (i < 3) {
        threePoints.add(
            new Point(
                day(day, null, null, 5, 2, null),
                day,
                null,
                BigDecimal.valueOf(100 + i * i),
                BigDecimal.valueOf((long) i * i * i)));
      }
    }

    assertThat(PriceBasisDecider.fitted(constantAccrual)).as("singular").isNull();
    assertThat(PriceBasisDecider.fitted(threePoints)).as("no degree of freedom").isNull();
  }

  @Test
  void fitThatDecidesNothingKeepsItsEvidenceOnTheDefault() {
    // Half of a coupon per ₹100 of accrual: β 0.5, between the bands.
    List<BasisEvidenceDay> days =
        path(BigDecimal.ZERO, 40, date("2026-08-06"), d -> true, new BigDecimal("0.5"));

    PriceBasisDecision decision = decider.decide(HALF_YEARLY, days);

    assertThat(decision.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(decision.inferredPoints()).isEqualTo(40);
    assertThat(decision.inferredSlope()).isEqualByComparingTo("0.5");
  }

  @Test
  void inferenceNeverOverridesAnOpposingVote() {
    List<BasisEvidenceDay> days = new ArrayList<>(path(true, new BigDecimal("2"), 40, day -> true));
    // one clean reported price on a day of the dirty series
    days.add(day(date("2026-10-15"), "1000.00", "1000.00", 10, 3, "100.00"));

    PriceBasisDecision decision = decider.decide(HALF_YEARLY, days);

    assertThat(decision.sourceCleanDays()).isEqualTo(1);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(decision.inferredPoints()).isEqualTo(41);

    List<BasisEvidenceDay> agreeing =
        new ArrayList<>(path(true, new BigDecimal("2"), 40, d -> true));
    agreeing.add(dirtyVote(HALF_YEARLY, date("2026-10-15")));
    PriceBasisDecision agreed = decider.decide(HALF_YEARLY, agreeing);
    assertThat(agreed.basis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(agreed.source()).isEqualTo(PriceBasisSource.INFERRED);
    assertThat(agreed.sourceDirtyDays()).isEqualTo(1);
  }

  // ---- U-YLD-22: decision order ----

  @Test
  void zeroCouponBondIsCleanByDefault() {
    YieldInputs zero = inputs("2025-01-01", "2028-01-01", full("2028-01-01", "1000.00"));

    PriceBasisDecision decision =
        decider.decide(zero, path(true, BigDecimal.ZERO, 40, day -> true));

    assertThat(decision)
        .isEqualTo(
            new PriceBasisDecision(
                PriceBasis.CLEAN,
                PriceBasisSource.DEFAULT,
                date("2026-09-30"),
                0,
                0,
                0,
                null,
                null));
  }

  @Test
  void noSummaryIsRefusedBecauseNoDecisionExistsWithoutEvidence() {
    assertThatThrownBy(() -> decider.decide(HALF_YEARLY, List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    BasisEvidenceDay one = day(date("2026-06-01"), "1000.00", "1000.00", 5, 2, null);
    assertThatThrownBy(() -> decider.decide(HALF_YEARLY, List.of(one, one)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void noBuildingDayInTheWindowIsCleanByDefault() {
    PriceBasisDecision decision =
        decider.decide(
            HALF_YEARLY,
            List.of(
                day(date("2029-09-03"), "1000.00", "1000.00", 10, 3, "100.00"),
                day(date("2029-09-04"), "1000.00", "1000.00", 10, 3, "100.00")));

    assertThat(decision.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(decision.evidenceThrough()).isEqualTo(date("2029-09-04"));
  }

  @Test
  void dirtyBondWhoseLatestDaysAreMaturedKeepsTheDecisionOfItsBuildingDays() {
    YieldInputs ending =
        inputs(
            "2025-09-01",
            "2026-12-01",
            new com.bondplatform.dataprocessing.screener.domain.StoredCashFlow(
                "Interest",
                date("2026-06-01"),
                null,
                new BigDecimal("50.00"),
                null,
                YieldFixtures.RECORDED),
            new com.bondplatform.dataprocessing.screener.domain.StoredCashFlow(
                "Interest",
                date("2026-12-01"),
                date("2026-11-16"),
                new BigDecimal("50.00"),
                null,
                YieldFixtures.RECORDED),
            new com.bondplatform.dataprocessing.screener.domain.StoredCashFlow(
                "Full Redemption",
                date("2026-12-01"),
                date("2026-11-16"),
                new BigDecimal("1000.00"),
                null,
                YieldFixtures.RECORDED));
    List<BasisEvidenceDay> days =
        new ArrayList<>(
            List.of(dirtyVote(ending, date("2026-10-05")), dirtyVote(ending, date("2026-10-06"))));
    final PriceBasisDecision before = decider.decide(ending, days);
    days.add(day(date("2026-11-17"), "1040.00", "1000.00", 10, 3, "100.00"));
    days.add(day(date("2026-11-18"), "1040.00", "1000.00", 10, 3, "100.00"));
    AccrualTimeline timeline = AccrualTimeline.of(ending);
    assertThat(timeline.buildsAt(SettlementDate.of(date("2026-11-18")), BigDecimal.valueOf(1000)))
        .as("after the final record date: MATURED")
        .isFalse();

    PriceBasisDecision after = decider.decide(ending, days);

    assertThat(before.basis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(after.basis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(after.source()).isEqualTo(PriceBasisSource.SOURCE);
    assertThat(after.sourceDirtyDays()).isEqualTo(2);
    assertThat(after.evidenceThrough()).isEqualTo(date("2026-11-18"));
  }

  @Test
  void cumulativeAtTheLatestBuildingDayIsAccretedBeforeAnyVote() {
    YieldInputs cumulative =
        inputs(
            "2024-01-01",
            "2028-01-01",
            interest("2028-01-01", "400.00"),
            full("2028-01-01", "1000.00"));
    PriceBasisDecision decision =
        decider.decide(
            cumulative,
            List.of(
                day(date("2026-06-01"), "1250.00", "1000.00", 10, 3, "125.00"),
                day(date("2026-06-02"), "1250.00", "1000.00", 10, 3, "125.00")));

    assertThat(decision)
        .isEqualTo(
            new PriceBasisDecision(
                PriceBasis.ACCRETED,
                PriceBasisSource.INFERRED,
                date("2026-06-02"),
                0,
                0,
                0,
                null,
                null));
  }

  @Test
  void votesComeBeforeInference() {
    // A dirty price path with two clean reported prices: the votes decide.
    List<BasisEvidenceDay> days = new ArrayList<>(path(true, BigDecimal.ZERO, 40, d -> true));
    days.add(day(date("2026-10-15"), "1000.00", "1000.00", 10, 3, "100.00"));
    days.add(day(date("2026-10-16"), "1000.00", "1000.00", 10, 3, "100.00"));

    PriceBasisDecision decision = decider.decide(HALF_YEARLY, days);

    assertThat(decision.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.SOURCE);
    assertThat(decision.inferredPoints()).as("no fit after a vote decides").isZero();
  }

  @Test
  void noEvidenceIsCleanByDefaultAndDirtyNeverComesWithDefault() {
    PriceBasisDecision decision =
        decider.decide(
            HALF_YEARLY, List.of(day(date("2026-06-01"), "1030.00", "1000.00", 10, 3, null)));

    assertThat(decision.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThatThrownBy(
            () ->
                new PriceBasisDecision(
                    PriceBasis.DIRTY,
                    PriceBasisSource.DEFAULT,
                    date("2026-06-01"),
                    0,
                    0,
                    0,
                    null,
                    null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theSameInputsGiveTheSameDecisionAndEvidenceInAnyOrder() {
    List<BasisEvidenceDay> days = new ArrayList<>(path(true, new BigDecimal("2"), 60, d -> true));
    days.add(dirtyVote(HALF_YEARLY, next(days.getLast().tradeDate())));
    PriceBasisDecision first = decider.decide(HALF_YEARLY, days);
    Random order = new Random(42);
    for (int i = 0; i < 100; i++) {
      Collections.shuffle(days, order);
      PriceBasisDecision again = decider.decide(HALF_YEARLY, days);
      assertThat(again).isEqualTo(first);
      assertThat(again.evidenceEquals(first)).isTrue();
    }
  }

  // ---- U-YLD-20 (extended, D-2a4): the range step ----

  /** 10% half-yearly on 1,000, one coupon left: 1,050 due 2026-09-01. */
  private static final YieldInputs LAST_COUPON =
      withCoupon(
          inputs(
              "2025-09-01",
              "2026-09-01",
              interest("2026-03-01", "50.00"),
              interest("2026-09-01", "50.00"),
              full("2026-09-01", "1000.00")),
          new BigDecimal("0.10"));

  /** Settles 2026-08-04: A = 50 × 156 ÷ 184 = 42.39, a = 4.24 per ₹100. */
  private static final LocalDate RANGE_DAY = tradeDayBefore(date("2026-08-04"));

  @Test
  void rangeStepDecidesDirtyWhenOnlyTheDirtyXirrIsInRangeAndNoVoteOpposes() {
    // On CLEAN the dirty price 1,084.39 is above the 1,050 due in 28 days: about −33%.
    PriceBasisDecision decision =
        decider.decide(LAST_COUPON, List.of(day(RANGE_DAY, "1042.00", "1000.00", 1, 1, null)));

    assertThat(decision.basis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.INFERRED);
    assertThat(decision.evidenceThrough()).isEqualTo(RANGE_DAY);
    assertThat(decision.inferredPoints()).isZero();
  }

  @Test
  void rangeStepDecidesNothingWhenTheCleanXirrIsInRange() {
    PriceBasisDecision decision =
        decider.decide(LAST_COUPON, List.of(day(RANGE_DAY, "990.00", "1000.00", 1, 1, null)));

    assertThat(decision).isEqualTo(cleanDefault(RANGE_DAY));
  }

  @Test
  void rangeStepDecidesNothingWhenTheDirtyXirrIsOutOfRangeToo() {
    PriceBasisDecision decision =
        decider.decide(LAST_COUPON, List.of(day(RANGE_DAY, "1100.00", "1000.00", 1, 1, null)));

    assertThat(decision).isEqualTo(cleanDefault(RANGE_DAY));
  }

  @Test
  void rangeStepReadsOnlyTheLatestBuildingDay() {
    LocalDate later = next(RANGE_DAY);
    PriceBasisDecision decision =
        decider.decide(
            LAST_COUPON,
            List.of(
                day(RANGE_DAY, "1042.00", "1000.00", 1, 1, null),
                day(later, "990.00", "1000.00", 1, 1, null)));

    assertThat(decision).isEqualTo(cleanDefault(later));
  }

  @Test
  void rangeStepIsBlockedByOneOpposingCleanVoteButNotByOneDirtyVote() {
    LocalDate earlier = tradeDayBefore(date("2026-07-01"));
    BasisEvidenceDay cleanVote = day(earlier, "1000.00", "1000.00", 10, 3, "100.00");
    BasisEvidenceDay dirtyVote = dirtyVote(LAST_COUPON, earlier);
    BasisEvidenceDay latest = day(RANGE_DAY, "1042.00", "1000.00", 1, 1, null);

    PriceBasisDecision opposed = decider.decide(LAST_COUPON, List.of(cleanVote, latest));
    PriceBasisDecision agreed = decider.decide(LAST_COUPON, List.of(dirtyVote, latest));

    assertThat(opposed.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(opposed.source()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(opposed.sourceCleanDays()).isEqualTo(1);
    assertThat(agreed.basis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(agreed.source()).isEqualTo(PriceBasisSource.INFERRED);
    assertThat(agreed.sourceDirtyDays()).isEqualTo(1);
  }

  @Test
  void rangeStepNeverOverridesSourceDecision() {
    BasisEvidenceDay first =
        day(tradeDayBefore(date("2026-07-01")), "1000.00", "1000.00", 10, 3, "100.00");
    BasisEvidenceDay second =
        day(tradeDayBefore(date("2026-07-02")), "1000.00", "1000.00", 10, 3, "100.00");
    BasisEvidenceDay latest = day(RANGE_DAY, "1042.00", "1000.00", 1, 1, null);

    PriceBasisDecision decision = decider.decide(LAST_COUPON, List.of(first, second, latest));

    assertThat(decision.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.SOURCE);
  }

  @Test
  void rangeStepNeedsAccruedOfAtLeastOnePerHundredOnTheLatestDay() {
    BasisEvidenceDay latest = day(RANGE_DAY, "1042.00", "1000.00", 1, 1, null);
    LocalDate settlement = SettlementDate.of(RANGE_DAY);

    assertThat(
            decider.outOfRangeOnlyClean(
                LAST_COUPON, Point.of(latest, settlement, null, new BigDecimal("10.00"))))
        .isTrue();
    assertThat(
            decider.outOfRangeOnlyClean(
                LAST_COUPON, Point.of(latest, settlement, null, new BigDecimal("9.9999"))))
        .isFalse();
  }

  @Test
  void rangeStepNeverDecidesCumulativeBond() {
    YieldInputs cumulative =
        inputs(
            "2023-09-01",
            "2026-09-01",
            interest("2026-09-01", "331.00"),
            full("2026-09-01", "1000.00"));

    PriceBasisDecision decision =
        decider.decide(cumulative, List.of(day(RANGE_DAY, "1300.00", "1000.00", 1, 1, null)));

    assertThat(decision.basis()).isEqualTo(PriceBasis.ACCRETED);
  }

  // ---- U-YLD-20 (extended, D-2a5): the range step's coupon plausibility ----

  /** The XIRR on {@code DIRTY} of a close of 1,042 on {@link #RANGE_DAY}, as step 5 computes it. */
  private BigDecimal dirtyXirrAtRangeDay() {
    BasisEvidenceDay latest = day(RANGE_DAY, "1042.00", "1000.00", 1, 1, null);
    YieldPrices prices =
        new YieldPrices(
            com.bondplatform.dataprocessing.shared.domain.Isin.of("INE000000001"),
            RANGE_DAY,
            "BSE",
            latest.closePrice(),
            latest.faceValue(),
            latest.tradedVolume(),
            null);
    PriceBasisDecision dirty =
        new PriceBasisDecision(
            PriceBasis.DIRTY, PriceBasisSource.INFERRED, null, 0, 0, 0, null, null);
    return java.util.Objects.requireNonNull(
        new BondYieldCalculator(new DecimalMath(), new YieldSolver())
            .calculate(prices, LAST_COUPON, dirty)
            .xirr()
            .value());
  }

  private PriceBasisDecision decideRangeDayWithCoupon(@Nullable BigDecimal coupon) {
    return decider.decide(
        withCoupon(LAST_COUPON, coupon), List.of(day(RANGE_DAY, "1042.00", "1000.00", 1, 1, null)));
  }

  @Test
  void rangeStepDecidesWhenTheDirtyXirrIsExactlyThreePointsAboveOrBelowTheCoupon() {
    BigDecimal xirr = dirtyXirrAtRangeDay();

    // coupon = xirr − 0.03: the XIRR is exactly 0.03 above it; coupon = xirr + 0.03: below it.
    assertThat(decideRangeDayWithCoupon(xirr.subtract(new BigDecimal("0.03"))).basis())
        .isEqualTo(PriceBasis.DIRTY);
    assertThat(decideRangeDayWithCoupon(xirr.add(new BigDecimal("0.03"))).basis())
        .isEqualTo(PriceBasis.DIRTY);
  }

  @Test
  void rangeStepDecidesNothingJustBeyondThreePointsFromTheCoupon() {
    BigDecimal xirr = dirtyXirrAtRangeDay();

    assertThat(decideRangeDayWithCoupon(xirr.subtract(new BigDecimal("0.0300001"))))
        .isEqualTo(cleanDefault(RANGE_DAY));
    assertThat(decideRangeDayWithCoupon(xirr.add(new BigDecimal("0.0300001"))))
        .isEqualTo(cleanDefault(RANGE_DAY));
  }

  @Test
  void rangeStepDecidesNothingWithoutCouponRate() {
    assertThat(decideRangeDayWithCoupon(null)).isEqualTo(cleanDefault(RANGE_DAY));
  }

  @Test
  void rangeStepDecidesNothingForNegativeDirtyXirrFarFromTheCoupon() {
    // 1,051 on DIRTY for the 1,050 due in 28 days: about −1.2%, shown, far from the 10% coupon.
    BasisEvidenceDay latest = day(RANGE_DAY, "1051.00", "1000.00", 1, 1, null);
    Point point = Point.of(latest, SettlementDate.of(RANGE_DAY), null, new BigDecimal("42.39"));

    assertThat(decider.outOfRangeOnlyClean(LAST_COUPON, point)).isFalse();
    // The −1.2% is within 0.03 of 0, but a 0% coupon says nothing about a plausible yield.
    assertThat(decider.outOfRangeOnlyClean(withCoupon(LAST_COUPON, BigDecimal.ZERO), point))
        .isFalse();
    assertThat(decider.outOfRangeOnlyClean(withCoupon(LAST_COUPON, new BigDecimal("0.00")), point))
        .isFalse();
    assertThat(decider.outOfRangeOnlyClean(withCoupon(LAST_COUPON, new BigDecimal("0.01")), point))
        .isTrue();
  }

  @Test
  void rangeStepTreatsZeroCouponRateAsNoCouponRate() {
    // 1,049 on DIRTY for the 1,050 due in 28 days: about +1.2%, within [0, 0.03] of a 0 coupon.
    List<BasisEvidenceDay> days = List.of(day(RANGE_DAY, "1049.00", "1000.00", 1, 1, null));

    assertThat(decider.decide(withCoupon(LAST_COUPON, BigDecimal.ZERO), days))
        .isEqualTo(cleanDefault(RANGE_DAY));
    assertThat(decider.decide(withCoupon(LAST_COUPON, new BigDecimal("0.0000")), days))
        .isEqualTo(cleanDefault(RANGE_DAY));
    assertThat(decider.decide(withCoupon(LAST_COUPON, new BigDecimal("0.01")), days).basis())
        .isEqualTo(PriceBasis.DIRTY);
  }

  @Test
  void couponRateIsNotAnInputOfTheCalculator() {
    BondYieldCalculator calculator = new BondYieldCalculator(new DecimalMath(), new YieldSolver());
    YieldPrices prices =
        new YieldPrices(
            com.bondplatform.dataprocessing.shared.domain.Isin.of("INE000000001"),
            RANGE_DAY,
            "BSE",
            new BigDecimal("1042.00"),
            new BigDecimal("1000.00"),
            BigInteger.ONE,
            null);

    assertThat(
            calculator.calculate(
                prices, withCoupon(LAST_COUPON, null), PriceBasisDecision.cleanDefault()))
        .isEqualTo(
            calculator.calculate(
                prices,
                withCoupon(LAST_COUPON, new BigDecimal("0.99")),
                PriceBasisDecision.cleanDefault()));
  }

  private static YieldInputs withCoupon(YieldInputs inputs, @Nullable BigDecimal coupon) {
    return new YieldInputs(
        inputs.cashFlows(), inputs.allotmentDate(), inputs.redemptionDate(), coupon);
  }

  private static PriceBasisDecision cleanDefault(LocalDate through) {
    return new PriceBasisDecision(
        PriceBasis.CLEAN, PriceBasisSource.DEFAULT, through, 0, 0, 0, null, null);
  }

  // ---- fixtures ----

  /** Trading days from 2026-08-06 across the 2026-09-01 coupon, as {@link #path} below. */
  private static List<BasisEvidenceDay> path(
      boolean dirty, BigDecimal trendPerYear, int count, Function<LocalDate, Boolean> keep) {
    return path(dirty, trendPerYear, count, date("2026-08-06"), keep);
  }

  private static List<BasisEvidenceDay> path(
      boolean dirty,
      BigDecimal trendPerYear,
      int count,
      LocalDate from,
      Function<LocalDate, Boolean> keep) {
    return path(trendPerYear, count, from, keep, dirty ? BigDecimal.ONE : BigDecimal.ZERO);
  }

  /**
   * {@code count} weekdays from {@code from}, each with 3 trades of 10 bonds and no reported price,
   * closing at {@code 1000 + 10·trend·t + share·A} for {@link #HALF_YEARLY} at its settlement.
   */
  private static List<BasisEvidenceDay> path(
      BigDecimal trendPerYear,
      int count,
      LocalDate from,
      Function<LocalDate, Boolean> keep,
      BigDecimal accruedShare) {
    AccrualTimeline timeline = AccrualTimeline.of(HALF_YEARLY);
    List<BasisEvidenceDay> days = new ArrayList<>();
    LocalDate day = from;
    while (days.size() < count) {
      if (keep.apply(day)) {
        BigDecimal accrued =
            timeline.accruedAt(SettlementDate.of(day), new BigDecimal("1000.00")).orElseThrow();
        BigDecimal years =
            BigDecimal.valueOf(java.time.temporal.ChronoUnit.DAYS.between(from, day))
                .divide(BigDecimal.valueOf(365), CONTEXT);
        BigDecimal close =
            new BigDecimal("1000")
                .add(BigDecimal.TEN.multiply(trendPerYear).multiply(years))
                .add(accruedShare.multiply(accrued))
                .setScale(4, RoundingMode.HALF_EVEN);
        days.add(day(day, close.toPlainString(), "1000.00", 10, 3, null));
      }
      day = next(day);
    }
    return days;
  }

  /** A day whose reported price is the clean price and whose close holds the accrued interest. */
  private static BasisEvidenceDay dirtyVote(YieldInputs bond, LocalDate trade) {
    BigDecimal accrued =
        AccrualTimeline.of(bond)
            .accruedAt(SettlementDate.of(trade), new BigDecimal("1000.00"))
            .orElseThrow();
    return day(
        trade, new BigDecimal("1000.00").add(accrued).toPlainString(), "1000.00", 10, 3, "100.00");
  }

  private static BasisEvidenceDay reportedDirty(LocalDate trade) {
    return dirtyVote(HALF_YEARLY, trade);
  }

  private static Point point(LocalDate trade, String face, String accrued, String reported) {
    BasisEvidenceDay day =
        day(
            trade,
            new BigDecimal(face).add(new BigDecimal(accrued)).toPlainString(),
            face,
            10,
            3,
            reported);
    return Point.of(day, SettlementDate.of(trade), null, new BigDecimal(accrued));
  }

  private static BasisEvidenceDay withTrades(
      BasisEvidenceDay day, @Nullable BigInteger trades, @Nullable BigInteger volume) {
    return new BasisEvidenceDay(
        day.tradeDate(),
        day.closePrice(),
        day.faceValue(),
        volume,
        trades,
        day.weightedAveragePrice());
  }

  static BasisEvidenceDay day(
      LocalDate trade,
      @Nullable String close,
      @Nullable String face,
      long volume,
      long trades,
      @Nullable String reported) {
    return new BasisEvidenceDay(
        trade,
        close == null ? null : new BigDecimal(close),
        face == null ? null : new BigDecimal(face),
        BigInteger.valueOf(volume),
        BigInteger.valueOf(trades),
        reported == null ? null : new BigDecimal(reported));
  }

  private static LocalDate next(LocalDate day) {
    LocalDate next = day.plusDays(1);
    while (next.getDayOfWeek() == DayOfWeek.SATURDAY || next.getDayOfWeek() == DayOfWeek.SUNDAY) {
      next = next.plusDays(1);
    }
    return next;
  }

  /** The trade day whose settlement is {@code settlement}, a weekday. */
  private static LocalDate tradeDayBefore(LocalDate settlement) {
    LocalDate trade = settlement.minusDays(1);
    while (!SettlementDate.of(trade).equals(settlement)) {
      trade = trade.minusDays(1);
    }
    return trade;
  }

  /**
   * U-YLD-32 (D-1b part): a non-whole factor ({@code INE526R07017}, R 19,047,620 on face 26,190.49)
   * and an issue-level bond with a past redemption not divisible by k go through {@code decide}
   * over a history without throwing: an exception here would roll back the bhavcopy publication.
   */
  @Test
  void issueLevelHistoriesAreDecidedWithoutThrowing() throws java.io.IOException {
    try (java.io.InputStream in =
        java.util.Objects.requireNonNull(
            PriceBasisDeciderTest.class.getResourceAsStream("/fixtures/yield/real-bonds.json"))) {
      for (tools.jackson.databind.JsonNode bond :
          tools.jackson.databind.json.JsonMapper.builder().build().readTree(in)) {
        String isin = bond.get("isin").asString();
        if (!List.of("INE526R07017", "INE540P07475", "INE658F08458").contains(isin)) {
          continue;
        }
        LocalDate last = LocalDate.parse(bond.get("tradeDate").asString());
        List<BasisEvidenceDay> days = new ArrayList<>();
        for (LocalDate trade = last.minusDays(60);
            !trade.isAfter(last);
            trade = trade.plusDays(1)) {
          if (trade.getDayOfWeek().getValue() <= 5) {
            days.add(
                day(
                    trade,
                    bond.get("closePrice").asString(),
                    bond.get("faceValue").asString(),
                    10,
                    3,
                    null));
          }
        }
        assertThat(decider.decide(RealBondsTest.inputsOf(bond), days)).as(isin).isNotNull();
      }
    }
    YieldInputs pastInexact =
        new YieldInputs(
            List.of(
                interest("2026-04-15", "2500"),
                new com.bondplatform.dataprocessing.screener.domain.StoredCashFlow(
                    "Partial Redemption",
                    date("2026-05-15"),
                    null,
                    new BigDecimal("333.33"),
                    null,
                    YieldFixtures.RECORDED),
                interest("2026-07-15", "2500"),
                interest("2026-10-15", "2500"),
                interest("2027-01-15", "2500"),
                full("2027-01-15", "100000")),
            date("2026-01-15"),
            date("2027-01-15"),
            new BigDecimal("0.10"));
    List<BasisEvidenceDay> days = new ArrayList<>();
    for (LocalDate trade = date("2026-08-03");
        trade.isBefore(date("2026-12-01"));
        trade = trade.plusDays(7)) {
      days.add(day(trade, "1000.00", "1000.00", 10, 3, null));
    }
    assertThat(decider.decide(pastInexact, days).evidenceThrough()).isNotNull();
  }
}
