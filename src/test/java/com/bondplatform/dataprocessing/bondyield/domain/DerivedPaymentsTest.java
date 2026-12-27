package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.FACE;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.payments;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.CashFlowScheduler;
import com.bondplatform.dataprocessing.screener.domain.CashFlowTable;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFacts;
import com.bondplatform.dataprocessing.screener.domain.PaymentRepair;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.RepairedCashFlows;
import com.bondplatform.dataprocessing.screener.domain.ScheduleNote;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.RepaymentCode;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * U-YLD-96: the second pass and the derived repayment as the calculation, the price basis and the
 * no-yield sentences use them (LLD sections 24.3, 26.4 and 30; decisions 0034 and 0040).
 */
class DerivedPaymentsTest {

  private static final Isin ISIN = Isin.of("INE000000001");
  private static final LocalDate TRADE = date("2026-12-21");
  private static final LocalDate SETTLEMENT = date("2026-12-22");
  private static final BondYieldCalculator CALCULATOR =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  /** Annual 10% on ₹1,000 with NSDL's repayment row missing. */
  private static List<StoredCashFlow> interestOnly(String lastInterest) {
    return payments(
        flow("Interest", "2026-01-15", null, "100.00"),
        flow("Interest", "2027-01-15", null, "100.00"),
        flow("Interest", "2028-01-15", null, "100.00"),
        flow("Interest", "2029-01-15", null, lastInterest));
  }

  private static YieldInputs inputs(List<StoredCashFlow> flows, String redemption) {
    return new YieldInputs(
        flows,
        date("2025-01-15"),
        date(redemption),
        new BigDecimal("0.10"),
        ScheduleFixtures.terms(1, "10"));
  }

  private static YieldPrices prices(@Nullable String close) {
    return new YieldPrices(
        ISIN, TRADE, "BSE", close == null ? null : new BigDecimal(close), FACE, null, null);
  }

  private static YieldCashFlows build(YieldInputs inputs) {
    return YieldCashFlows.buildWithSecondPass(inputs, prices("1050"), SETTLEMENT);
  }

  private static ScheduleRepair.Repayment repaymentOf(YieldCashFlows flows) {
    ScheduleRepair repair = java.util.Objects.requireNonNull(flows.scheduleRepair());
    return java.util.Objects.requireNonNull(repair.repayment());
  }

  private static List<String> amounts(YieldCashFlows flows) {
    return flows.cashFlows().stream()
        .map(c -> c.dueDate() + " " + c.amount().setScale(2).toPlainString())
        .toList();
  }

  @Test
  void repaymentNotListedIsRepaidAtMaturityAndStoredWithItsRate() {
    YieldInputs bond = inputs(interestOnly("100.00"), "2029-01-15");
    assertThat(YieldCashFlows.build(bond, prices("1050"), SETTLEMENT).reason()).isNotNull();

    YieldCashFlows built = build(bond);

    assertThat(built.reason()).isNull();
    assertThat(amounts(built))
        .containsExactly("2027-01-15 100.00", "2028-01-15 100.00", "2029-01-15 1100.00");
    ScheduleRepair.Repayment repayment = repaymentOf(built);
    assertThat(repayment.code()).isEqualTo(RepaymentCode.PRINCIPAL_AT_MATURITY);
    assertThat(repayment.rate()).isEqualByComparingTo("10");
    assertThat(repayment.published()).isNull();
    assertThat(built.accrued()).isEqualByComparingTo("93.42");
  }

  @Test
  void finalCouponOfTheRepaymentRowIsPaidAsInterest() {
    List<StoredCashFlow> flows = interestOnly("100.00");
    flows.add(flow("Full Redemption", "2029-01-25", null, "2.74"));

    YieldCashFlows built = build(inputs(flows, "2029-01-25"));

    assertThat(built.reason()).isNull();
    assertThat(amounts(built)).endsWith("2029-01-15 100.00", "2029-01-25 1002.74");
    assertThat(built.couponDates()).endsWith(date("2029-01-25"));
    assertThat(repaymentOf(built).published()).isEqualByComparingTo("2.74");
  }

  @Test
  void principalInsideTheLastInterestIsSplit() {
    YieldCashFlows built = build(inputs(interestOnly("1100.00"), "2029-01-15"));

    assertThat(built.reason()).isNull();
    assertThat(amounts(built)).endsWith("2029-01-15 1100.00");
    assertThat(repaymentOf(built).code()).isEqualTo(RepaymentCode.PRINCIPAL_IN_INTEREST);
    assertThat(repaymentOf(built).published()).isEqualByComparingTo("1100.00");
  }

  @Test
  void refusalStandsWhenNothingIsProvenOrTheRepaymentIsExInterest() {
    assertThat(build(inputs(interestOnly("150.00"), "2029-01-15")).reason()).isNotNull();
    List<StoredCashFlow> flows = interestOnly("100.00");
    flows.add(flow("Full Redemption", "2029-01-15", "2026-12-01", "100.00"));
    assertThat(build(inputs(flows, "2029-01-15")).scheduleRepair()).isNull();
  }

