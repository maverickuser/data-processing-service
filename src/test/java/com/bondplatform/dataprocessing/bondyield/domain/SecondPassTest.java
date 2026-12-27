package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.RECORDED;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.SETTLEMENT;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.full;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.partial;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.prices;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.YieldCashFlows.CashFlow;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test cases U-YLD-41 to U-YLD-48: the second pass of decision 0034 (LLD sections 24.3 and 26.4),
 * on schedules modelled on the bonds the requirement names. Settlement is 2 October 2026.
 */
class SecondPassTest {

  private static YieldInputs bond(
      @Nullable String redemption, @Nullable String rate, StoredCashFlow... flows) {
    return new YieldInputs(
        List.of(flows),
        date("2025-01-15"),
        redemption == null ? null : date(redemption),
        rate == null ? null : new BigDecimal(rate));
  }

  private static YieldCashFlows standard(YieldInputs inputs, String close, String face) {
    return YieldCashFlows.build(inputs, prices(close, face), SETTLEMENT);
  }

  private static YieldCashFlows second(YieldInputs inputs, String close, String face) {
    return YieldCashFlows.buildWithSecondPass(inputs, prices(close, face), SETTLEMENT);
  }

  private static CashFlow cash(String due, String amount) {
    return new CashFlow(date(due), new BigDecimal(amount));
  }

  private static StoredCashFlow recorded(String type, String due, String record, String amount) {
    return flow(type, due, record, amount, RECORDED);
  }

  private static StoredCashFlow repaid(String due, String amount, @Nullable String newFace) {
    return new StoredCashFlow(
        "Partial Redemption",
        date(due),
        null,
        new BigDecimal(amount),
        newFace == null ? null : new BigDecimal(newFace),
        RECORDED);
  }

  // ---- U-YLD-41: the redemption read as the face value ----

  /** Coupons of one bond (10% of 1,000) and a redemption stored for ten bonds. */
  private static YieldInputs units(String firstCoupon, String redemption) {
    return bond(
        "2027-01-15",
        "0.10",
        interest("2026-01-15", firstCoupon),
        interest("2027-01-15", "100"),
        full("2027-01-15", redemption));
  }

