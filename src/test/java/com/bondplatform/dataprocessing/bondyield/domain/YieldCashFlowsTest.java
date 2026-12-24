package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.RECORDED;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.SETTLEMENT;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.full;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.inputs;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.partial;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.prices;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.YieldCashFlows.CashFlow;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test case U-YLD-02, the cash-flow part (LLD section 24.3): the reasons in order, one fixture per
 * rule, the face-value band, several full redemptions, and moved payments resolved over all
 * payments. Settlement is 2 October 2026 throughout. Also U-YLD-17, the cash-flow part (decision
 * 0029): the cumulative rule of calculation version 2 decides which bonds accrue.
 */
class YieldCashFlowsTest {

  private static final Instant LATER = Instant.parse("2026-02-01T00:00:00Z");

  /** A quarterly bond of face value 1,000: coupons of 25, redeemed at par on 15 Jan 2027. */
  private static StoredCashFlow[] quarterly() {
    return new StoredCashFlow[] {
      interest("2026-07-15", "25"),
      interest("2026-10-15", "25"),
      interest("2027-01-15", "25"),
      full("2027-01-15", "1000")
    };
  }

  private static YieldCashFlows build(YieldInputs inputs, @Nullable String face) {
    return YieldCashFlows.build(inputs, prices("100", face), SETTLEMENT);
  }

  private static YieldCashFlows build(@Nullable String redemption, StoredCashFlow... flows) {
    return build(inputs(null, redemption, flows), "1000");
  }

  private static CashFlow cash(String due, String amount) {
    return new CashFlow(date(due), new BigDecimal(amount));
  }

  @Test
  void cleanQuarterlyBondKeepsTheFutureAmountsAndAccruesFromTheLastCoupon() {
    YieldCashFlows result = build("2027-01-15", quarterly());

    assertThat(result.reason()).isNull();
    assertThat(result.cashFlows())
        .containsExactly(cash("2026-10-15", "25"), cash("2027-01-15", "1025"));
    assertThat(result.couponDates())
        .containsExactly(date("2026-07-15"), date("2026-10-15"), date("2027-01-15"));
    assertThat(result.cumulative()).isFalse();
    assertThat(result.accrued()).isEqualByComparingTo("21.47");
    assertThat(result.accrued().scale()).isEqualTo(2);
  }

  @Test
  void priceReasonComesFirstEvenWithoutCashFlows() {
    assertThat(YieldCashFlows.build(inputs(null, null), prices(null, "1000"), SETTLEMENT).reason())
        .isEqualTo(YieldReason.NO_PRICE);
    assertThat(YieldCashFlows.build(inputs(null, null), prices("0", "1000"), SETTLEMENT).reason())
        .isEqualTo(YieldReason.NO_PRICE);
    assertThat(
            YieldCashFlows.build(
                    inputs(null, "2020-01-01", quarterly()), prices(null, "1"), SETTLEMENT)
                .reason())
        .isEqualTo(YieldReason.NO_PRICE);
  }

  @Test
  void bondWithoutScheduleEntryWithDueDateHasNoCashFlows() {
    assertThat(build(null).reason()).isEqualTo(YieldReason.NO_CASH_FLOWS);
    StoredCashFlow undated =
        new StoredCashFlow("Interest", null, null, new BigDecimal("1"), null, RECORDED);
    assertThat(build(inputs(null, null, undated), "1000").reason())
        .isEqualTo(YieldReason.NO_CASH_FLOWS);
  }

  @Test
  void noReasonEverComesWithCashFlowsOrAccrual() {
    YieldCashFlows refused = build(null);

    assertThat(refused.cashFlows()).isEmpty();
    assertThat(refused.couponDates()).isEmpty();
    assertThat(refused.accrued()).isEqualByComparingTo("0");
  }

  @Test
  void redemptionDateOnOrBeforeSettlementIsMaturedStalePaymentsIncluded() {
    assertThat(build("2026-10-02", quarterly()).reason()).isEqualTo(YieldReason.MATURED);
    assertThat(build("2026-09-30", quarterly()).reason()).isEqualTo(YieldReason.MATURED);
  }

  @Test
  void paymentsAllExInterestAreMaturedBecauseTheSellerReceivesEverythingLeft() {
    YieldCashFlows result =
        build(
            "2026-10-15",
            interest("2026-07-15", "25"),
            flow("Interest", "2026-10-15", "2026-10-02", "25", RECORDED),
            flow("Full Redemption", "2026-10-15", "2026-10-01", "1000", RECORDED));

    assertThat(result.reason()).isEqualTo(YieldReason.MATURED);
  }

