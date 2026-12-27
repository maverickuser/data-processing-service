package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.FACE;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.redemption;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.terms;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** U-YLD-90 to U-YLD-92: rules N1 and N2 of LLD section 30.2 on synthetic schedules. */
class DerivedRepaymentTest {

  private static final LocalDate SETTLEMENT = date("2026-12-01");

  /** Two full annual coupons of 9.50 percent on a face value of 1000. */
  private static final StoredCashFlow PAST = interest("2026-06-30", "95");

  private static final StoredCashFlow FIRST = interest("2027-06-30", "95");
  private static final StoredCashFlow LAST = interest("2028-06-30", "95");

  private static Optional<DerivedRepayment.Repayment> derive(
      String redemptionDate, StoredCashFlow... flows) {
    return DerivedRepayment.derive(
        List.of(flows),
        FACE,
        terms(1, "9.5"),
        date(redemptionDate),
        date("2025-06-30"),
        SETTLEMENT);
  }

  private static DerivedRepayment.Repayment repaid(
      String date,
      DerivedRepayment.Code code,
      @Nullable String published,
      @Nullable String finalCoupon) {
    return new DerivedRepayment.Repayment(
        date(date), code, FACE, number(published), number(finalCoupon));
  }

  private static @Nullable BigDecimal number(@Nullable String text) {
    return text == null ? null : new BigDecimal(text);
  }

  @Test
  void withoutRepaymentRowTheFaceValueIsRepaidOnTheLastInterestDate() {
    assertThat(derive("2028-06-30", PAST, FIRST, LAST))
        .contains(repaid("2028-06-30", DerivedRepayment.Code.PRINCIPAL_AT_MATURITY, null, null));
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "none",
      value = {"none", "95", "999", "1000", "1001"})
  void theRowOnTheLastDateMayBeBlankTheCouponOrTheFaceValue(@Nullable String amount) {
    assertThat(derive("2028-06-30", PAST, FIRST, LAST, redemption("2028-06-30", amount)))
        .contains(repaid("2028-06-30", DerivedRepayment.Code.PRINCIPAL_AT_MATURITY, amount, null));
  }

  @ParameterizedTest
  @ValueSource(strings = {"94.99", "95.26", "500", "998.99", "1001.01", "1095"})
  void anotherPublishedAmountDeclines(String amount) {
    assertThat(derive("2028-06-30", PAST, FIRST, LAST, redemption("2028-06-30", amount))).isEmpty();
  }

  @Test
  void theBlankRowAfterTheLastInterestSetsTheDateAndAddsNoCoupon() {
    assertThat(derive("2028-07-04", PAST, FIRST, LAST, redemption("2028-07-12", null)))
        .contains(repaid("2028-07-12", DerivedRepayment.Code.PRINCIPAL_AT_MATURITY, null, null));
  }

  @Test
  void theBlankRowMoreThanSixteenDaysAfterTheLastInterestDeclines() {
    assertThat(derive("2028-07-04", PAST, FIRST, LAST, redemption("2028-07-16", null))).isPresent();
    assertThat(derive("2028-07-04", PAST, FIRST, LAST, redemption("2028-07-17", null))).isEmpty();
  }

  @Test
  void theStubCouponMoreThanSixteenDaysAfterTheLastInterestStillDerives() {
    // 1000 x 9.5% x 62/365 = 16.14
    assertThat(derive("2028-08-31", PAST, FIRST, LAST, redemption("2028-08-31", "16.14")))
        .contains(
            repaid("2028-08-31", DerivedRepayment.Code.PRINCIPAL_AT_MATURITY, "16.14", "16.14"));
  }

  @Test
  void theStubCouponOnTheRepaymentRowIsTheFinalCoupon() {
    // 1000 x 9.5% x 12/365 = 3.12
    assertThat(derive("2028-07-12", PAST, FIRST, LAST, redemption("2028-07-12", "3.12")))
        .contains(
            repaid("2028-07-12", DerivedRepayment.Code.PRINCIPAL_AT_MATURITY, "3.12", "3.12"));
  }

  @ParameterizedTest
  @CsvSource({"2028-07-12,3.50", "2028-07-12,1000", "2028-07-12,1003.12"})
  void theLaterRowThatIsNotTheStubCouponDeclines(String due, String amount) {
    assertThat(derive("2028-07-12", PAST, FIRST, LAST, redemption(due, amount))).isEmpty();
  }

  @Test
  void withNoLaterCouponTheLastInterestIsWithinFourDaysOfTheRedemptionDate() {
    assertThat(derive("2028-07-04", PAST, FIRST, LAST)).isPresent();
    assertThat(derive("2028-06-26", PAST, FIRST, LAST)).isPresent();
    assertThat(derive("2028-07-05", PAST, FIRST, LAST)).isEmpty();
    assertThat(derive("2028-06-25", PAST, FIRST, LAST)).isEmpty();
    assertThat(derive("2028-07-05", PAST, FIRST, LAST, redemption("2028-06-30", null))).isEmpty();
    assertThat(derive("2028-07-05", PAST, FIRST, LAST, redemption("2028-07-05", null))).isEmpty();
  }

