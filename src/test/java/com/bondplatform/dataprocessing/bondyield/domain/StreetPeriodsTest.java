package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.bondplatform.dataprocessing.bondyield.domain.YieldCashFlows.CashFlow;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Test case U-YLD-05, the periods: {@code B(x, d)}, the stubs, the off-cycle cash flows, the
 * frequency classes and the cases where a start is missing (LLD section 24.5). The golden fixtures
 * are in {@link StreetYieldGoldenTest}.
 */
class StreetPeriodsTest {
  private static final LocalDate SETTLEMENT = LocalDate.of(2026, 10, 2);
  private static final BigDecimal TOLERANCE = new BigDecimal("1E-20");
  private static final MathContext TEN = new MathContext(10);

  private static LocalDate date(String iso) {
    return LocalDate.parse(iso);
  }

  private static YieldCashFlows flows(boolean cumulative, List<String> coupons, String... dues) {
    List<CashFlow> cashFlows =
        java.util.Arrays.stream(dues).map(due -> new CashFlow(date(due), BigDecimal.TEN)).toList();
    return new YieldCashFlows(
        null,
        cashFlows,
        coupons.stream().map(StreetPeriodsTest::date).toList(),
        cumulative,
        BigDecimal.ZERO);
  }

  private static Optional<StreetPeriods> of(
      YieldCashFlows flows, @Nullable String allotment, @Nullable String redemption) {
    return StreetPeriods.of(
        flows,
        SETTLEMENT,
        allotment == null ? null : date(allotment),
        redemption == null ? null : date(redemption));
  }

  private static BigDecimal ratio(int days, int over) {
    return BigDecimal.valueOf(days).divide(BigDecimal.valueOf(over), DecimalMath.FUNCTION_CONTEXT);
  }

  @Test
  void countsWholeNotionalPeriodsBackPlusTheShareOfTheOneContainingTheStart() {
    // 2 Oct 2026 to 15 Jan 2027, quarterly: 15 Oct to 15 Jan is one whole period, then 13 of 92
    // days
    assertThat(StreetPeriods.isma(SETTLEMENT, date("2027-01-15"), 3))
        .isEqualByComparingTo(BigDecimal.ONE.add(ratio(13, 92)));
  }

  @Test
  void startOnNotionalDateIsWholeNumber() {
    assertThat(StreetPeriods.isma(date("2026-07-15"), date("2027-01-15"), 3))
        .isEqualByComparingTo("2");
  }

  @Test
  void clipsToTheEndOfTheMonth() {
    // monthly from 10 Feb to 31 Mar: 28 Feb is after 10 Feb, 31 Jan is not
    assertThat(StreetPeriods.isma(date("2026-02-10"), date("2026-03-31"), 1))
        .isEqualByComparingTo(BigDecimal.ONE.add(ratio(18, 28)));
  }

  @Test
  void thirtyYearSpanCountsEveryPeriod() {
    assertThat(StreetPeriods.isma(SETTLEMENT, date("2056-10-02"), 12)).isEqualByComparingTo("30");
    assertThat(StreetPeriods.isma(SETTLEMENT, date("2056-10-02"), 1)).isEqualByComparingTo("360");
  }

  @Test
  void regularFirstPeriodIsTheShareOfItsOwnDays() {
    YieldCashFlows regular =
        flows(false, List.of("2026-07-15", "2027-01-15", "2027-07-15"), "2027-01-15", "2027-07-15");

    StreetPeriods periods = of(regular, null, "2027-07-15").orElseThrow();

    assertThat(periods.compounding()).isEqualTo(StreetCompounding.HALF_YEARLY);
    assertThat(periods.periods().get(0)).isEqualByComparingTo(ratio(105, 184));
    assertThat(periods.periods().get(1)).isEqualByComparingTo(BigDecimal.ONE.add(ratio(105, 184)));
  }