  @Test
  void scheduleEndingBeforeTheBondDoesIsInconsistentNeverMatured() {
    assertThat(
            build("2029-01-15", interest("2026-07-15", "25"), interest("2026-09-15", "25"))
                .reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(build(null, interest("2026-07-15", "25")).reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void scheduleWithoutFullRedemptionIsInconsistent() {
    assertThat(
            build(
                    "2027-01-15",
                    interest("2026-07-15", "25"),
                    interest("2026-10-15", "25"),
                    interest("2027-01-15", "25"))
                .reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void paymentAfterTheLastFullRedemptionIsInconsistent() {
    assertThat(
            build(
                    "2027-01-15",
                    interest("2026-07-15", "25"),
                    interest("2026-10-15", "25"),
                    full("2027-01-15", "1000"),
                    interest("2027-04-15", "25"))
                .reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @ParameterizedTest(name = "redemption date {0} is {1}")
  @CsvSource({
    "2027-01-15, COMPUTES",
    "2027-01-16, COMPUTES",
    "2027-01-14, COMPUTES",
    "2027-01-29, COMPUTES",
    "2027-01-01, COMPUTES",
    "2027-01-30, INCONSISTENT_SCHEDULE",
    "2026-12-31, INCONSISTENT_SCHEDULE",
    "9999-12-31, INCONSISTENT_SCHEDULE"
  })
  void theLastFullRedemptionMustBeWithinFourteenDaysOfTheRedemptionDate(
      String redemption, String expected) {
    YieldCashFlows result = build(redemption, quarterly());

    assertThat(result.reason())
        .isEqualTo(expected.equals("COMPUTES") ? null : YieldReason.valueOf(expected));
  }

  @Test
  void perpetualBondRedeemedAtCallDateIsInconsistent() {
    assertThat(
            build(
                    "9999-12-31",
                    interest("2026-07-15", "25"),
                    interest("2026-10-15", "25"),
                    full("2026-10-15", "1000"))
                .reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void interestBearingBondWithoutStartForTheFirstPeriodIsInconsistent() {
    StoredCashFlow[] firstPeriod = {interest("2026-10-15", "25"), full("2027-01-15", "1000")};

    assertThat(build(inputs(null, "2027-01-15", firstPeriod), "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    YieldCashFlows allotted = build(inputs("2026-07-15", "2027-01-15", firstPeriod), "1000");
    assertThat(allotted.reason()).isNull();
    assertThat(allotted.accrued()).isEqualByComparingTo("21.47");
    assertThat(build(inputs("2026-10-15", "2027-01-15", firstPeriod), "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void missingKeptAmountIsReportedBeforeAnyAmountCheck() {
    assertThat(
            build(
                    "2027-01-15",
                    interest("2026-07-15", "25"),
                    interest("2026-10-15", null),
                    full("2027-01-15", "1000"))
                .reason())
        .isEqualTo(YieldReason.MISSING_FUTURE_AMOUNTS);
    // the redemption total is outside the band and an amount is negative, yet the missing one wins
    assertThat(
            build(
                    inputs(
                        "2026-07-15",
                        "2027-01-15",
                        interest("2026-10-15", "-5"),
                        interest("2027-01-15", null),
                        full("2027-01-15", "90000")),
                    "1000")
                .reason())
        .isEqualTo(YieldReason.MISSING_FUTURE_AMOUNTS);
    assertThat(
            build(
                    "2027-01-15",
                    interest("2026-07-15", "25"),
                    interest("2026-10-15", "25"),
                    full("2027-01-15", null))
                .reason())
        .isEqualTo(YieldReason.MISSING_FUTURE_AMOUNTS);
  }

  @Test
  void missingAmountOnlyCountsWhenThePaymentIsKept() {
    YieldCashFlows result =
        build(
            "2027-01-15",
            interest("2026-07-15", null),
            interest("2026-10-15", "25"),
            full("2027-01-15", "1000"));

    assertThat(result.reason()).isNull();
  }

  @Test
  void negativeKeptAmountIsInconsistent() {
    assertThat(
            build(
                    "2027-01-15",
                    interest("2026-07-15", "25"),
                    interest("2026-10-15", "-1"),
                    full("2027-01-15", "1000"))
                .reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @ParameterizedTest(name = "redemption {0} on face value 1000 is {1}")
  @CsvSource({
    "499, MISSING_FUTURE_AMOUNTS",
    "500, COMPUTES",
    "1000, COMPUTES",
    "1600, COMPUTES",
    "5000, COMPUTES",
    "5001, INCONSISTENT_SCHEDULE",
    "10000, INCONSISTENT_SCHEDULE"
  })
  void theKeptRedemptionsMustBeFromHalfToFiveTimesTheFaceValue(String redemption, String expected) {
    YieldCashFlows result =
        build(
            inputs(
                "2026-07-15",
                "2027-01-15",
                interest("2026-10-15", "25"),
                full("2027-01-15", redemption)),
            "1000");

    assertThat(result.reason())
        .isEqualTo(expected.equals("COMPUTES") ? null : YieldReason.valueOf(expected));
    assertThat(result.lowRedemptionTotal()).isEqualTo(redemption.equals("499"));
  }

  @Test
  void theBandCountsPartialRedemptionsAndFollowsTheReducedFaceValue() {
    StoredCashFlow[] amortised = {
      interest("2026-10-15", "10"),
      partial("2026-10-15", "300"),
      interest("2027-01-15", "7"),
      full("2027-01-15", "400")
    };

    assertThat(build(inputs("2026-07-15", "2027-01-15", amortised), "700").reason()).isNull();
    // against the issue amount the remaining redemptions are a low total (version 3, step 5.5)
    assertThat(build(inputs("2026-07-15", "2027-01-15", amortised), "100000").reason())
        .isEqualTo(YieldReason.MISSING_FUTURE_AMOUNTS);
    assertThat(build(inputs("2026-07-15", "2027-01-15", amortised), "0").reason()).isNull();
    assertThat(
            YieldCashFlows.build(
                    inputs("2026-07-15", "2027-01-15", amortised), prices("100", null), SETTLEMENT)
                .reason())
        .isNull();
  }

  @Test
  void partialRedemptionOffTheCouponDatesIsPlainCashFlow() {
    YieldCashFlows result =
        build(
            inputs(
                "2026-07-15",
                "2027-01-15",
                interest("2026-10-15", "25"),
                partial("2026-12-01", "400"),
                interest("2027-01-15", "15"),
                full("2027-01-15", "600")),
            "1000");

    assertThat(result.reason()).isNull();
    assertThat(result.cashFlows())
        .containsExactly(
            cash("2026-10-15", "25"), cash("2026-12-01", "400"), cash("2027-01-15", "615"));
    assertThat(result.accrued()).isEqualByComparingTo("21.47");
  }

  @ParameterizedTest(name = "instalments {0} and {1} on face value {2} is {3}")
  @CsvSource({
    "500, 500, 1000, COMPUTES",
    "525.73, 508.63, 1000, COMPUTES",
    "1000, 1000, 1000, INCONSISTENT_SCHEDULE",
    "1000, 10, 1000, INCONSISTENT_SCHEDULE",
    "700, 560, 1000, INCONSISTENT_SCHEDULE",
    "500, 500, 0, INCONSISTENT_SCHEDULE",
    "625, 625, 1000, COMPUTES",
    "626, 625, 1000, INCONSISTENT_SCHEDULE",
    "625.01, 625, 1000, INCONSISTENT_SCHEDULE"
  })
  void severalFullRedemptionsAreInstalmentsOnlyBelowFaceValueAndWithinOneAndQuarterTimesIt(
      String first, String second, String face, String expected) {
    YieldInputs inputs =
        inputs(
            "2026-07-15",
            "2027-01-15",
            interest("2026-10-15", "25"),
            full("2026-10-15", first),
            full("2027-01-15", second));

    YieldCashFlows result = build(inputs, face);

    assertThat(result.reason())
        .isEqualTo(expected.equals("COMPUTES") ? null : YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void severalFullRedemptionsWithoutFaceValueAreInconsistent() {
    YieldInputs inputs =
        inputs(
            "2026-07-15",
            "2027-01-15",
            interest("2026-10-15", "25"),
            full("2026-10-15", "500"),
            full("2027-01-15", "500"));

    assertThat(YieldCashFlows.build(inputs, prices("100", null), SETTLEMENT).reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void twoEntriesRecordedTogetherForOneMovedPaymentAreInconsistent() {
    YieldCashFlows result =
        build(
            "2027-01-15",
            interest("2026-07-15", "25"),
            interest("2026-10-15", "25"),
            interest("2026-10-17", "25"),
            interest("2027-01-15", "25"),
            full("2027-01-15", "1000"));

    assertThat(result.reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  /** Only a tie at the latest recording time is a conflict (LLD 24.3 step 2). */
  @ParameterizedTest(name = "recorded {0}, {1}, {2}")
  @CsvSource({
    "1, 1, 2, COMPUTES",
    "1, 2, 2, INCONSISTENT_SCHEDULE",
    "2, 1, 1, COMPUTES",
    "3, 2, 1, COMPUTES"
  })
  void onlyAnEntryTiedAtTheLatestRecordingTimeIsInconsistent(
      int first, int second, int third, String expected) {
    Instant[] times = {
      RECORDED, RECORDED.plusSeconds(60), RECORDED.plusSeconds(120), RECORDED.plusSeconds(180)
    };
    YieldCashFlows result =
        build(
            "2027-01-15",
            interest("2026-07-15", "25"),
            flow("Interest", "2026-10-13", null, "25", times[first]),
            flow("Interest", "2026-10-15", null, "25", times[second]),
            flow("Interest", "2026-10-17", null, "25", times[third]),
            interest("2027-01-15", "25"),
            full("2027-01-15", "1000"));

    assertThat(result.reason())
        .isEqualTo(expected.equals("COMPUTES") ? null : YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void twoEarlierTiedEntriesLoseToLaterOneWhichStaysTheNextCoupon() {
    YieldCashFlows result =
        build(
            "2027-01-15",
            interest("2026-07-15", "25"),
            flow("Interest", "2026-10-13", null, "25", RECORDED),
            flow("Interest", "2026-10-15", null, "25", RECORDED),
            flow("Interest", "2026-10-17", null, "26", LATER),
            interest("2027-01-15", "25"),
            full("2027-01-15", "1000"));

    assertThat(result.reason()).isNull();
    assertThat(result.cashFlows().getFirst()).isEqualTo(cash("2026-10-17", "26"));
  }

  /** Case (a): a coupon moved from 5 Oct to 1 Oct, settlement on 2 Oct. */
  @Test
  void couponMovedBackAcrossSettlementKeepsOnlyTheLaterRecordedEntry() {
    YieldCashFlows result =
        build(
            "2027-01-05",
            interest("2026-07-05", "25"),
            flow("Interest", "2026-10-05", null, "25", RECORDED),
            flow("Interest", "2026-10-01", null, "25", LATER),
            interest("2027-01-05", "25"),
            full("2027-01-05", "1000"));

    assertThat(result.reason()).isNull();
    assertThat(result.cashFlows()).containsExactly(cash("2027-01-05", "1025"));
    assertThat(result.couponDates())
        .containsExactly(date("2026-07-05"), date("2026-10-01"), date("2027-01-05"));
    // the moved coupon is past, so the period runs 1 Oct to 5 Jan: 1 day of 96, never a stale 5 Oct
    assertThat(result.accrued()).isEqualByComparingTo("0.26");
  }

  /** Case (b): a coupon moved from 3 Oct to 5 Oct, settlement on 1 Oct. */
  @Test
  void couponMovedForwardIsTheNextCouponAndTheEarlierCouponTheAccrualStart() {
    YieldCashFlows result =
        YieldCashFlows.build(
            inputs(
                null,
                "2027-01-05",
                interest("2026-07-05", "25"),
                flow("Interest", "2026-10-03", null, "25", RECORDED),
                flow("Interest", "2026-10-05", null, "25", LATER),
                interest("2027-01-05", "25"),
                full("2027-01-05", "1000")),
            prices("100", "1000"),
            date("2026-10-01"));

    assertThat(result.reason()).isNull();
    assertThat(result.cashFlows().getFirst()).isEqualTo(cash("2026-10-05", "25"));
    assertThat(result.couponDates()).doesNotContain(date("2026-10-03"));
    // 88 of the 92 days from 5 Jul to 5 Oct, never minus a whole coupon off the dirty price
    assertThat(result.accrued()).isEqualByComparingTo("23.91");
  }

  /** Case (c): a coupon moved across its record date is compared with its old entry. */
  @Test
  void couponMovedAcrossItsRecordDateKeepsTheLaterRecordedEntry() {
    YieldCashFlows result =
        build(
            "2027-01-05",
            interest("2026-07-05", "25"),
            flow("Interest", "2026-10-01", "2026-09-24", "25", RECORDED),
            flow("Interest", "2026-10-10", "2026-10-03", "25", LATER),
            interest("2027-01-05", "25"),
            full("2027-01-05", "1000"));

    assertThat(result.reason()).isNull();
    assertThat(result.cashFlows().getFirst()).isEqualTo(cash("2026-10-10", "25"));
  }

  @ParameterizedTest(name = "coupons {0} days apart")
  @CsvSource({"14, 1", "15, 2"})
  void paymentsFifteenDaysApartAreNotOneMovedPayment(int gap, int kept) {
    List<StoredCashFlow> flows = new ArrayList<>(List.of(quarterly()));
    flows.add(partial("2026-12-01", "100"));
    flows.add(
        flow(
            "Partial Redemption", date("2026-12-01").plusDays(gap).toString(), null, "100", LATER));

    YieldCashFlows result =
        build(inputs(null, "2027-01-15", flows.toArray(StoredCashFlow[]::new)), "1000");

    assertThat(
            result.cashFlows().stream()
                .filter(cash -> cash.amount().compareTo(new BigDecimal("100")) == 0))
        .hasSize(kept);
  }

  @Test
  void shortFinalPeriodIsNotJoinedToTheCouponBeforeIt() {
    YieldCashFlows result =
        build(
            "2027-01-15",
            interest("2026-07-15", "25"),
            interest("2026-10-15", "25"),
            interest("2027-01-05", "8"),
            interest("2027-01-15", "2"),
            full("2027-01-15", "1000"));

    assertThat(result.reason()).isNull();
    assertThat(result.cashFlows())
        .containsExactly(
            cash("2026-10-15", "25"), cash("2027-01-05", "8"), cash("2027-01-15", "1002"));
  }

  @Test
  void movedFullRedemptionKeepsTheLaterRecordedEntry() {
    YieldCashFlows result =
        build(
            "2027-01-15",
            interest("2026-07-15", "25"),
            interest("2026-10-15", "25"),
            interest("2027-01-15", "25"),
            flow("Full Redemption", "2027-01-12", null, "1000", RECORDED),
            flow("Full Redemption", "2027-01-15", null, "1000", LATER));

    assertThat(result.reason()).isNull();
    assertThat(result.cashFlows().getLast()).isEqualTo(cash("2027-01-15", "1025"));
  }

  @Test
  void zeroAmountInterestIsNoCouponDateAndZeroCouponBondsAccrueNothing() {
    YieldCashFlows result =
        build("2027-01-15", interest("2026-07-15", "0"), full("2027-01-15", "1000"));

    assertThat(result.reason()).isNull();
    assertThat(result.couponDates()).isEmpty();
    assertThat(result.cumulative()).isTrue();
    assertThat(result.accrued()).isEqualByComparingTo("0");
    assertThat(result.cashFlows()).containsExactly(cash("2027-01-15", "1000"));
  }

  @Test
  void bondPayingItsOnlyInterestAtMaturityAccruesNothing() {
    YieldCashFlows result =
        build("2027-01-15", interest("2027-01-15", "250"), full("2027-01-15", "1000"));

    assertThat(result.reason()).isNull();
    assertThat(result.cumulative()).isTrue();
    assertThat(result.couponDates()).containsExactly(date("2027-01-15"));
    assertThat(result.accrued()).isEqualByComparingTo("0");
    assertThat(result.cashFlows()).containsExactly(cash("2027-01-15", "1250"));
  }

  @Test
  void premiumZeroCouponBondNeverAccruesItsPremium() {
    YieldCashFlows result = build("2027-01-15", full("2027-01-15", "1600"));

    assertThat(result.reason()).isNull();
    assertThat(result.accrued()).isEqualByComparingTo("0");
  }

  @Test
  void bondWhoseCouponsAreAllPastAccruesNothing() {
    YieldCashFlows result =
        build("2027-01-15", interest("2026-07-15", "25"), full("2027-01-15", "1000"));

    assertThat(result.reason()).isNull();
    assertThat(result.cumulative()).isFalse();
    assertThat(result.accrued()).isEqualByComparingTo("0");
  }

  @Test
  void stalePastInterestEntryNoLongerHidesCumulativeBond() {
    // INE039A09OG1's shape: one old interest entry, years of interest in the final payment
    YieldCashFlows result =
        build(
            inputs(
                "2012-02-15",
                "2027-02-15",
                interest("2013-02-15", "458"),
                interest("2027-02-15", "13618"),
                full("2027-02-15", "5000")),
            "5000");

    assertThat(result.reason()).isNull();
    assertThat(result.cumulative()).isTrue();
    assertThat(result.accrued()).isEqualByComparingTo("0");
    assertThat(result.cashFlows()).containsExactly(cash("2027-02-15", "18618"));
  }

  @ParameterizedTest
  @CsvSource({
    // last coupon, final coupon date, final coupon, expected accrued at 2 Oct 2026
    "2026-03-01, 2027-03-01, 85.00, 50.07",
    "2026-09-01, 2027-03-01, 40.00, 6.85",
    "2026-09-01, 2026-12-01, 20.00, 6.81",
    "2026-09-20, 2026-10-20, 8.00, 3.20"
  })
  void regularBondInItsFinalCouponPeriodIsNotCumulativeAndAccrues(
      String last, String finalDate, String coupon, String accrued) {
    YieldCashFlows result =
        build(
            finalDate,
            interest("2025-03-01", coupon),
            interest(last, coupon),
            interest(finalDate, coupon),
            full(finalDate, "1000"));

    assertThat(result.reason()).isNull();
    assertThat(result.cumulative()).isFalse();
    assertThat(result.accrued()).isEqualByComparingTo(accrued);
  }

  @Test
  void largeFinalInterestAfterRegularGapIsCumulative() {
    YieldCashFlows result =
        build(
            "2027-06-30",
            interest("2026-06-30", "50"),
            interest("2027-06-30", "600"),
            full("2027-06-30", "1000"));

    assertThat(result.cumulative()).isTrue();
    assertThat(result.accrued()).isEqualByComparingTo("0");
  }

  @Test
  void theUnmovedFlowsOfAnInputsRecordAreCopied() {
    List<StoredCashFlow> flows = new ArrayList<>(List.of(quarterly()));
    YieldInputs inputs = new YieldInputs(flows, null, null);
    flows.clear();

    assertThat(inputs.cashFlows()).hasSize(4);
  }

  // ---- Calculation version 3 (decision 0031): U-YLD-27 (D-1b part) to U-YLD-30, U-YLD-32 (D-1b
  // part), U-YLD-33, and U-YLD-02's "no final redemption" with and without a confirmed partial.

  /** Quarterly due dates from 15 Oct 2026, one per partial redemption. */
  private static final String[] QUARTERS = {
    "2026-10-15", "2027-01-15", "2027-04-15", "2027-07-15", "2027-10-15", "2028-01-15"
  };

  /**
   * A partial-only bond: a past coupon on 15 Jul 2026, then on each quarter a coupon of 10 and a
   * partial redemption of the given amount; the redemption date is the last partial's due date.
   */
  private static YieldInputs partialOnly(@Nullable String... amounts) {
    List<StoredCashFlow> flows = new ArrayList<>();
    flows.add(interest("2026-07-15", "10"));
    for (int i = 0; i < amounts.length; i++) {
      flows.add(interest(QUARTERS[i], "10"));
      flows.add(partial(QUARTERS[i], amounts[i]));
    }
    return new YieldInputs(flows, date("2026-01-15"), date(QUARTERS[amounts.length - 1]), null);
  }

  private static YieldCashFlows partialBuild(@Nullable String face, @Nullable String... amounts) {
    return build(partialOnly(amounts), face);
  }

  @Test
  void fivePartialsOfTwoHundredOnThousandArePromotedAndCompute() {
    YieldCashFlows result = partialBuild("1000", "200", "200", "200", "200", "200");

    assertThat(result.reason()).isNull();
    assertThat(result.partialAsFinal()).isTrue();
    assertThat(result.scaled()).isFalse();
    assertThat(result.lowRedemptionTotal()).isFalse();
    assertThat(result.cashFlows()).hasSize(5).last().isEqualTo(cash("2027-10-15", "210"));
    assertThat(result.accrued()).isEqualByComparingTo("8.59");
  }

  @Test
  void threePartialsOfNineNineNineNinetyNineConfirmWithinThreePaise() {
    assertThat(partialBuild("1000", "333.33", "333.33", "333.33").partialAsFinal()).isTrue();
  }

  @ParameterizedTest(name = "last partial {0}: kept total {1} on 1000 with t = 0.05")
  @CsvSource({
    "199.95, COMPUTES",
    "199.94, INCONSISTENT_SCHEDULE",
    "200.05, COMPUTES",
    "200.06, INCONSISTENT_SCHEDULE",
    "200.04, COMPUTES"
  })
  void theToleranceIsOnePaisaPerKeptPartialBothBoundsInclusive(String last, String expected) {
    // 200.04: a final total holding 0.04 of interest; totals, never principal, are compared
    YieldCashFlows result = partialBuild("1000", "200", "200", "200", "200", last);

    assertThat(result.reason())
        .isEqualTo(expected.equals("COMPUTES") ? null : YieldReason.valueOf(expected));
    assertThat(result.partialAsFinal()).isEqualTo(expected.equals("COMPUTES"));
  }

  @Test
  void theToleranceCountsKeptPartialsOnly() {
    // a past partial and the coupons do not widen t: three kept partials give t = 0.03
    List<StoredCashFlow> flows =
        new ArrayList<>(partialOnly("333.33", "333.33", "333.30").cashFlows());
    flows.add(partial("2026-04-15", "250"));
    YieldInputs inputs = new YieldInputs(flows, date("2026-01-15"), date("2027-04-15"), null);
    List<StoredCashFlow> wider =
        new ArrayList<>(partialOnly("333.33", "333.33", "333.31").cashFlows());
    wider.add(partial("2026-04-15", "250"));

    assertThat(build(inputs, "1000").reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(
            build(new YieldInputs(wider, date("2026-01-15"), date("2027-04-15"), null), "1000")
                .partialAsFinal())
        .isTrue();
  }

  @Test
  void missingKeptPartialAmountIsNeverMissingFutureAmounts() {
    YieldCashFlows result = partialBuild("1000", "200", "200", null, "200", "200");

    assertThat(result.reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(result.partialAsFinal()).isFalse();
  }

  @Test
  void missingKeptInterestAfterConfirmedPromotionIsMissingFutureAmounts() {
    List<StoredCashFlow> flows = new ArrayList<>(partialOnly("500", "500").cashFlows());
    flows.add(interest("2026-11-15", null));
    YieldInputs inputs = new YieldInputs(flows, date("2026-01-15"), date("2027-01-15"), null);

    assertThat(build(inputs, "1000").reason()).isEqualTo(YieldReason.MISSING_FUTURE_AMOUNTS);
  }

  @Test
  void noFaceValueOrZeroRefusesThePromotion() {
    assertThat(partialBuild(null, "500", "500").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(partialBuild("0", "500", "500").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void anExInterestPartialIsNotCounted() {
    List<StoredCashFlow> flows = new ArrayList<>(partialOnly("200", "400", "400").cashFlows());
    flows.removeIf(flow -> date("2026-10-15").equals(flow.dueDate()));
    flows.add(flow("Interest", "2026-10-15", "2026-10-01", "10", RECORDED));
    flows.add(flow("Partial Redemption", "2026-10-15", "2026-10-01", "200", RECORDED));
    YieldInputs inputs = new YieldInputs(flows, date("2026-01-15"), date("2027-04-15"), null);

    assertThat(build(inputs, "1000").reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(build(inputs, "800").partialAsFinal()).isTrue();
  }

  @Test
  void keptFullRedemptionDisablesThePromotion() {
    List<StoredCashFlow> flows =
        new ArrayList<>(partialOnly("200", "200", "200", "200").cashFlows());
    flows.add(interest("2027-10-15", "10"));
    flows.add(full("2027-10-15", "200"));
    YieldInputs inputs = new YieldInputs(flows, date("2026-01-15"), date("2027-10-15"), null);

    YieldCashFlows result = build(inputs, "1000");
    assertThat(result.reason()).isNull();
    assertThat(result.partialAsFinal()).isFalse();
  }

  @Test
  void noFinalRedemptionAmongTheKeptPaymentsWithAndWithoutConfirmedPartial() {
    // U-YLD-02: coupons only (INE939X07275) stay refused; a partial-only schedule reaching face
    assertThat(
            build("2027-01-15", interest("2026-10-15", "25"), interest("2027-01-15", "25"))
                .reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(partialBuild("1000", "500", "500").reason()).isNull();
  }

  @Test
  void totalReachingTheFaceValueBeforeTheLatestPartialRefuses() {
    assertThat(partialBuild("1000", "500", "500", "200").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(partialBuild("1000", "500", "500", "0").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void couponDueAfterThePromotedPaymentRefuses() {
    List<StoredCashFlow> flows = new ArrayList<>(partialOnly("500", "500").cashFlows());
    flows.add(interest("2027-02-15", "5"));
    YieldInputs inputs = new YieldInputs(flows, date("2026-01-15"), date("2027-01-15"), null);

    assertThat(build(inputs, "1000").reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @ParameterizedTest(name = "redemption date {0} days after the promoted payment: {1}")
  @CsvSource({
    "15, INCONSISTENT_SCHEDULE",
    "14, COMPUTES",
    "1, COMPUTES",
    "-15, INCONSISTENT_SCHEDULE"
  })
  void thePromotedPaymentMustBeWithinFourteenDaysOfTheRedemptionDate(long days, String expected) {
    YieldInputs inputs =
        new YieldInputs(
            partialOnly("500", "500").cashFlows(),
            date("2026-01-15"),
            date("2027-01-15").plusDays(days),
            null);

    assertThat(build(inputs, "1000").reason())
        .isEqualTo(expected.equals("COMPUTES") ? null : YieldReason.valueOf(expected));
  }

  @Test
  void theAmountChecksStillRunAfterConfirmation() {
    List<StoredCashFlow> flows = new ArrayList<>(partialOnly("500", "500").cashFlows());
    flows.add(flow("Other", "2026-12-15", "-1"));
    YieldInputs negative = new YieldInputs(flows, date("2026-01-15"), date("2027-01-15"), null);

    assertThat(build(negative, "1000").reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    // below 0.5 x face and above 5 x face cannot be confirmed: refused, never a low total
    YieldCashFlows low = partialBuild("1000", "200", "200");
    assertThat(low.reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(low.lowRedemptionTotal()).isFalse();
    assertThat(partialBuild("1000", "3000", "3000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void theFinalInterestOnPartialFinalDateIsShortFinalPeriod() {
    // U-YLD-27: an interest due on the final partial's date is exempt from its cluster, so the
    // regular coupon five days before it and the final interest are both kept
    List<StoredCashFlow> flows = new ArrayList<>(partialOnly("500", "500").cashFlows());
    flows.add(interest("2027-01-10", "9"));
    YieldInputs inputs = new YieldInputs(flows, date("2026-01-15"), date("2027-01-15"), null);

    YieldCashFlows result = build(inputs, "1000");
    assertThat(result.reason()).isNull();
    assertThat(result.cashFlows()).contains(cash("2027-01-10", "9"), cash("2027-01-15", "510"));
  }

  @Test
  void finalPartialMovedEarlierWithItsStaleLaterEntryStoredIsInconsistent() {
    // U-YLD-27 condition (d): step 1's latest partial (15 Jan, stale) differs from the resolved one
    YieldInputs inputs =
        new YieldInputs(
            List.of(
                interest("2026-07-15", "10"),
                interest("2026-10-15", "10"),
                partial("2026-10-15", "500"),
                interest("2027-01-10", "10"),
                partial("2027-01-15", "500"),
                flow("Partial Redemption", "2027-01-10", null, "500", LATER)),
            date("2026-01-15"),
            date("2027-01-10"),
            null);

    ResolvedPayments resolved = ResolvedPayments.of(inputs.cashFlows());
    assertThat(java.util.Objects.requireNonNull(resolved.exemptionFinalRedemption()).dueDate())
        .isEqualTo(date("2027-01-15"));
    assertThat(java.util.Objects.requireNonNull(resolved.finalRedemption()).dueDate())
        .isEqualTo(date("2027-01-10"));
    assertThat(build(inputs, "1000").reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void finalPartialMovedLaterIsConfirmedAndKeepsBothCoupons() {
    // U-YLD-27: moved from 19 Mar to 25 Mar 2027 with its old interest entry still stored; the
    // 25 Mar interest is exempt (a short final period), so both interest entries are kept, as
    // decision 0012 does for a bond with a full redemption (tech debt)
    YieldInputs inputs =
        new YieldInputs(
            List.of(
                interest("2026-09-19", "10"),
                interest("2026-12-19", "10"),
                partial("2026-12-19", "500"),
                interest("2027-03-19", "10"),
                partial("2027-03-19", "500"),
                flow("Interest", "2027-03-25", null, "10", LATER),
                flow("Partial Redemption", "2027-03-25", null, "500", LATER)),
            date("2026-03-19"),
            date("2027-03-25"),
            null);

    YieldCashFlows result = build(inputs, "1000");
    assertThat(result.reason()).isNull();
    assertThat(result.partialAsFinal()).isTrue();
    assertThat(result.cashFlows())
        .containsExactly(
            cash("2026-12-19", "510"), cash("2027-03-19", "10"), cash("2027-03-25", "510"));
  }

  @Test
  void partialOnlyBondWhoseOnlyFutureCouponIsOnThePromotedDateIsCumulative() {
    // U-YLD-30: the cumulative test reads the step 2a final redemption
    YieldInputs inputs =
        new YieldInputs(
            List.of(
                partial("2027-04-15", "500"),
                interest("2027-10-15", "300"),
                partial("2027-10-15", "500")),
            date("2024-10-15"),
            date("2027-10-15"),
            null);

    YieldCashFlows result = build(inputs, "1000");
    assertThat(result.reason()).isNull();
    assertThat(result.cumulative()).isTrue();
    assertThat(result.accrued()).isEqualByComparingTo("0");
    AccrualTimeline timeline = AccrualTimeline.of(inputs);
    for (LocalDate settlement = SETTLEMENT;
        settlement.isBefore(date("2027-10-15"));
        settlement = settlement.plusDays(7)) {
      for (String face : new String[] {"1000", "500"}) {
        YieldCashFlows day = YieldCashFlows.build(inputs, prices("100", face), settlement);
        if (day.reason() == null) {
          assertThat(day.cumulative())
              .as("%s", settlement)
              .isEqualTo(timeline.cumulativeAt(settlement));
        }
      }
    }
  }

  @Test
  void regularMonthlyPartialOnlyBondInItsFinalPeriodAccrues() {
    YieldInputs inputs =
        new YieldInputs(
            List.of(
                interest("2026-08-15", "8.33"),
                interest("2026-09-15", "8.33"),
                interest("2026-10-15", "8.33"),
                partial("2026-10-15", "1000")),
            date("2026-07-15"),
            date("2026-10-15"),
            null);

    YieldCashFlows result = build(inputs, "1000");
    assertThat(result.reason()).isNull();
    assertThat(result.cumulative()).isFalse();
    assertThat(result.accrued()).isEqualByComparingTo("4.72");
  }

  /**
   * A 10% quarterly bond listed for 100 bonds of 1,000: coupons of 2,500 and 1,00,000 redeemed on
   * 15 Jan 2027 (U-YLD-32).
   */
  private static YieldInputs issueLevel(@Nullable String rate, String... extra) {
    List<StoredCashFlow> flows =
        new ArrayList<>(
            List.of(
                interest("2026-07-15", "2500"),
                interest("2026-10-15", "2500"),
                interest("2027-01-15", "2500"),
                full("2027-01-15", "100000")));
    for (int i = 0; i < extra.length; i += 3) {
      flows.add(flow(extra[i], extra[i + 1], extra[i + 2]));
    }
    return new YieldInputs(
        flows, date("2026-04-15"), date("2027-01-15"), rate == null ? null : new BigDecimal(rate));
  }

  @Test
  void provenIssueLevelScheduleIsScaledToOneBondAsOneSet() {
    YieldCashFlows result = build(issueLevel("0.10"), "1000");
    YieldCashFlows unscaled = build(issueLevel("0.10"), "100000");

    assertThat(result.reason()).isNull();
    assertThat(result.scaled()).isTrue();
    assertThat(result.partialAsFinal()).isFalse();
    assertThat(result.cashFlows())
        .extracting(CashFlow::dueDate)
        .containsExactly(date("2026-10-15"), date("2027-01-15"));
    assertThat(result.cashFlows().get(0).amount()).isEqualByComparingTo("25");
    assertThat(result.cashFlows().get(1).amount()).isEqualByComparingTo("1025");
    // the mid-period accrual reads the scaled coupon: the unscaled accrual / 100, not 0
    assertThat(unscaled.scaled()).isFalse();
    assertThat(result.accrued())
        .isEqualByComparingTo(
            unscaled.accrued().movePointLeft(2).setScale(2, java.math.RoundingMode.HALF_EVEN))
        .isEqualByComparingTo("21.47");
  }

  @Test
  void scheduleThatIsNotProvenIssueLevelKeepsItsVersionTwoReason() {
    // no coupon rate, a zero coupon rate, a redemption inexact by a paisa, a non-whole factor,
    // and a partial-only schedule (never promoted after scaling): the band refuses as before
    assertThat(build(issueLevel(null), "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(build(issueLevel("0"), "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(
            build(issueLevel("0.10", "Partial Redemption", "2026-12-15", "0.01"), "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(build(issueLevel("0.10"), "999.99").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    YieldCashFlows partials =
        build(
            new YieldInputs(
                partialOnly("50000", "50000").cashFlows(),
                date("2026-01-15"),
                date("2027-01-15"),
                new BigDecimal("0.004")),
            "1000");
    assertThat(partials.reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(partials.scaled()).isFalse();
    // R exactly five times the face value passes the band unscaled
    assertThat(build(issueLevel("0.10"), "20000").scaled()).isFalse();
    assertThat(build(issueLevel("0.10"), "20000").reason()).isNull();
  }

  @Test
  void pastRedemptionStopsTheScalingWithoutThrowing() {
    // PR #177 review R7: principal repaid before settlement (here 333.33, not divisible by the
    // factor) means the face value may be stale; the schedule is not scaled and the band refuses
    YieldCashFlows result =
        build(issueLevel("0.10", "Partial Redemption", "2026-05-15", "333.33"), "1000");

    assertThat(result.reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(result.scaled()).isFalse();
  }

  @Test
  void issueLevelScheduleWithExInterestPartialRedemptionIsNotScaled() {
    // PR #177 review R1 (INE540P07475 on 2027-12-20): half the issue is redeemed on 15 Oct, record
    // date 30 Sep, so it is ex-interest on 2 Oct; the kept full of 50,000 would give k = 50 against
    // an unreduced face of 1,000 and double every cash flow. The coupons of 1,250, 1,250 and 625
    // pass the step 5.0 cross-check for k = 50, so only the ex-interest guard refuses (review R5).
    YieldInputs inputs =
        new YieldInputs(
            List.of(
                interest("2026-07-15", "1250"),
                interest("2026-10-15", "1250"),
                interest("2027-01-15", "625"),
                flow("Partial Redemption", "2026-10-15", "2026-09-30", "50000", RECORDED),
                full("2027-01-15", "50000")),
            date("2026-04-15"),
            date("2027-01-15"),
            new BigDecimal("0.10"));

    YieldCashFlows result = build(inputs, "1000");

    assertThat(result.reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(result.scaled()).isFalse();
    assertThat(result.cashFlows()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"600", "1"})
  void lowRedemptionTotalWithExInterestRedemptionIsInconsistentAsInVersionTwo(String exInterest) {
    // PR #177 review R2 and R4: the seller keeps the partial (record date before settlement), so
    // the low kept total of 8.74 is published, not missing; version 2 refused it as inconsistent
    StoredCashFlow[] flows = {
      interest("2026-07-15", "25"),
      interest("2026-10-15", "25"),
      flow("Partial Redemption", "2026-12-15", "2026-09-30", exInterest, RECORDED),
      full("2027-01-15", "8.74")
    };
    YieldCashFlows result = build("2027-01-15", flows);

    assertThat(result.reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(result.lowRedemptionTotal()).isFalse();
    assertThat(result.cashFlows()).isEmpty();
    assertThat(
            AccrualTimeline.of(inputs(null, "2027-01-15", flows))
                .buildsAt(SETTLEMENT, new BigDecimal("1000")))
        .isFalse();
  }

  @Test
  void lowRedemptionTotalAfterPrincipalDueOnSettlementIsInconsistent() {
    // PR #177 review R8: face 100, 60 repaid on the settlement date, 40 later; the kept 40 is
    // below half the face, but the principal is published, not missing
    YieldCashFlows result =
        build(
            inputs(
                null,
                "2027-01-15",
                interest("2026-07-15", "2"),
                flow("Partial Redemption", "2026-10-02", "60"),
                interest("2027-01-15", "1"),
                full("2027-01-15", "40")),
            "100");

    assertThat(result.reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(result.lowRedemptionTotal()).isFalse();
    assertThat(result.cashFlows()).isEmpty();
  }

  @Test
  void lowRedemptionTotalIsMissingFutureAmounts() {
    // U-YLD-33 (AC-A1): every kept amount known and R below half the face value
    YieldCashFlows low =
        build(
            "2027-01-15",
            interest("2026-07-15", "25"),
            interest("2026-10-15", "25"),
            full("2027-01-15", "8.74"));
    assertThat(low.reason()).isEqualTo(YieldReason.MISSING_FUTURE_AMOUNTS);
    assertThat(low.lowRedemptionTotal()).isTrue();
    assertThat(low.cashFlows()).isEmpty();
    // a negative amount stays inconsistent; exactly half passes to the band; R equal to face
    YieldCashFlows negative =
        build(
            "2027-01-15",
            interest("2026-07-15", "25"),
            interest("2026-10-15", "-1"),
            full("2027-01-15", "8.74"));
    assertThat(negative.reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(negative.lowRedemptionTotal()).isFalse();
    assertThat(
            build(
                    "2027-01-15",
                    interest("2026-07-15", "25"),
                    interest("2026-10-15", "25"),
                    full("2027-01-15", "500"))
                .reason())
        .isNull();
    assertThat(build("2027-01-15", quarterly()).lowRedemptionTotal()).isFalse();
  }
}