  @Test
  void theStubCouponIsWithinSixteenDaysOfTheRedemptionDate() {
    // 1000 x 9.5% x 12/365 = 3.12
    StoredCashFlow stub = redemption("2028-07-12", "3.12");
    assertThat(derive("2028-07-28", PAST, FIRST, LAST, stub)).isPresent();
    assertThat(derive("2028-07-29", PAST, FIRST, LAST, stub)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "none",
      value = {"2028-07-04,none", "2028-07-12,3.12"})
  void principalInsideAnInterestBeforeTheFinalDateDeclines(String due, @Nullable String amount) {
    StoredCashFlow last = interest("2028-06-30", "1095");
    assertThat(derive(due, PAST, FIRST, last, redemption(due, amount))).isEmpty();
  }

  @Test
  void theRedemptionAlreadyDueDeclines() {
    assertThat(derive("2028-06-30", redemption("2026-06-30", null), PAST, FIRST, LAST)).isEmpty();
    assertThat(derive("2028-06-30", redemption("2026-12-01", "1000"), PAST, FIRST, LAST)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"50,0.0502,true", "49,0.0495,false", "95,0.0951,true", "95.00,0.0954,true"})
  void onlyWholeAmountsOfFiftyRupeesAreReadAsRounded(String amount, String rate, boolean fits) {
    assertThat(
            DerivedRepayment.derive(
                    List.of(interest("2027-06-30", amount)),
                    FACE,
                    terms(1, new BigDecimal(rate).movePointRight(2).toPlainString()),
                    date("2027-06-30"),
                    date("2026-06-30"),
                    SETTLEMENT)
                .isPresent())
        .isEqualTo(fits);
  }

  @Test
  void theRowBeforeTheLastInterestOrSecondRowDeclines() {
    assertThat(derive("2028-06-30", PAST, FIRST, redemption("2028-06-20", null), LAST)).isEmpty();
    assertThat(
            derive(
                "2028-06-30",
                PAST,
                FIRST,
                LAST,
                redemption("2028-06-30", null),
                redemption("2028-07-10", null)))
        .isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"96", "47.50", "1095.03", "1000", "595"})
  void theCouponThatDoesNotFitDeclines(String amount) {
    assertThat(derive("2028-06-30", PAST, FIRST, interest("2028-06-30", amount))).isEmpty();
  }

  @Test
  void theMissingPeriodDeclines() {
    assertThat(derive("2029-06-30", PAST, FIRST, interest("2029-06-30", "190"))).isEmpty();
    assertThat(derive("2029-06-30", PAST, FIRST, interest("2029-06-30", "95"))).isEmpty();
  }

  @Test
  void interestWithoutAnAmountOrStartDeclines() {
    assertThat(derive("2028-06-30", PAST, FIRST, flow("Interest", "2028-06-30", null, null)))
        .isEmpty();
    assertThat(derive("2028-06-30", PAST, FIRST, interest("2028-06-30", "0"))).isEmpty();
    assertThat(derive("2026-06-30", PAST)).isEmpty();
    assertThat(
            DerivedRepayment.derive(
                List.of(FIRST), FACE, terms(1, "9.5"), date("2027-06-30"), null, SETTLEMENT))
        .isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "none",
      value = {"1095,none", "1095.02,1000"})
  void theFinalInterestMayHoldTheFaceValueAndItsCoupon(String interest, @Nullable String row) {
    StoredCashFlow last = interest("2028-06-30", interest);
    assertThat(derive("2028-06-30", PAST, FIRST, last, redemption("2028-06-30", row)))
        .contains(repaid("2028-06-30", DerivedRepayment.Code.PRINCIPAL_IN_INTEREST, row, null));
  }

  @Test
  void principalInsideTheInterestAllowsNoCouponOnTheRow() {
    assertThat(
            derive(
                "2028-06-30",
                PAST,
                FIRST,
                interest("2028-06-30", "1095"),
                redemption("2028-06-30", "1095")))
        .isEmpty();
  }

  @Test
  void principalInsideAnEarlierInterestDeclines() {
    assertThat(derive("2028-06-30", PAST, interest("2027-06-30", "1095"), LAST)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    // days/365 over a period with 29 February, days/366, and one frequency-th of a year
    "1,95.26",
    "1,95",
    "1,95.00"
  })
  void theCouponFitsAnyOfTheDayFractions(int frequency, String amount) {
    assertThat(derive("2028-06-30", PAST, FIRST, interest("2028-06-30", amount))).isPresent();
  }

  @Test
  void theSplitYearFractionFits() {
    // 2027-07-01..2028-06-30: 184 days of 365 and 182 of 366 on 1000 at 9.5% = 95.13
    assertThat(derive("2028-06-30", PAST, FIRST, interest("2028-06-30", "95.13"))).isPresent();
  }
}