  @Test
  void anExInterestCouponStillCountsItsPeriod() {
    // the coupon due 15 Jan 2027 is the seller's, so the first cash flow is a period further
    YieldCashFlows exInterest =
        flows(false, List.of("2026-07-15", "2027-01-15", "2027-07-15"), "2027-07-15");

    StreetPeriods periods = of(exInterest, null, "2027-07-15").orElseThrow();

    assertThat(periods.periods().get(0)).isEqualByComparingTo(BigDecimal.ONE.add(ratio(105, 184)));
  }

  @Test
  void firstPeriodOffTheCycleIsCountedBackFromItsEnd() {
    YieldCashFlows longFirst =
        flows(
            false,
            List.of("2026-12-15", "2027-06-15", "2027-12-15"),
            "2026-12-15",
            "2027-06-15",
            "2027-12-15");

    StreetPeriods periods = of(longFirst, "2026-01-05", "2027-12-15").orElseThrow();

    // 15 Dec 2026 back six months is 15 Jun 2026, before 2 Oct: no whole period, 74 of 183 days
    assertThat(periods.periods().get(0).round(TEN)).isEqualByComparingTo(ratio(74, 183).round(TEN));
    assertThat(periods.periods().get(2).subtract(periods.periods().get(0)))
        .isEqualByComparingTo("2");
  }

  @Test
  void shortFinalStubAddsItsShareOfNotionalPeriod() {
    YieldCashFlows stub =
        flows(
            false,
            List.of("2026-07-31", "2027-01-31", "2027-07-31", "2028-01-31", "2028-04-30"),
            "2027-01-31",
            "2027-07-31",
            "2028-01-31",
            "2028-04-30");

    StreetPeriods periods = of(stub, null, "2028-04-30").orElseThrow();

    BigDecimal beforeStub = periods.periods().get(2);
    // 31 Jan to 30 Apr 2028: 90 of the 183 days of the notional period 30 Oct 2027 to 30 Apr 2028
    assertThat(periods.periods().get(3).subtract(beforeStub)).isEqualByComparingTo(ratio(90, 183));
  }

  @Test
  void cashFlowOffTheCycleTakesItsShareOfTheCouponPeriod() {
    YieldCashFlows partial =
        flows(
            false,
            List.of("2026-07-15", "2027-01-15", "2027-07-15", "2028-01-15"),
            "2026-12-01",
            "2027-01-15",
            "2027-09-01",
            "2028-01-15");

    StreetPeriods periods = of(partial, "2026-01-15", "2028-01-15").orElseThrow();

    BigDecimal first = periods.periods().get(1);
    assertThat(periods.periods().get(0)).isEqualByComparingTo(first.subtract(ratio(45, 184)));
    // 1 Sep 2027 lies between the coupon dates 15 Jul 2027 and 15 Jan 2028
    assertThat(periods.periods().get(2).subtract(first).subtract(BigDecimal.ONE))
        .isEqualByComparingTo(ratio(48, 184));
    assertThat(periods.periods().get(3).subtract(first)).isEqualByComparingTo("2");
  }

  @Test
  void cashFlowAfterTheLastCouponDateAddsTheIsmaCountFromIt() {
    YieldCashFlows after =
        flows(
            false,
            List.of("2026-07-15", "2027-01-15", "2027-07-15"),
            "2027-01-15",
            "2027-07-15",
            "2027-10-15");

    StreetPeriods periods = of(after, null, "2027-10-15").orElseThrow();

    assertThat(periods.periods().get(2).subtract(periods.periods().get(1)))
        .isEqualByComparingTo(ratio(92, 183));
  }

  @Test
  void withoutAnyStartTheFirstPeriodIsCountedBackAndEarlierCashFlowsToo() {
    YieldCashFlows noStart =
        flows(
            false,
            List.of("2026-11-15", "2027-02-15", "2027-05-15"),
            "2026-11-01",
            "2026-11-15",
            "2027-02-15",
            "2027-05-15");

    StreetPeriods periods = of(noStart, null, "2027-05-15").orElseThrow();

    assertThat(periods.compounding()).isEqualTo(StreetCompounding.QUARTERLY);
    assertThat(periods.periods().get(1)).isEqualByComparingTo(ratio(44, 92));
    assertThat(periods.periods().get(0)).isEqualByComparingTo(ratio(30, 92));
  }

