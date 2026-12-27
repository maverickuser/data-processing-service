package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.check;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.mismatch;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.notSingle;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.redemption;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.repair;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.terms;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.tuple;

import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.Adjustment;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.AdjustmentCode;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.Mismatch;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.MismatchCode;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** U-YLD-62 to U-YLD-67 and U-YLD-70 to U-YLD-72: the schedule check (LLD section 28.3). */
class ScheduleCheckTest {

  private static final CouponTerms ANNUAL = terms(1, "8");
  private static final String SETTLEMENT = "2026-12-28";

  /* U-YLD-62: a missing final coupon. */

  @Test
  void addsTheShortFinalCouponOfNhai() {
    ScheduleOutcome outcome =
        check(
            terms(1, "8.75"),
            SETTLEMENT,
            interest("2027-03-15", "87.5"),
            flow("Interest", "2028-03-15", "2028-02-29", "87.5"),
            redemption("2029-02-05", "1000"));

    Adjustment added = repair(outcome).adjustments().getFirst();
    assertThat(added.code()).isEqualTo(AdjustmentCode.FINAL_COUPON_ADDED);
    assertThat(added.coupon()).isEqualByComparingTo("78.39");
    assertThat(added.published()).isNull();
    assertThat(added.periodStart()).isEqualTo(date("2028-03-15"));
    assertThat(added.days()).isEqualTo(327);
    assertThat(added.rate()).isEqualByComparingTo("8.75");
    // 15 days before, the offset of the latest published interest
    assertThat(added.recordDate()).isEqualTo(date("2029-01-21"));
    assertThat(payments(outcome))
        .extracting(StoredCashFlow::eventType, StoredCashFlow::dueDate)
        .endsWith(
            tuple("Interest", date("2029-02-05")), tuple("Full Redemption", date("2029-02-05")));
    assertThat(payments(outcome).getLast().amount()).isEqualByComparingTo("1000");
  }

  @Test
  void addsRegularFinalCoupon() {
    Adjustment added =
        repair(
                check(
                    ANNUAL,
                    SETTLEMENT,
                    interest("2027-03-01", "80"),
                    interest("2028-03-01", "80"),
                    redemption("2029-03-01", "1000")))
            .adjustments()
            .getFirst();

    assertThat(added.code()).isEqualTo(AdjustmentCode.FINAL_COUPON_ADDED);
    assertThat(added.coupon()).isEqualByComparingTo("80.00");
  }

  @Test
  void anAddedCouponKeepsRecordDateOnOrBeforeSettlement() {
    Adjustment added =
        repair(
                check(
                    ANNUAL,
                    "2028-02-25",
                    interest("2026-03-01", "80"),
                    interest("2027-03-01", "80"),
                    flow("Full Redemption", "2028-03-01", "2028-02-28", "1000")))
            .adjustments()
            .getFirst();

    assertThat(added.recordDate()).isEqualTo(date("2028-02-15"));
  }

  /* U-YLD-63: missing interim coupons. */

  @Test
  void addsEveryGridDateOfGapPastOnesWithoutRecordDate() {
    ScheduleOutcome outcome =
        check(
            terms(4, "8"),
            "2027-05-01",
            interest("2026-10-01", "20"),
            interest("2027-10-01", "20"),
            interest("2028-01-01", "20"),
            redemption("2028-01-01", "1000"));

    // 365 days are four periods; the coupon of 20 confirms the gap
    assertThat(repair(outcome).adjustments())
        .extracting(
            Adjustment::dueDate, Adjustment::code, Adjustment::recordDate, Adjustment::periodStart)
        .containsExactly(
            tuple(
                date("2027-01-01"), AdjustmentCode.MISSING_COUPON_ADDED, null, date("2026-10-01")),
            tuple(
                date("2027-04-01"), AdjustmentCode.MISSING_COUPON_ADDED, null, date("2027-01-01")),
            tuple(
                date("2027-07-01"),
                AdjustmentCode.MISSING_COUPON_ADDED,
                date("2027-06-16"),
                date("2027-04-01")));
    assertThat(payments(outcome)).hasSize(7);
  }

