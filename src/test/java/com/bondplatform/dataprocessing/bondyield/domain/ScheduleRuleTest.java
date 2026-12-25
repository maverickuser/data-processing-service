package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.FACE;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.redemption;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.terms;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.AdjustmentCode;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.MismatchCode;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** U-YLD-61 to U-YLD-63, U-YLD-68 and U-YLD-73: the schedule check inside the calculation. */
class ScheduleRuleTest {

  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  /** {@code INE906B07DF8}'s last rows: the final coupon from 15 Mar 2028 is not listed. */
  private static final List<StoredCashFlow> NHAI =
      List.of(
          flow("Interest", "2026-03-15", "2026-02-28", "87.5"),
          flow("Interest", "2027-03-15", "2027-02-28", "87.5"),
          flow("Interest", "2028-03-15", "2028-02-29", "87.5"),
          flow("Full Redemption", "2029-02-05", "2029-01-21", "1000.0"));

  /** {@code INE020B07GX4}'s last rows: a full year's coupon for the last 18 days. */
  private static final List<StoredCashFlow> REC =
      List.of(
          flow("Interest", "2025-12-01", "2025-11-17", "73.8"),
          flow("Interest", "2026-12-01", "2026-11-16", "73.8"),
          flow("Interest", "2027-12-01", "2027-11-16", "73.8"),
          flow("Full Redemption", "2027-12-19", "2027-12-03", "1073.8"));

  @Test
  void addsTheMissingFinalCoupon() {
    YieldCashFlows built = build(NHAI, terms(1, "8.75"), "2026-12-17");

    assertThat(built.reason()).isNull();
    assertThat(built.cashFlows().getLast().amount()).isEqualByComparingTo("1078.39");
    assertThat(Objects.requireNonNull(built.scheduleRepair()).adjustments())
        .singleElement()
        .satisfies(
            added -> {
              assertThat(added.code()).isEqualTo(AdjustmentCode.FINAL_COUPON_ADDED);
              assertThat(added.coupon()).isEqualByComparingTo("78.39");
              assertThat(added.recordDate()).isEqualTo(date("2029-01-21"));
            });
  }

  @Test
  void leavesAnAddedCouponOutOfTheCashFlowsFromItsRecordDate() {
    YieldCashFlows built = build(NHAI, terms(1, "8.75"), "2029-01-22");

    // The redemption and the coupon added with its record date are both ex-interest.
    assertThat(built.reason()).isEqualTo(YieldReason.MATURED);
  }

  @Test
  void proratesTheShortFinalPeriod() {
    YieldCashFlows built = build(REC, terms(1, "7.38"), "2026-12-17");

    assertThat(built.cashFlows().getLast().amount()).isEqualByComparingTo("1003.63");
  }

  @Test
  void refusesAllThreeFiguresForMismatch() {
    List<StoredCashFlow> wrong =
        List.of(
            interest("2026-03-01", "80"),
            interest("2027-03-01", "80"),
            interest("2028-03-01", "50"),
            redemption("2028-03-01", "1000"));

    BondYieldRecord record = record(wrong, terms(1, "8"), "2026-12-17");

    assertThat(record.xirr().reason()).isEqualTo(YieldReason.SCHEDULE_DIFFERS_FROM_TERMS);
    assertThat(record.streetYield().reason()).isEqualTo(YieldReason.SCHEDULE_DIFFERS_FROM_TERMS);
    assertThat(record.vwapYield().reason()).isEqualTo(YieldReason.SCHEDULE_DIFFERS_FROM_TERMS);
    assertThat(record.accruedInterest()).isNull();
    assertThat(Objects.requireNonNull(record.scheduleRepair()).mismatch())
        .extracting(ScheduleRepair.Mismatch::code)
        .isEqualTo(MismatchCode.COUPON_AMOUNT);
    assertThat(record.finalRedemptionDate()).isNull();
  }