  @ParameterizedTest
  @CsvSource({"100, 10000, 500", "105, 10000, 1000", "95, 6000, 1500"})
  void redemptionOfManyBondsReadsAsTheFaceValue(String coupon, String redemption, String close) {
    YieldInputs inputs = units(coupon, redemption);

    YieldCashFlows result = second(inputs, close, "1000");

    assertThat(standard(inputs, close, "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(result.reason()).isNull();
    assertThat(result.unitRedemption()).isTrue();
    assertThat(result.cashFlows()).containsExactly(cash("2027-01-15", "1100"));
  }

  @ParameterizedTest
  @CsvSource({
    "100, 10500, 1000", // k not whole
    "105.01, 10000, 1000", // a coupon more than 5% over
    "94.99, 10000, 1000",
    "100, 10000, 499.99",
    "100, 10000, 1500.01"
  })
  void anUnprovenFactorCouponOrPriceStaysRefused(String coupon, String redemption, String close) {
    assertThat(second(units(coupon, redemption), close, "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void fiveTimesTheFaceValueIsInsideTheBandAndIsNotReadAsOneBond() {
    YieldCashFlows result = second(units("100", "5000"), "1000", "1000");

    assertThat(result).isEqualTo(standard(units("100", "5000"), "1000", "1000"));
    assertThat(result.unitRedemption()).isFalse();
  }

  @Test
  void missingProofInputsStayRefused() {
    StoredCashFlow first = interest("2026-01-15", "100");
    StoredCashFlow last = interest("2027-01-15", "100");
    StoredCashFlow redemption = full("2027-01-15", "10000");
    List<YieldInputs> refused =
        List.of(
            bond("2027-01-15", null, first, last, redemption),
            bond("2027-01-15", "0", first, last, redemption),
            bond("2027-01-15", "0.10", redemption),
            bond("2027-01-15", "0.10", interest("2026-01-15", null), last, redemption),
            new YieldInputs(
                List.of(first, last, redemption), null, date("2027-01-15"), new BigDecimal("0.10")),
            bond("2027-01-15", "0.10", first, last, full("2026-01-15", "10000"), redemption),
            bond("2027-01-15", "0.10", first, last, partial("2027-01-15", "100"), redemption),
            bond(
                "2027-01-15",
                "0.10",
                first,
                last,
                recorded("Full Redemption", "2027-01-15", "2026-12-01", "10000"),
                full("2027-03-15", "10000")),
            // cumulative: the only coupon is paid with the redemption
            bond("2027-01-15", "0.10", last, redemption));

    for (YieldInputs inputs : refused) {
      assertThat(second(inputs, "1000", "1000").reason()).as("%s", inputs).isNotNull();
    }
  }

  @ParameterizedTest
  @CsvSource({"2026-12-30, true", "2026-12-29, false"})
  void theFaceValueReadingNeedsKeptCouponWithinSixteenDays(String coupon, boolean read) {
    YieldInputs inputs =
        bond(
            "2027-01-15",
            "0.10",
            interest("2026-01-15", "100"),
            interest(coupon, "100"),
            full("2027-01-15", "10000"));

    assertThat(second(inputs, "1000", "1000").unitRedemption()).isEqualTo(read);
  }

  @Test
  void theRequirementBondsWithStoredSchedulesComputeAsOneBond() {
    YieldInputs ox6 =
        new YieldInputs(
            List.of(
                recorded("Interest", "2025-03-31", "2025-03-17", "436.00"),
                recorded("Interest", "2026-04-02", "2026-03-17", "436.00"),
                recorded("Interest", "2027-03-31", "2027-03-15", "436.00"),
                recorded("Full Redemption", "2027-03-31", "2027-03-15", "50000.00")),
            date("2024-04-01"),
            date("2027-03-31"),
            new BigDecimal("0.0872"));

    YieldCashFlows result = second(ox6, "5127.00", "5000.00");

    assertThat(result.unitRedemption()).isTrue();
    assertThat(result.cashFlows().getLast().amount()).isEqualByComparingTo("5436");
  }

  // ---- U-YLD-42: part-repaid issue-level scaling ----

  /** 100 bonds of 1,000, of which 200 and 200 a bond are repaid; 10% on the 600 left. */
  private static YieldInputs partRepaid(StoredCashFlow firstRepaid, StoredCashFlow secondRepaid) {
    return bond(
        "2027-01-15",
        "0.10",
        firstRepaid,
        secondRepaid,
        interest("2026-01-15", "8000"),
        interest("2027-01-15", "6000"),
        full("2027-01-15", "60000"));
  }

  @Test
  void repaymentsThatAgreeOnOneFactorAreScaled() {
    YieldInputs inputs =
        partRepaid(repaid("2025-07-15", "20000", "800"), repaid("2026-01-15", "20000", "600"));

    YieldCashFlows result = second(inputs, "600", "600");

    assertThat(standard(inputs, "600", "600").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(result.scaled()).isTrue();
    assertThat(result.unitRedemption()).isFalse();
    assertThat(result.cashFlows()).hasSize(1);
    assertThat(result.cashFlows().getFirst().amount()).isEqualByComparingTo("660");
  }

  @ParameterizedTest
  @CsvSource({
    "2025-07-15, 20000, 800, 20000, 500", // latest face differs from the day's
    "2025-07-15, 20000, 800, 30000, 600", // drop does not match k
    "2025-07-15, 20000.50, 800, 20000, 600", // not divisible to the paisa
    "2025-07-15, 20000, , 20000, 600", // no new face value
    "2026-01-15, 20000, 800, 20000, 600", // one due date
    "2025-07-15, 20000, 600, 0, 600", // no fall
    "2025-07-15, 0, 800, 20000, 600", // nothing repaid on a row
    "2025-07-15, 20000, 400, -20000, 600" // the face value rises
  })
  void repaymentsThatDoNotProveTheFactorStayRefused(
      String firstDue, String first, @Nullable String firstFace, String next, String nextFace) {
    YieldInputs inputs =
        partRepaid(repaid(firstDue, first, firstFace), repaid("2026-01-15", next, nextFace));

    assertThat(second(inputs, "600", "600").reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void repaidRowWithoutAnAmountStaysRefused() {
    StoredCashFlow unpublished =
        new StoredCashFlow(
            "Partial Redemption", date("2025-07-15"), null, null, new BigDecimal("800"), RECORDED);

    assertThat(
            second(partRepaid(unpublished, repaid("2026-01-15", "20000", "600")), "600", "600")
                .reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void oneRepaidRowOrTiedRedemptionStaysRefused() {
    StoredCashFlow latest = repaid("2026-01-15", "20000", "600");
    YieldInputs one =
        bond(
            "2027-01-15",
            "0.10",
            latest,
            interest("2027-01-15", "6000"),
            full("2027-01-15", "60000"));
    YieldInputs tied = partRepaid(repaid("2026-01-10", "20000", "800"), latest);

    assertThat(second(one, "600", "600").reason()).isNotNull();
    assertThat(second(tied, "600", "600").reason()).isNotNull();
  }

  // ---- U-YLD-43: implausible redemption record dates ----

  private static YieldInputs recordLead(int days) {
    return bond(
        "2027-01-15",
        "0.10",
        interest("2026-01-15", "100"),
        interest("2027-01-15", "100"),
        recorded(
            "Full Redemption",
            "2027-01-15",
            date("2027-01-15").minusDays(days).toString(),
            "1000"));
  }

  @Test
  void redemptionRecordDateOverSixtyDaysEarlyIsIgnored() {
    // Settled 15 December 2026, after a record date 31 days or more before the due date.
    LocalDate settlement = date("2026-12-15");

    assertThat(
            YieldCashFlows.buildWithSecondPass(recordLead(61), prices("1000", "1000"), settlement)
                .reason())
        .isNull();
    assertThat(
            YieldCashFlows.buildWithSecondPass(recordLead(60), prices("1000", "1000"), settlement)
                .reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void anInterestRecordDateIsNeverIgnored() {
    StoredCashFlow interest = recorded("Interest", "2027-01-15", "2026-08-01", "100");
    ResolvedPayments resolved = ResolvedPayments.of(List.of(interest));

    assertThat(resolved.withoutImplausibleRecordDates()).isEqualTo(resolved);
  }

  /** A redemption holding a full year's coupon for a half-year period, its record date early. */
  private static YieldInputs excessCoupon(@Nullable CouponTerms terms) {
    return new YieldInputs(
        List.of(
            recorded("Interest", "2026-03-24", "2026-03-09", "100"),
            recorded("Interest", "2027-03-24", "2027-03-09", "100"),
            recorded("Interest", "2028-03-24", "2028-03-09", "100"),
            recorded("Full Redemption", "2028-09-24", "2026-08-01", "1100")),
        date("2025-03-24"),
        date("2028-09-24"),
        new BigDecimal("0.10"),
        terms);
  }

  @Test
  void excessOverFaceWithIgnoredRecordDateNeedsTheTerms() {
    YieldInputs proven = excessCoupon(ScheduleFixtures.terms(1, "10"));

    YieldCashFlows result = second(proven, "1000", "1000");

    assertThat(result.reason()).isNull();
    assertThat(result.scheduleRepair()).isNotNull();
    assertThat(result.cashFlows().getLast().amount()).isGreaterThan(new BigDecimal("1000"));
    assertThat(result.cashFlows().getLast().amount()).isLessThan(new BigDecimal("1060"));
    assertThat(second(excessCoupon(null), "1000", "1000"))
        .isEqualTo(standard(excessCoupon(null), "1000", "1000"));
  }

  @ParameterizedTest
  @CsvSource({"MATURED, 2026-10-01", "NO_CASH_FLOWS, "})
  void noOtherRefusalIsBuiltAgain(YieldReason reason, @Nullable String redemption) {
    YieldInputs inputs =
        redemption == null ? bond(null, "0.10") : bond(redemption, "0.10", full(redemption, "1"));

    assertThat(second(inputs, "1000", "1000").reason()).isEqualTo(reason);
  }

  @Test
  void noPriceStaysNoPrice() {
    assertThat(
            YieldCashFlows.buildWithSecondPass(
                    units("100", "10000"), prices(null, "1000"), SETTLEMENT)
                .reason())
        .isEqualTo(YieldReason.NO_PRICE);
    assertThat(second(units("100", "10000"), "0", "1000").reason()).isEqualTo(YieldReason.NO_PRICE);
  }

  // ---- U-YLD-44: a past tie ----

  private static YieldInputs tie(String first, String next) {
    return bond(
        "2027-01-15",
        "0.10",
        interest(first, "100"),
        interest(next, "100"),
        interest("2026-01-15", "100"),
        interest("2027-01-15", "100"),
        full("2027-01-15", "1000"));
  }

  @Test
  void tieBeforeTheCurrentPeriodDoesNotRefuse() {
    YieldInputs past = tie("2025-01-10", "2025-01-15");

    assertThat(standard(past, "1000", "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(second(past, "1000", "1000").reason()).isNull();
  }

  @ParameterizedTest
  @CsvSource({"2026-01-10, 2026-01-20", "2027-01-05, 2027-01-10"})
  void tieReachingTheCurrentPeriodStillRefuses(String first, String next) {
    assertThat(second(tie(first, next), "1000", "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  @Test
  void tieWithoutCouponPeriodStillRefuses() {
    YieldInputs inputs =
        bond(
            "2027-01-15",
            "0.10",
            full("2025-01-10", "1000"),
            full("2025-01-15", "1000"),
            full("2027-01-15", "1000"));

    assertThat(second(inputs, "1000", "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
  }

  // ---- U-YLD-45: the redemption date tolerance ----

  @ParameterizedTest
  @CsvSource({"-17, false", "-16, true", "-15, true", "15, true", "16, true", "17, false"})
  void theSecondPassAllowsSixteenDays(int days, boolean computes) {
    String due = date("2027-01-15").plusDays(days).toString();
    YieldInputs inputs =
        bond(
            "2027-01-15",
            "0.10",
            interest("2026-01-15", "100"),
            interest(due, "100"),
            full(due, "1000"));

    assertThat(second(inputs, "1000", "1000").reason() == null).isEqualTo(computes);
  }

  @ParameterizedTest
  @CsvSource({
    "15, 664.91, MISSING_FUTURE_AMOUNTS",
    "16, 999.99, MISSING_FUTURE_AMOUNTS",
    "15, 1000, ",
    "16, 1200, ",
    "17, 664.91, INCONSISTENT_SCHEDULE"
  })
  void zeroCouponRedeemingBelowFaceThatFarAwayIsUnpublished(
      int days, String amount, @Nullable YieldReason reason) {
    YieldInputs inputs =
        bond("2027-01-31", null, full(date("2027-01-31").minusDays(days).toString(), amount));

    assertThat(second(inputs, "900", "1000").reason()).isEqualTo(reason);
  }

  // ---- U-YLD-46: missing partial amounts ----

  private static YieldInputs partials(String redemption, StoredCashFlow... more) {
    List<StoredCashFlow> flows =
        new ArrayList<>(
            List.of(
                interest("2027-01-15", "50"),
                interest("2027-07-15", "25"),
                partial("2027-01-15", null),
                partial("2027-07-15", null)));
    flows.addAll(List.of(more));
    return bond(redemption, "0.10", flows.toArray(StoredCashFlow[]::new));
  }

  @Test
  void unpublishedPartialAmountsAreNotYetPublished() {
    assertThat(standard(partials("2027-07-15"), "1000", "1000").reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(second(partials("2027-07-15"), "1000", "1000").reason())
        .isEqualTo(YieldReason.MISSING_FUTURE_AMOUNTS);
  }

  @Test
  void unpublishedPartialAmountsWithAnotherDefectStayInconsistent() {
    for (YieldInputs inputs :
        List.of(
            partials("2027-07-15", interest("2028-01-15", "25")),
            partials("2027-09-15"),
            partials("2027-07-15", interest("2027-01-10", "50")))) {
      assertThat(second(inputs, "1000", "1000").reason())
          .as("%s", inputs)
          .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    }
  }

  // ---- U-YLD-47: no computing day changes ----

  @Test
  void whateverTheStandardPassComputesTheSecondPassReturnsUnchanged() {
    Random random = new Random(34);
    String[] types = {"Interest", "Interest", "Partial Redemption", "Full Redemption", "Other"};
    String[] amounts = {"25", "100", "500", "1000", "10000", null};
    int computed = 0;
    for (int run = 0; run < 3000; run++) {
      List<StoredCashFlow> flows = new ArrayList<>();
      for (int i = random.nextInt(6); i > 0; i--) {
        LocalDate due = date("2026-07-15").plusDays(random.nextInt(20) * 46L);
        flows.add(
            flow(
                types[random.nextInt(types.length)],
                due.toString(),
                random.nextBoolean() ? null : due.minusDays(random.nextInt(90)).toString(),
                amounts[random.nextInt(amounts.length)],
                RECORDED));
      }
      YieldInputs inputs = bond("2027-04-16", "0.10", flows.toArray(StoredCashFlow[]::new));
      YieldCashFlows before = standard(inputs, "1000", "1000");
      if (before.reason() == null) {
        computed++;
        assertThat(second(inputs, "1000", "1000")).isEqualTo(before);
      }
    }
    assertThat(computed).isPositive();
  }

  // ---- U-YLD-48: the price basis ----

  private final PriceBasisDecider decider =
      new PriceBasisDecider(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));

  private static BasisEvidenceDay day(String tradeDate, String close, String reported) {
    return new BasisEvidenceDay(
        date(tradeDate),
        new BigDecimal(close),
        new BigDecimal("1000"),
        BigInteger.TEN,
        BigInteger.TEN,
        new BigDecimal(reported));
  }

  /** Days late in the coupon period whose close exceeds the reported price by the interest. */
  private static final List<BasisEvidenceDay> DIRTY_DAYS =
      List.of(day("2026-09-30", "1072", "100"), day("2026-10-01", "1072", "100"));

  @Test
  void onlySecondPassBuildingDaysDecideTheBasis() {
    YieldInputs inputs = units("100", "10000");

    assertThat(decider.decide(inputs, DIRTY_DAYS).source()).isEqualTo(PriceBasisSource.DEFAULT);
    PriceBasisDecision decision = decider.decideWithSecondPass(inputs, DIRTY_DAYS);
    assertThat(decision.basis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(decision.source()).isEqualTo(PriceBasisSource.SOURCE);
  }

  @Test
  void standardBuildingDaysKeepTheStandardDecision() {
    YieldInputs standardBuilds = units("100", "1000");

    assertThat(decider.decideWithSecondPass(standardBuilds, DIRTY_DAYS))
        .isEqualTo(decider.decide(standardBuilds, DIRTY_DAYS));
  }
}