  @Test
  void shareThatWouldNotBePositiveFallsBackToTheIsmaCount() {
    // a short first period 25 Sep to 30 Nov (66 days): 58/66 of it would exceed the 59/92 to
    // settlement
    YieldCashFlows shortFirst =
        flows(
            false,
            List.of("2026-09-25", "2026-11-30", "2027-02-28", "2027-05-31"),
            "2026-10-03",
            "2026-11-30",
            "2027-02-28",
            "2027-05-31");

    StreetPeriods periods = of(shortFirst, null, "2027-05-31").orElseThrow();

    assertThat(periods.periods().get(0))
        .isEqualByComparingTo(ratio(59, 92).subtract(ratio(58, 92)));
    assertThat(periods.periods().get(0)).isPositive();
  }

  @Test
  void noCouponDateAfterSettlementCountsFromSettlement() {
    // a matured-looking schedule: three quarterly dates, all before settlement, one flow after
    YieldCashFlows none =
        flows(false, List.of("2026-03-01", "2026-06-01", "2026-09-01"), "2026-12-01");

    StreetPeriods periods = of(none, null, "2026-09-01").orElseThrow();

    assertThat(periods.periods().get(0)).isEqualByComparingTo(ratio(60, 91));
  }

  @Test
  void cumulativeBondCompoundsYearlyByAnniversaries() {
    YieldCashFlows zero = flows(true, List.of(), "2029-08-20");

    StreetPeriods periods = of(zero, null, "2029-08-20").orElseThrow();

    assertThat(periods.compounding()).isEqualTo(StreetCompounding.YEARLY);
    // 20 Aug 2026 is before settlement and 20 Aug 2027 is after: 2 whole years, then 43 of 365 days
    assertThat(periods.periods().get(0))
        .isEqualByComparingTo(BigDecimal.valueOf(2).add(ratio(322, 365)));
  }

  @Test
  void singleInterestDateOnTheRedemptionDateIsPaidAtMaturityEvenWithPartialRedemptions() {
    YieldCashFlows atMaturity = flows(false, List.of("2028-03-31"), "2027-03-31", "2028-03-31");

    StreetPeriods periods = of(atMaturity, null, "2028-03-31").orElseThrow();

    assertThat(periods.compounding()).isEqualTo(StreetCompounding.YEARLY);
    assertThat(periods.periods().get(1).subtract(periods.periods().get(0)))
        .isEqualByComparingTo("1");
  }

  @Test
  void atMaturityFrequencyCountsTwelveMonthPeriodsFromSettlementIgnoringTheAllotmentDate() {
    // Allotted about a year before maturity, one interest date on the redemption date, and a final
    // payment a few days after it: not cumulative, so the AT_MATURITY frequency applies
    YieldCashFlows atMaturity = flows(false, List.of("2026-10-15"), "2026-10-20");

    StreetPeriods periods = of(atMaturity, "2025-12-01", "2026-10-15").orElseThrow();

    assertThat(periods.compounding()).isEqualTo(StreetCompounding.YEARLY);
    // B(2 Oct 2026, 20 Oct 2026) with 12-month periods: 18 of the 365 days from 20 Oct 2025
    assertThat(periods.periods().get(0)).isEqualByComparingTo(ratio(18, 365));
  }

  @Test
  void atMaturityFrequencyCountsPaymentBeforeTheSingleInterestDateFromSettlement() {
    // The coupon path would place 10 Oct from the allotment date; AT_MATURITY counts B(S, d)
    YieldCashFlows atMaturity = flows(false, List.of("2026-10-15"), "2026-10-10", "2026-10-20");

    StreetPeriods periods = of(atMaturity, "2025-12-01", "2026-10-15").orElseThrow();

    assertThat(periods.compounding()).isEqualTo(StreetCompounding.YEARLY);
    assertThat(periods.periods().get(0)).isEqualByComparingTo(ratio(8, 365));
    assertThat(periods.periods().get(1)).isEqualByComparingTo(ratio(18, 365));
  }