  @Test
  void leavesExcludedBondsAsPublished() {
    List<CouponTerms> excluded = new ArrayList<>();
    excluded.add(null);
    excluded.add(of(true, false, true)); // perpetual or STRPP
    excluded.add(of(false, true, true)); // stored premium text
    excluded.add(of(false, false, false)); // an excess without the redemptions file
    for (CouponTerms terms : excluded) {
      assertUnchanged(REC, terms);
    }
    // another kind of kept payment, a stored partial redemption, a moved payment
    assertUnchanged(with(NHAI, flow("Call Option", "2027-06-01", null, "1")), terms(1, "8.75"));
    assertUnchanged(
        with(NHAI, flow("Partial Redemption", "2020-06-01", null, "1")), terms(1, "8.75"));
    assertUnchanged(with(NHAI, interest("2027-03-18", "87.5")), terms(1, "8.75"));
    // an excess with interest due near the redemption, and a redemption below the face value
    assertUnchanged(with(REC, interest("2027-12-10", "1")), terms(1, "7.38"));
    assertUnchanged(
        List.of(interest("2027-03-01", "80"), redemption("2028-03-01", "990")), terms(1, "8"));
  }

  private void assertUnchanged(List<StoredCashFlow> flows, @Nullable CouponTerms terms) {
    YieldCashFlows withTerms = build(flows, terms, "2026-12-17");
    assertThat(withTerms).isEqualTo(build(flows, null, "2026-12-17"));
    assertThat(withTerms.scheduleRepair()).isNull();
  }

  @Test
  void leavesAnExistingReasonAndAnOtherFaceValue() {
    List<StoredCashFlow> noRedemption = List.of(interest("2027-03-01", "80"));
    assertUnchanged(noRedemption, terms(1, "8"));
    YieldCashFlows otherFace =
        YieldCashFlows.build(
            inputs(NHAI, terms(1, "8.75")),
            prices("2026-12-17", "1137", "999"),
            SettlementDate.of(date("2026-12-17")));
    assertThat(otherFace.scheduleRepair()).isNull();
  }

  /** A missing coupon that fell before settlement is a coupon date for accrual, not a cash flow. */
  @Test
  void countsAnAddedPastCouponInAccrualAndStreetPeriods() {
    List<StoredCashFlow> gap =
        List.of(
            interest("2025-03-01", "80"),
            interest("2027-03-01", "80"),
            interest("2028-03-01", "80"),
            redemption("2028-03-01", "1000"));

    YieldCashFlows built = build(gap, terms(1, "8"), "2026-12-17");

    assertThat(built.couponDates()).contains(date("2026-03-01"));
    assertThat(built.cashFlows())
        .extracting(YieldCashFlows.CashFlow::dueDate)
        .containsExactly(date("2027-03-01"), date("2028-03-01"));
    // 292 of the 365 days from the added 1 Mar 2026 to 1 Mar 2027, not from 2025.
    assertThat(built.accrued()).isEqualByComparingTo("64.00");
    AccrualTimeline timeline = AccrualTimeline.of(inputs(gap, terms(1, "8")));
    LocalDate settlement = SettlementDate.of(date("2026-12-17"));
    assertThat(timeline.accruedAt(settlement, FACE)).contains(built.accrued());
    assertThat(timeline.periodOf(settlement, FACE)).contains(date("2027-03-01"));
    assertThat(
            StreetPeriods.of(built, settlement, null, date("2028-03-01")).orElseThrow().periods())
        .first()
        .satisfies(period -> assertThat(period).isLessThan(BigDecimal.ONE));
  }

  @Test
  void allFiguresUseTheRepairedPayments() {
    BondYieldRecord repaired = record(NHAI, terms(1, "8.75"), "2026-12-17");
    BondYieldRecord published = record(NHAI, null, "2026-12-17");

    assertThat(repaired.xirr().value())
        .isGreaterThan(Objects.requireNonNull(published.xirr().value()));
    assertThat(repaired.streetYield().value())
        .isGreaterThan(Objects.requireNonNull(published.streetYield().value()));
    assertThat(repaired.vwapYield().value())
        .isGreaterThan(Objects.requireNonNull(published.vwapYield().value()));
    assertThat(repaired.finalRedemptionDate()).isEqualTo(date("2029-02-05"));
  }