  @Test
  void computingScheduleIsUnchanged() {
    List<StoredCashFlow> flows = interestOnly("100.00");
    flows.add(flow("Full Redemption", "2029-01-15", null, "1000.00"));
    YieldInputs bond = inputs(flows, "2029-01-15");

    assertThat(build(bond)).isEqualTo(YieldCashFlows.build(bond, prices("1050"), SETTLEMENT));
  }

  @Test
  void recordCarriesTheRepaymentAtTheNewVersion() {
    BondYieldRecord record =
        CALCULATOR.calculate(
            prices("1050"),
            inputs(interestOnly("100.00"), "2029-01-15"),
            PriceBasisDecision.cleanDefault());

    assertThat(record.calculationVersion()).isEqualTo(8);
    assertThat(record.xirr().reason()).isNull();
    assertThat(record.scheduleRepair()).isNotNull();
    assertThat(record.unitRedemption()).isFalse();
  }

  @Test
  void priceBasisReadsDerivedDaysOnlyWithoutAnyOtherBuildingDay() {
    PriceBasisDecider decider = new PriceBasisDecider(CALCULATOR);
    YieldInputs bond = inputs(interestOnly("100.00"), "2029-01-15");
    // Reported prices a whole accrued interest below the close: the close includes it
    List<BasisEvidenceDay> days =
        List.of("2026-12-17", "2026-12-18", "2026-12-21").stream()
            .map(
                day ->
                    new BasisEvidenceDay(
                        date(day),
                        new BigDecimal("1050"),
                        FACE,
                        java.math.BigInteger.TEN,
                        java.math.BigInteger.TEN,
                        new BigDecimal("95.7")))
            .toList();

    assertThat(decider.decide(bond, days).source()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(decider.decideWithSecondPass(bond, days).basis()).isEqualTo(PriceBasis.DIRTY);
  }

  @Test
  void priceBasisDayWithUnitRedemptionKeepsThePriceBound() {
    List<StoredCashFlow> flows = interestOnly("100.00");
    flows.add(flow("Full Redemption", "2029-01-15", null, "10000.00"));
    YieldInputs bond = inputs(flows, "2029-01-15");
    AccrualTimeline later = AccrualTimeline.of(bond).relaxed(AccrualTimeline.Fallback.SECOND_PASS);

    assertThat(later.buildsAt(SETTLEMENT, FACE, new BigDecimal("1500"))).isTrue();
    assertThat(later.buildsAt(SETTLEMENT, FACE, new BigDecimal("1501"))).isFalse();
    assertThat(later.buildsAt(SETTLEMENT, FACE, new BigDecimal("499"))).isFalse();
  }

  private static CashFlowTable tableOf(YieldInputs bond, ScheduleRepair repair) {
    return RepairedCashFlows.apply(
        CashFlowScheduler.schedule(bond.cashFlows(), FACE, SETTLEMENT, 2), repair, SETTLEMENT);
  }

  @Test
  void unitRedemptionTableShowsOneBondAndTotalsWhatTheYieldUses() {
    List<StoredCashFlow> flows = interestOnly("100.00");
    flows.add(flow("Full Redemption", "2029-01-15", null, "10000.00"));
    YieldInputs bond = inputs(flows, "2029-01-15");
    YieldCashFlows built = build(bond);
    ScheduleRepair repair =
        ScheduleRepair.fromStored(
            java.util.Objects.requireNonNull(built.scheduleRepair()).toStored());

    CashFlowTable table = tableOf(bond, repair);

    assertThat(table.totalPerBond().total()).isEqualByComparingTo("1300.00");
    assertThat(table.totalPerBond().principal()).isEqualByComparingTo("1000");
    assertThat(table.totalForQuantity().total()).isEqualByComparingTo("2600.00");
    ScheduleNote note = ScheduleNote.of(repair, SETTLEMENT);
    assertThat(note.title()).isEqualTo("Repayment corrected");
    assertThat(note.text())
        .isEqualTo(
            "NSDL lists ₹10000.00 for the repayment, 10 times the face value of ₹1000.00. Its"
                + " interest payments are within 5% of 10% a year on one bond of ₹1000.00, so we"
                + " show ₹1000.00 as the repayment of one bond.");
    PaymentRepair row = java.util.Objects.requireNonNull(table.payments().getLast().repair());
    assertThat(row.type()).isEqualTo(PaymentRepair.Type.CORRECTED);
    assertThat(row.publishedInterest()).isNull();
    assertThat(row.text())
        .isEqualTo(
            "NSDL lists ₹10000.00 for 10 bonds together; we show the face value of one bond.");
  }

  @Test
  void issueLevelTableShowsEveryAmountForOneBond() {
    List<StoredCashFlow> flows =
        payments(
            flow("Interest", "2026-01-15", null, "10000.00"),
            flow("Interest", "2027-01-15", null, "10000.00"),
            flow("Interest", "2028-01-15", null, "10000.00"),
            flow("Interest", "2029-01-15", null, "10000.00"),
            flow("Full Redemption", "2029-01-15", null, "100000.00"));
    YieldInputs bond = inputs(flows, "2029-01-15");
    YieldCashFlows built = build(bond);
    assertThat(built.scaled()).isTrue();
    ScheduleRepair repair =
        ScheduleRepair.fromStored(
            java.util.Objects.requireNonNull(built.scheduleRepair()).toStored());

    CashFlowTable table = tableOf(bond, repair);

    assertThat(table.totalPerBond().total()).isEqualByComparingTo("1300.00");
    assertThat(table.totalPerBond().principal()).isEqualByComparingTo("1000.00");
    assertThat(table.totalPerBond().interest()).isEqualByComparingTo("300.00");
    assertThat(ScheduleNote.of(repair, SETTLEMENT).text())
        .startsWith("NSDL lists this bond's amounts for 100 bonds together");
  }

  @Test
  void movedRedemptionEntryLeavesTheTableReadForOneBond() {
    assertMovedEntryDropped("100.00", "10000.00", "Repayment corrected");
    assertMovedEntryDropped("10000.00", "100000.00", "Shown for one bond");
  }

  private static void assertMovedEntryDropped(String coupon, String redeemed, String title) {
    List<StoredCashFlow> flows =
        payments(
            flow("Interest", "2026-01-15", null, coupon),
            flow("Interest", "2027-01-15", null, coupon),
            flow("Interest", "2028-01-15", null, coupon),
            flow("Interest", "2029-01-15", null, coupon));
    // NSDL's old entry, five days before the one it was moved to, is still stored
    flows.add(flow("Full Redemption", "2029-01-10", null, redeemed));
    StoredCashFlow moved = flow("Full Redemption", "2029-01-15", null, redeemed);
    flows.add(
        new StoredCashFlow(
            moved.eventType(),
            moved.dueDate(),
            moved.recordDate(),
            moved.amount(),
            moved.newFaceValue(),
            moved.firstRecordedAt().plusSeconds(60)));
    YieldInputs bond = inputs(flows, "2029-01-15");
    ScheduleRepair repair =
        ScheduleRepair.fromStored(
            java.util.Objects.requireNonNull(build(bond).scheduleRepair()).toStored());

    CashFlowTable table = tableOf(bond, repair);

    assertThat(ScheduleNote.of(repair, SETTLEMENT).title()).isEqualTo(title);
    assertThat(table.payments())
        .noneMatch(payment -> payment.dueDate().equals(LocalDate.parse("2029-01-10")));
    assertThat(table.totalPerBond().total()).isEqualByComparingTo("1300.00");
    assertThat(table.totalPerBond().principal()).isEqualByComparingTo("1000");
    assertThat(table.totalForQuantity().total()).isEqualByComparingTo("2600.00");
  }

  private static String sentence(
      YieldReason reason, YieldInputs bond, String close, @Nullable ScheduleRepair repair) {
    BigDecimal clean = new BigDecimal(close);
    return new NoYieldRules()
        .explain(
            new NoYieldFacts(
                ISIN,
                reason,
                bond.cashFlows(),
                true,
                true,
                bond.allotmentDate(),
                bond.redemptionDate(),
                new BigDecimal("10"),
                null,
                TRADE,
                FACE,
                SETTLEMENT,
                clean,
                clean.add(new BigDecimal("93.42")),
                PriceBasis.CLEAN,
                PriceBasisSource.SOURCE,
                repair,
                SETTLEMENT));
  }

  @Test
  void sentenceForDerivedRepaymentDoesNotCreditNsdlWithIt() {
    YieldInputs bond = inputs(interestOnly("100.00"), "2029-01-15");

    String text = sentence(YieldReason.OUT_OF_RANGE, bond, "1400", build(bond).scheduleRepair());

    assertThat(text)
        .contains("₹1300.00 still to be paid, including the repayment we worked out")
        .doesNotContain("NSDL's");
  }

  @Test
  void sentenceForUnitRedemptionSaysHowTheRepaymentWasRead() {
    List<StoredCashFlow> flows = interestOnly("100.00");
    flows.add(flow("Full Redemption", "2029-01-15", null, "10000.00"));

    String text = sentence(YieldReason.OUT_OF_RANGE, inputs(flows, "2029-01-15"), "1400", null);

    assertThat(text)
        .contains("₹1300.00 still to be paid, reading the repayment as the face value")
        .doesNotContain("NSDL's");
  }

  @Test
  void sentenceFollowsTheSecondPassThatGaveTheReason() {
    // 15 days from the redemption date passes the second pass; the instalments then fail
    List<StoredCashFlow> flows = interestOnly("100.00");
    flows.add(flow("Full Redemption", "2028-01-15", null, "1000.00"));
    flows.add(flow("Full Redemption", "2029-01-15", null, "1000.00"));

    String text =
        sentence(YieldReason.INCONSISTENT_SCHEDULE, inputs(flows, "2029-01-30"), "1050", null);

    assertThat(text).startsWith("NSDL's listed repayments do not add up");
  }
}