  @Test
  void refusesGapWhoseNextCouponIsNotOneFullCoupon() {
    Mismatch refused =
        mismatch(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2026-03-01", "80"),
                interest("2028-03-01", "160"),
                redemption("2029-03-01", "1080")));

    assertThat(refused.code()).isEqualTo(MismatchCode.LONG_PERIOD);
  }

  /* U-YLD-64: a short final period paid in full. */

  @Test
  void proRatesTheFinalCouponOfRecInsideTheRedemption() {
    ScheduleOutcome outcome =
        check(
            terms(1, "7.38"),
            SETTLEMENT,
            interest("2026-12-01", "73.8"),
            flow("Interest", "2027-12-01", "2027-11-16", "73.8"),
            flow("Full Redemption", "2027-12-19", "2027-12-03", "1073.8"));

    Adjustment corrected = repair(outcome).adjustments().getFirst();
    assertThat(corrected.code()).isEqualTo(AdjustmentCode.FINAL_COUPON_PRORATED);
    assertThat(corrected.published()).isEqualByComparingTo("73.8");
    assertThat(corrected.coupon()).isEqualByComparingTo("3.63");
    assertThat(corrected.days()).isEqualTo(18);
    assertThat(corrected.recordDate()).isEqualTo(date("2027-12-03"));
    List<StoredCashFlow> payments = payments(outcome);
    assertThat(payments.get(2).amount()).isEqualByComparingTo("3.63");
    assertThat(payments.get(3).amount()).isEqualByComparingTo("1000");
  }

  @Test
  void dividesBy365WhenNo29FebruaryFollowsThePeriodStart() {
    Adjustment corrected =
        repair(
                check(
                    ANNUAL,
                    SETTLEMENT,
                    interest("2028-03-01", "80"),
                    interest("2029-03-01", "80"),
                    redemption("2029-03-19", "1080")))
            .adjustments()
            .getFirst();

    assertThat(corrected.coupon()).isEqualByComparingTo("3.95");
  }

  @Test
  void changesCouponOnItsOwnRowAndLeavesTheRedemption() {
    ScheduleOutcome outcome =
        check(
            ANNUAL,
            SETTLEMENT,
            interest("2027-03-01", "80"),
            interest("2028-03-01", "80"),
            interest("2028-03-19", "80"),
            redemption("2028-03-19", "1000"));

    assertThat(repair(outcome).adjustments().getFirst().coupon()).isEqualByComparingTo("3.95");
    assertThat(payments(outcome)).hasSize(4);
    assertThat(payments(outcome).get(2).amount()).isEqualByComparingTo("3.95");
    assertThat(payments(outcome).get(3).amount()).isEqualByComparingTo("1000");
  }

  @Test
  void acceptsCorrectProRata() {
    assertThat(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2027-03-01", "80"),
                interest("2028-03-01", "80"),
                redemption("2028-03-19", "1003.95")))
        .isInstanceOf(ScheduleOutcome.Agrees.class);
  }

  /* U-YLD-65: each mismatch, nothing repaired in part. */

  @Test
  void refusesWrongCoupon() {
    Mismatch refused =
        mismatch(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2027-03-01", "80"),
                interest("2028-03-01", "60"),
                redemption("2028-03-01", "1000")));

    assertThat(refused.code()).isEqualTo(MismatchCode.COUPON_AMOUNT);
    assertThat(refused.published()).isEqualByComparingTo("60");
    assertThat(refused.expected()).isEqualByComparingTo("80");
  }

  @Test
  void refusesWrongShortFinalCouponAgainstTheStub() {
    Mismatch refused =
        mismatch(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2027-03-01", "80"),
                interest("2028-03-01", "80"),
                interest("2028-06-01", "50"),
                redemption("2028-06-01", "1000")));

    assertThat(refused.code()).isEqualTo(MismatchCode.COUPON_AMOUNT);
    assertThat(refused.expected()).isEqualByComparingTo("20.16");
  }

  @Test
  void refusesShortPeriodBeforeTheFinalOne() {
    Mismatch refused =
        mismatch(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2027-03-01", "80"),
                interest("2027-06-01", "80"),
                interest("2028-06-01", "80"),
                redemption("2028-06-01", "1000")));

    assertThat(refused.code()).isEqualTo(MismatchCode.PAYMENT_DATES);
    assertThat(refused.dueDate()).isEqualTo(date("2027-06-01"));
  }

  @Test
  void refusesTheWholeScheduleAtTheEarliestMismatch() {
    Mismatch refused =
        mismatch(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2026-03-01", "80"),
                interest("2027-03-01", "50"),
                interest("2028-03-01", "80"),
                redemption("2028-03-19", "1080")));

    assertThat(refused.code()).isEqualTo(MismatchCode.COUPON_AMOUNT);
    assertThat(refused.dueDate()).isEqualTo(date("2027-03-01"));
  }

  @Test
  void judgesNoFirstCouponButJudgesExInterestOnes() {
    assertThat(check(ANNUAL, SETTLEMENT, redemption("2029-03-01", "1000")))
        .isInstanceOf(ScheduleOutcome.Agrees.class);
    // an ex-interest coupon is judged all the same
    assertThat(
            check(
                ANNUAL,
                "2027-02-20",
                interest("2026-03-01", "80"),
                interest("2027-03-01", "50"),
                interest("2028-03-01", "80"),
                redemption("2028-03-01", "1000")))
        .isInstanceOf(ScheduleOutcome.Mismatched.class);
  }

  /** An ex-interest coupon without an amount bounds periods; nothing is judged on its date. */
  @Test
  void judgesNothingOnAnExInterestCouponWithoutAmount() {
    // earlier, with a gap before it that stays as published
    assertThat(
            check(
                ANNUAL,
                "2027-02-20",
                interest("2025-03-01", "80"),
                flow("Interest", "2027-03-01", "2027-02-14", null),
                interest("2028-03-01", "80"),
                redemption("2028-03-01", "1000")))
        .isInstanceOf(ScheduleOutcome.Agrees.class);
    // the final one
    assertThat(
            check(
                ANNUAL,
                "2028-02-20",
                interest("2027-03-01", "80"),
                flow("Interest", "2028-03-01", "2028-02-14", null),
                redemption("2028-03-15", "1000")))
        .isInstanceOf(ScheduleOutcome.Agrees.class);
  }

  @Test
  void needsKeptFullRedemption() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> check(ANNUAL, SETTLEMENT, interest("2027-03-01", "80")));
  }

  /* U-YLD-66: a rate that is not single. */

  @Test
  void agreesOnTwoRateFinalProRata() {
    assertThat(
            check(
                notSingle(1, "0.2", "8.1"),
                SETTLEMENT,
                interest("2025-10-15", "83"),
                interest("2026-10-15", "83"),
                interest("2027-02-23", "29.79"),
                redemption("2027-02-23", "1000")))
        .isInstanceOf(ScheduleOutcome.Agrees.class);
  }

  @Test
  void refusesFullCouponOnShortFinalPeriodWithTwoRates() {
    Mismatch refused =
        mismatch(
            check(
                notSingle(1, "0.5", "7.04"),
                SETTLEMENT,
                interest("2026-12-01", "70.4"),
                interest("2027-12-01", "70.4"),
                redemption("2028-03-25", "1070.4")));

    assertThat(refused.code()).isEqualTo(MismatchCode.RATE_NOT_SINGLE);
  }

  @ParameterizedTest
  @CsvSource({
    // a gap; no final coupon; no short final coupon
    "2029-03-01, 1080, RATE_NOT_SINGLE",
    "2028-03-01, 1000, RATE_NOT_SINGLE",
    "2027-06-01, 1000, RATE_NOT_SINGLE",
    // a long final period neither a gap, a pro rata nor a stub
    "2028-09-01, 1010, LONG_PERIOD",
  })
  void refusesMissingDateWithTwoRates(String redeemed, String amount, MismatchCode code) {
    assertThat(
            mismatch(
                    check(
                        notSingle(1, "7", "8"),
                        SETTLEMENT,
                        interest("2026-03-01", "80"),
                        interest("2027-03-01", "80"),
                        redemption(redeemed, amount)))
                .code())
        .isEqualTo(code);
  }

  @Test
  void refusesAnOffGridStubWithTwoRatesAsMissingDate() {
    assertThat(
            mismatch(
                    check(
                        notSingle(1, "7", "8"),
                        SETTLEMENT,
                        interest("2026-03-01", "80"),
                        interest("2027-03-01", "80"),
                        redemption("2028-09-01", "1040.33")))
                .code())
        .isEqualTo(MismatchCode.RATE_NOT_SINGLE);
  }

  @Test
  void doesNotJudgeAmountsWithTwoRates() {
    assertThat(
            check(
                notSingle(1, "7", "8"),
                SETTLEMENT,
                interest("2026-03-01", "55"),
                interest("2027-03-01", "55"),
                interest("2028-03-01", "55"),
                redemption("2028-03-01", "1000")))
        .isInstanceOf(ScheduleOutcome.Agrees.class);
    assertThat(
            mismatch(
                    check(
                        notSingle(1, "7", "8"),
                        SETTLEMENT,
                        interest("2027-03-01", "80"),
                        interest("2027-06-01", "80"),
                        interest("2028-06-01", "80"),
                        redemption("2028-06-01", "1000")))
                .code())
        .isEqualTo(MismatchCode.PAYMENT_DATES);
  }

  /* U-YLD-67: tolerance, month lengths and shifted dates. */

  @ParameterizedTest
  @CsvSource({
    // one rupee on 8% of 100 face
    "100, 9.00, true",
    "100, 9.01, false",
    // four days of 8% on 100000 face: 87.671...
    "100000, 8087.67, true",
    "100000, 8087.68, false",
  })
  void toleratesTheLargerOfOneRupeeAndFourDays(String face, String coupon, boolean agrees) {
    ScheduleOutcome outcome =
        ScheduleCheck.check(
            ANNUAL,
            new BigDecimal(face),
            ScheduleFixtures.payments(
                interest("2026-03-01", coupon),
                interest("2027-03-01", coupon),
                redemption("2027-03-01", face)),
            date(SETTLEMENT));

    assertThat(outcome instanceof ScheduleOutcome.Agrees).isEqualTo(agrees);
  }

  @Test
  void agreesAcrossMonthLengthsAndHolidayShifts() {
    assertThat(
            check(
                terms(12, "12"),
                SETTLEMENT,
                interest("2027-01-31", "10"),
                interest("2027-02-28", "9.21"),
                interest("2027-04-03", "10"),
                interest("2027-04-30", "8.88"),
                redemption("2027-04-30", "1000")))
        .isInstanceOf(ScheduleOutcome.Agrees.class);
  }

  /* U-YLD-70: long final periods. */

  @Test
  void acceptsLongFinalPeriodPaidProRata() {
    assertThat(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2026-03-01", "80"),
                interest("2027-03-01", "80"),
                interest("2028-09-01", "120.55"),
                redemption("2028-09-01", "1000")))
        .isInstanceOf(ScheduleOutcome.Agrees.class);
  }

  @Test
  void addsOffGridCouponsOnlyWhenTheFinalOneIsTheStub() {
    ScheduleOutcome outcome =
        check(
            ANNUAL,
            SETTLEMENT,
            interest("2026-03-01", "80"),
            interest("2027-03-01", "80"),
            redemption("2028-09-01", "1040.33"));

    assertThat(repair(outcome).adjustments())
        .extracting(Adjustment::dueDate, Adjustment::code)
        .containsExactly(tuple(date("2028-03-01"), AdjustmentCode.MISSING_COUPON_ADDED));
    assertThat(
            mismatch(
                    check(
                        ANNUAL,
                        SETTLEMENT,
                        interest("2026-03-01", "80"),
                        interest("2027-03-01", "80"),
                        redemption("2028-09-01", "1055")))
                .code())
        .isEqualTo(MismatchCode.LONG_PERIOD);
  }

  @Test
  void refusesNoCouponAfterLongGap() {
    Mismatch refused =
        mismatch(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2026-03-01", "80"),
                interest("2027-03-01", "80"),
                redemption("2029-03-01", "1000")));

    assertThat(refused.code()).isEqualTo(MismatchCode.LONG_PERIOD);
    assertThat(refused.published()).isNull();
  }

  /* U-YLD-71: coupons near the redemption. */

  @Test
  void takesCouponWithin14DaysAsTheFinalOne() {
    assertThat(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2027-03-01", "80"),
                interest("2028-03-01", "80"),
                redemption("2028-03-15", "1000")))
        .isInstanceOf(ScheduleOutcome.Agrees.class);
    // already ex-interest, and judged all the same
    assertThat(
            check(
                ANNUAL,
                "2028-02-20",
                interest("2027-03-01", "80"),
                interest("2028-03-01", "50"),
                redemption("2028-03-15", "1000")))
        .isInstanceOf(ScheduleOutcome.Mismatched.class);
  }

  @Test
  void judgesTheCouponOnTheRedemptionDateAsTheShortFinalOne() {
    Mismatch refused =
        mismatch(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2027-03-01", "80"),
                interest("2028-03-01", "80"),
                interest("2028-03-11", "2.19"),
                interest("2028-03-21", "50"),
                redemption("2028-03-21", "1000")));

    assertThat(refused.dueDate()).isEqualTo(date("2028-03-11"));
    assertThat(refused.code()).isEqualTo(MismatchCode.PAYMENT_DATES);
  }

  @ParameterizedTest
  @CsvSource({
    // interest in the window before the redemption
    "2028-03-10, 1020",
    // more than one full coupon
    "2027-09-01, 1082",
  })
  void leavesPremiumUnchecked(String lastInterest, String amount) {
    assertThat(
            check(
                ANNUAL, SETTLEMENT, interest(lastInterest, "80"), redemption("2028-03-19", amount)))
        .isInstanceOf(ScheduleOutcome.NotChecked.class);
  }

  @Test
  void readsNoExcessAsCouponWithoutTheRedemptionsFile() {
    CouponTerms unread =
        new CouponTerms(
            1,
            List.of(new BigDecimal("8")),
            true,
            true,
            false,
            false,
            false,
            ScheduleFixtures.FACE);

    assertThat(check(unread, SETTLEMENT, redemption("2028-03-19", "1080")))
        .isInstanceOf(ScheduleOutcome.NotChecked.class);
  }

  /* U-YLD-72: the two proofs of a repair. */

  @ParameterizedTest
  @CsvSource(
      nullValues = "none",
      value = {"none", "2027-03-02", "2026-12-30"})
  void refusesWithoutRecordDateOffsetFrom0To60Days(String record) {
    Mismatch refused =
        mismatch(
            check(
                ANNUAL,
                SETTLEMENT,
                flow("Interest", "2026-03-01", null, "80"),
                flow("Interest", "2027-03-01", record, "80"),
                redemption("2028-03-01", "1000")));

    assertThat(refused.code()).isEqualTo(MismatchCode.NO_RECORD_DATE);
    assertThat(refused.dueDate()).isEqualTo(date("2028-03-01"));
  }

  @Test
  void needsNoRecordDateForCouponOnOrBeforeSettlement() {
    ScheduleOutcome outcome =
        check(
            ANNUAL,
            SETTLEMENT,
            flow("Interest", "2024-03-01", null, "80"),
            flow("Interest", "2025-03-01", null, "80"),
            flow("Interest", "2027-03-01", null, "80"),
            redemption("2027-03-01", "1000"));

    assertThat(repair(outcome).adjustments().getFirst().recordDate()).isNull();
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "none",
      value = {"60", "none"})
  void refusesRepairTheLastFullPeriodCouponDoesNotConfirm(String earlier) {
    Mismatch refused =
        mismatch(
            check(
                ANNUAL,
                "2027-03-10",
                interest("2026-03-01", "80"),
                flow("Interest", "2027-03-01", "2027-02-14", earlier),
                redemption("2028-03-01", "1000")));

    assertThat(refused.code()).isEqualTo(MismatchCode.RATE_NOT_CONFIRMED);
  }

  @Test
  void repairsNothingWithoutStoredCouponRate() {
    CouponTerms unstored =
        new CouponTerms(
            1,
            List.of(new BigDecimal("8")),
            true,
            false,
            false,
            false,
            true,
            ScheduleFixtures.FACE);

    // a final coupon that the same rows prove with a stored rate is refused without one
    Mismatch refused =
        mismatch(
            check(
                unstored,
                SETTLEMENT,
                interest("2027-03-01", "80"),
                interest("2028-03-01", "80"),
                redemption("2029-03-01", "1000")));

    assertThat(refused.code()).isEqualTo(MismatchCode.RATE_NOT_CONFIRMED);
    assertThat(refused.dueDate()).isEqualTo(date("2029-03-01"));
    // a schedule that needs no repair is unaffected
    assertThat(
            check(
                unstored,
                SETTLEMENT,
                interest("2027-03-01", "80"),
                interest("2028-03-01", "80"),
                redemption("2028-03-01", "1000")))
        .isInstanceOf(ScheduleOutcome.Agrees.class);
  }

  @Test
  void neverCountsMissingCouponAsFullWithinTolerance() {
    // on a face of 10 the full coupon of 0.80 is within the one rupee tolerance of nothing
    BigDecimal face = BigDecimal.TEN;
    ScheduleOutcome missingFinal =
        ScheduleCheck.check(
            ANNUAL,
            face,
            ScheduleFixtures.payments(
                interest("2026-03-01", "0.8"),
                interest("2027-03-01", "0.8"),
                redemption("2028-03-01", "10")),
            date(SETTLEMENT));
    ScheduleOutcome longGap =
        ScheduleCheck.check(
            ANNUAL,
            face,
            ScheduleFixtures.payments(
                interest("2026-03-01", "0.8"),
                interest("2027-03-01", "0.8"),
                redemption("2029-03-01", "10")),
            date(SETTLEMENT));

    assertThat(repair(missingFinal).adjustments())
        .extracting(Adjustment::code)
        .containsExactly(AdjustmentCode.FINAL_COUPON_ADDED);
    assertThat(mismatch(longGap).code()).isEqualTo(MismatchCode.LONG_PERIOD);

    // 400 days of interest at 8% on a face of 10 is about 0.88, also within a rupee of nothing
    ScheduleOutcome longFinal =
        ScheduleCheck.check(
            ANNUAL,
            face,
            ScheduleFixtures.payments(
                interest("2026-03-01", "0.8"),
                interest("2027-03-01", "0.8"),
                redemption("2028-04-04", "10")),
            date(SETTLEMENT));
    assertThat(mismatch(longFinal).code()).isEqualTo(MismatchCode.LONG_PERIOD);
  }

  @ParameterizedTest
  @CsvSource({"1070.4, false", "1080, true"})
  void boundsAnExcessByFullCouponOfTheLargestRate(String amount, boolean premium) {
    ScheduleOutcome outcome =
        check(
            notSingle(1, "0.5", "7.04"),
            SETTLEMENT,
            interest("2026-03-01", "70.4"),
            interest("2027-03-01", "70.4"),
            redemption("2028-03-01", amount));

    assertThat(outcome instanceof ScheduleOutcome.NotChecked).isEqualTo(premium);
  }

  @Test
  void expectsNoCouponOutsideAmountMismatches() {
    Mismatch dates =
        mismatch(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2027-03-01", "80"),
                interest("2027-06-01", "80"),
                interest("2028-06-01", "80"),
                redemption("2028-06-01", "1000")));
    Mismatch gap =
        mismatch(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2026-03-01", "80"),
                interest("2027-03-01", "80"),
                redemption("2029-03-01", "1000")));

    assertThat(dates.expected()).isNull();
    assertThat(gap.expected()).isNull();
  }

  @Test
  void countsZeroInterestBeforeRedemptionAsDueButNotAsCouponDate() {
    assertThat(
            check(
                ANNUAL,
                SETTLEMENT,
                interest("2027-03-01", "80"),
                interest("2028-03-10", "0"),
                redemption("2028-03-19", "1003.95")))
        .isInstanceOf(ScheduleOutcome.NotChecked.class);
    // without an excess the final coupon is still missing on the redemption date
    assertThat(
            repair(
                    check(
                        ANNUAL,
                        SETTLEMENT,
                        interest("2026-03-01", "80"),
                        interest("2027-03-01", "80"),
                        interest("2028-02-20", "0"),
                        redemption("2028-03-01", "1000")))
                .adjustments())
        .extracting(Adjustment::dueDate)
        .containsExactly(date("2028-03-01"));
  }

  private static List<StoredCashFlow> payments(ScheduleOutcome outcome) {
    return ((ScheduleOutcome.Repaired) outcome).payments();
  }
}