  /** The decider's run reuse splits at added dates, so it reads each day as the calculator does. */
  @Test
  void repairedAccrualAndRefusedDaysReachThePriceBasis() {
    List<StoredCashFlow> gap =
        List.of(
            interest("2025-03-01", "80"),
            interest("2027-03-01", "80"),
            interest("2028-03-01", "80"),
            redemption("2028-03-01", "1000"));
    YieldInputs repaired = inputs(gap, terms(1, "8"));
    List<BasisEvidenceDay> days =
        List.of(day("2026-02-20"), day("2026-02-26"), day("2026-03-05"), day("2026-12-17"));

    AccrualTimeline timeline = AccrualTimeline.of(repaired);
    assertThat(PriceBasisDecider.assess(timeline, days))
        .allSatisfy(
            assessed ->
                assertThat(timeline.accruedAt(assessed.settlement(), FACE))
                    .contains(Objects.requireNonNull(assessed.accrued())));
    assertThat(PriceBasisDecider.assess(AccrualTimeline.of(inputs(gap, null)), days).getLast())
        .extracting(PriceBasisDecider.Assessed::accrued)
        .isNotEqualTo(PriceBasisDecider.assess(timeline, days).getLast().accrued());
    YieldInputs mismatched =
        inputs(
            List.of(
                interest("2025-03-01", "80"),
                interest("2026-03-01", "80"),
                interest("2027-03-01", "50"),
                redemption("2028-03-01", "1000")),
            terms(1, "8"));
    List<BasisEvidenceDay> after = List.of(day("2026-03-05"), day("2026-12-17"));
    assertThat(PriceBasisDecider.assess(AccrualTimeline.of(mismatched), after))
        .noneMatch(PriceBasisDecider.Assessed::builds);
    PriceBasisDecision refused = new PriceBasisDecider(calculator).decide(mismatched, after);
    assertThat(refused.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(refused.source()).isEqualTo(PriceBasisSource.DEFAULT);
  }

  /** Until the date a payment moved from passes, the bond is not checked (28.2, condition 6). */
  @Test
  void runReuseSplitsWhereMovedPaymentWasDue() {
    List<StoredCashFlow> flows =
        List.of(
            interest("2025-03-01", "80"),
            recordedAt(interest("2026-06-10", "80"), "2026-01-01T00:00:00Z"),
            recordedAt(interest("2026-06-01", "0"), "2026-02-01T00:00:00Z"),
            interest("2027-03-01", "80"),
            interest("2028-03-01", "80"),
            redemption("2028-03-01", "1000"));
    AccrualTimeline timeline = AccrualTimeline.of(inputs(flows, terms(1, "8")));
    List<BasisEvidenceDay> days =
        date("2026-05-20").datesUntil(date("2026-06-25")).map(d -> day(d.toString())).toList();

    List<PriceBasisDecider.Assessed> assessed = PriceBasisDecider.assess(timeline, days);

    assertThat(assessed)
        .allSatisfy(
            one -> {
              assertThat(one.builds()).isEqualTo(timeline.buildsAt(one.settlement(), FACE));
              assertThat(Optional.ofNullable(one.accrued()))
                  .isEqualTo(timeline.accruedAt(one.settlement(), FACE));
            });
    // Repaired only once 10 Jun has passed: the accrual then starts at the added 1 Mar 2026.
    assertThat(assessed.getLast().accrued())
        .isLessThan(Objects.requireNonNull(assessed.getFirst().accrued()));
  }

  /** The confirming coupon being ex-interest does not hide the gap before it, or its own amount. */
  @Test
  void judgesExInterestCoupons() {
    YieldCashFlows repaired =
        build(
            List.of(
                interest("2025-03-01", "80"),
                interest("2027-03-01", "80"),
                interest("2028-03-01", "80"),
                redemption("2028-03-01", "1000")),
            terms(1, "8"),
            "2027-02-19");
    assertThat(repaired.couponDates()).contains(date("2026-03-01"));
    assertThat(repaired.cashFlows())
        .extracting(YieldCashFlows.CashFlow::dueDate)
        .containsExactly(date("2028-03-01"));

    YieldCashFlows refused =
        build(
            List.of(
                interest("2026-03-01", "80"),
                interest("2027-03-01", "50"),
                interest("2028-03-01", "80"),
                redemption("2028-03-01", "1000")),
            terms(1, "8"),
            "2027-02-19");
    assertThat(refused.reason()).isEqualTo(YieldReason.SCHEDULE_DIFFERS_FROM_TERMS);
  }

  @Test
  void addedCouponKeepsRecordDateBeforeLaterOne() {
    // The latest offset (1 day) would record the added 1 Mar 2027 coupon after the next one.
    ScheduleOutcome outcome =
        ScheduleFixtures.check(
            terms(12, "12"),
            "2027-01-05",
            flow("Interest", "2027-02-01", "2027-01-20", "10"),
            flow("Interest", "2027-04-01", "2027-02-10", "10"),
            flow("Interest", "2027-05-01", "2027-04-30", "10"),
            redemption("2027-05-01", "1000"));

    assertThat(ScheduleFixtures.repair(outcome).adjustments())
        .singleElement()
        .extracting(ScheduleRepair.Adjustment::recordDate)
        .isEqualTo(date("2027-02-10"));
  }

  private static StoredCashFlow recordedAt(StoredCashFlow flow, String instant) {
    return new StoredCashFlow(
        flow.eventType(),
        flow.dueDate(),
        flow.recordDate(),
        flow.amount(),
        flow.newFaceValue(),
        Instant.parse(instant));
  }

  @Test
  void defectiveTermsFailTheCalculation() {
    CouponTerms defective =
        new CouponTerms(0, List.of(BigDecimal.TEN), true, true, false, false, true, FACE);

    assertThatThrownBy(() -> build(NHAI, defective, "2026-12-17"))
        .isInstanceOf(ArithmeticException.class);
  }

  private static CouponTerms of(boolean perpetual, boolean premium, boolean redemptionsRead) {
    return new CouponTerms(
        1, List.of(new BigDecimal("7.38")), true, true, perpetual, premium, redemptionsRead, FACE);
  }

  private static List<StoredCashFlow> with(List<StoredCashFlow> flows, StoredCashFlow extra) {
    List<StoredCashFlow> all = new ArrayList<>(flows);
    all.add(extra);
    return all;
  }

  private static BasisEvidenceDay day(String date) {
    return new BasisEvidenceDay(
        date(date), new BigDecimal("1000"), FACE, BigInteger.valueOf(100), BigInteger.TEN, null);
  }

  private static YieldInputs inputs(List<StoredCashFlow> flows, @Nullable CouponTerms terms) {
    return new YieldInputs(flows, null, null, null, terms);
  }

  private static YieldPrices prices(String tradeDate, String close, String face) {
    return new YieldPrices(
        Isin.of("INE000000001"),
        date(tradeDate),
        "BSE",
        new BigDecimal(close),
        new BigDecimal(face),
        BigInteger.TEN,
        new BigDecimal(close).multiply(BigDecimal.TEN));
  }

  private static YieldCashFlows build(
      List<StoredCashFlow> flows, @Nullable CouponTerms terms, String tradeDate) {
    return YieldCashFlows.build(
        inputs(flows, terms),
        prices(tradeDate, "1100", "1000"),
        SettlementDate.of(date(tradeDate)));
  }

  private BondYieldRecord record(
      List<StoredCashFlow> flows, @Nullable CouponTerms terms, String tradeDate) {
    return calculator.calculate(
        prices(tradeDate, "1100", "1000"), inputs(flows, terms), PriceBasisDecision.cleanDefault());
  }
}