  @Test
  void interestDatesThatFitNoFrequencyGiveNoStreetYield() {
    YieldCashFlows irregular =
        flows(false, List.of("2026-12-01", "2027-01-20", "2027-09-05"), "2027-09-05");

    assertThat(of(irregular, null, "2027-09-05")).isEmpty();
  }

  @Test
  void singleInterestDateOffTheRedemptionDateGivesNoStreetYield() {
    YieldCashFlows single = flows(false, List.of("2027-01-15"), "2027-01-15", "2028-01-15");

    assertThat(of(single, null, "2028-01-15")).isEmpty();
  }

  @Test
  void noCashFlowsIsRejected() {
    YieldCashFlows empty = new YieldCashFlows(null, List.of(), List.of(), false, BigDecimal.ZERO);

    assertThatThrownBy(() -> of(empty, null, null)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void compoundingFollowsTheFrequencyClass() {
    assertThat(StreetCompounding.MONTHLY.perYear()).isEqualTo(12);
    assertThat(StreetCompounding.QUARTERLY.months()).isEqualTo(3);
    assertThat(StreetCompounding.HALF_YEARLY.months()).isEqualTo(6);
    assertThat(StreetCompounding.YEARLY.months()).isEqualTo(12);
  }

  /** Half-yearly, with a 92-day stub (92/183 period) between 5 Jul and 5 Oct 2027, the last gap. */
  private static final List<String> STUB_COUPONS =
      List.of("2026-07-05", "2027-01-05", "2027-07-05", "2027-10-05");

  private static StreetPeriods stubbed(String... dues) {
    return StreetPeriods.of(
            flows(false, STUB_COUPONS, dues),
            date("2026-10-19"),
            date("2026-04-19"),
            date("2027-10-05"))
        .orElseThrow();
  }

  @Test
  void lateOffCycleCashFlowInShortStubStaysInsideTheStub() {
    // 20 Sep 2027 is 77 of the stub's 92 days; the stub is about 0.5 period, so the share of the
    // gap
    // (0.837) alone would put it past 5 Oct 2027 and the periods would stop ascending
    StreetPeriods periods = stubbed("2027-07-05", "2027-09-20", "2027-10-05");

    BigDecimal july = periods.periods().get(0);
    BigDecimal september = periods.periods().get(1);
    BigDecimal october = periods.periods().get(2);
    assertThat(periods.compounding()).isEqualTo(StreetCompounding.HALF_YEARLY);
    assertThat(october.subtract(july)).isEqualByComparingTo(ratio(92, 183));
    assertThat(september)
        .isCloseTo(july.add(ratio(77, 92).multiply(october.subtract(july))), within(TOLERANCE));
  }

  @Test
  void everyCashFlowOfAnOvershootingStubIsScaledNotOnlyTheLateOne() {
    // Both off-cycle flows of the stub keep their order: 12 and 77 days into 92
    StreetPeriods periods = stubbed("2027-07-05", "2027-07-17", "2027-09-20", "2027-10-05");

    assertThat(periods.periods()).isSorted();
    assertThat(periods.periods().get(1).subtract(periods.periods().get(0)))
        .isCloseTo(ratio(12, 92).multiply(ratio(92, 183)), within(TOLERANCE));
  }

  @Test
  void earlyOffCycleCashFlowInShortStubKeepsTheShareOfTheGap() {
    // 15 Jul 2027 is 10 of the 92 days: 0.109 stays under the stub's 0.503, so nothing changes
    StreetPeriods periods = stubbed("2027-07-05", "2027-07-15", "2027-10-05");

    assertThat(periods.periods().get(1))
        .isEqualByComparingTo(periods.periods().get(0).add(ratio(10, 92)));
  }
}
