package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider.Assessed;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test case U-YLD-21, the run reuse of LLD section 26.4 ("Days and runs"): the decider's build
 * flag, cumulative flag, {@code N} and {@code A}, computed once per run of days with one build key,
 * equal {@link AccrualTimeline}'s per-day methods by {@link BigDecimal#equals}, and the decision
 * and evidence equal those computed per day. The set holds a bond decided by the range step.
 */
class PriceBasisRunReuseTest {

  private final PriceBasisDecider decider =
      new PriceBasisDecider(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));

  @Test
  void everyRealBondAndDeciderFixtureAtEveryWeekdayMatchesThePerDayMethods() throws IOException {
    int bonds = 0;
    int reused = 0;
    for (JsonNode bond : realBonds()) {
      YieldInputs inputs = RealBondsTest.inputsOf(bond);
      reused +=
          assertEquivalentOverSchedule(inputs, new BigDecimal(bond.get("faceValue").asString()));
      bonds++;
    }
    for (Map.Entry<String, JsonNode> history : DeciderHistoriesTest.histories().entrySet()) {
      YieldInputs inputs = DeciderHistoriesTest.inputsOf(history.getValue());
      List<BasisEvidenceDay> days = DeciderHistoriesTest.daysOf(history.getValue());
      reused +=
          assertEquivalentOverSchedule(inputs, Objects.requireNonNull(days.getLast().faceValue()));
      assertEquivalent(inputs, days);
      bonds++;
    }
    // A bond the range step (26.4 step 5) decides is in the set too (D-2b2 review suggestion).
    YieldInputs lastCoupon = lastCouponBond();
    List<BasisEvidenceDay> rangeDays = rangeStepDays();
    reused += assertEquivalentOverSchedule(lastCoupon, new BigDecimal("1000.00"));
    assertEquivalent(lastCoupon, rangeDays);
    PriceBasisDecision ranged = decider.decide(lastCoupon, rangeDays);
    assertThat(ranged.basis()).as("decided by the range step").isEqualTo(PriceBasis.DIRTY);
    assertThat(ranged.source()).isEqualTo(PriceBasisSource.INFERRED);
    assertThat(ranged.inferredPoints()).as("no price-path fit: step 5, not step 4").isZero();
    assertThat(ranged.sourceCleanDays() + ranged.sourceDirtyDays()).isZero();
    bonds++;

    assertThat(bonds).isEqualTo(87 + 5 + 1);
    assertThat(reused).as("days that reused their run's computation").isPositive();
  }

  @Test
  void runsEndOnAndEitherSideOfEveryBreakpointAndFaceValueChange() {
    // Half-yearly, record dates 15 days before the due date; 2026-08-01 is a Saturday and its
    // record date 2026-07-17 a Friday, so the Friday trade of 2026-07-31 settles on Monday 3
    // August across the due date, and that of 2026-07-17 on Monday 20 July across the record date.
    YieldInputs bond =
        new YieldInputs(
            List.of(
                flow("Interest", "2026-02-01", "2026-01-17", "45.00"),
                flow("Interest", "2026-08-01", "2026-07-17", "45.00"),
                flow("Interest", "2027-02-01", "2027-01-17", "45.00"),
                flow("Partial Redemption", "2027-02-01", "2027-01-17", "500.00"),
                flow("Interest", "2027-08-01", "2027-07-17", "22.50"),
                flow("Full Redemption", "2027-08-01", "2027-07-17", "500.00")),
            date("2025-08-01"),
            date("2027-08-01"));
    List<BasisEvidenceDay> days = new ArrayList<>();
    for (LocalDate trade = date("2026-07-01");
        trade.isBefore(date("2027-08-10"));
        trade = trade.plusDays(1)) {
      if (weekday(trade)) {
        // the face value halves after the partial redemption's record date
        String face = trade.isAfter(date("2027-01-15")) ? "500.00" : "1000.00";
        days.add(day(trade, face));
      }
    }
    // a scale change of the face value ends a run too
    days.replaceAll(
        d -> d.tradeDate().equals(date("2026-07-09")) ? day(d.tradeDate(), "1000.0") : d);

    assertEquivalent(bond, days);
    List<Assessed> assessed = PriceBasisDecider.assess(AccrualTimeline.of(bond), days);
    assertThat(settlementOf(assessed, "2026-07-31")).isEqualTo(date("2026-08-03"));
    assertThat(settlementOf(assessed, "2026-07-17")).isEqualTo(date("2026-07-20"));
  }

  @Test
  void droppingTheBreakpointCountWouldReuseWrongPeriod() {
    YieldInputs bond =
        new YieldInputs(
            List.of(
                flow("Interest", "2026-02-01", "2026-01-17", "45.00"),
                flow("Interest", "2026-08-01", "2026-07-17", "45.00"),
                flow("Interest", "2027-02-01", "2027-01-17", "45.00"),
                flow("Full Redemption", "2027-02-01", "2027-01-17", "1000.00")),
            date("2025-08-01"),
            date("2027-02-01"));
    AccrualTimeline timeline = AccrualTimeline.of(bond);
    LocalDate before = date("2026-07-16");
    LocalDate after = date("2026-07-20");

    assertThat(timeline.couponDatesAfter(before)).isEqualTo(timeline.couponDatesAfter(after));
    assertThat(passed(timeline, before)).isNotEqualTo(passed(timeline, after));
    assertThat(timeline.accruedAt(after, null).orElseThrow().signum())
        .as("ex-interest after the record date")
        .isNegative();
    assertThat(timeline.accruedAt(before, null).orElseThrow().signum()).isPositive();
  }

  @Test
  void droppingTheFaceValueWouldReuseWrongBuildCheck() {
    YieldInputs bond =
        new YieldInputs(
            List.of(
                flow("Interest", "2027-02-01", null, "45.00"),
                flow("Full Redemption", "2027-02-01", null, "1000.00")),
            date("2026-02-01"),
            date("2027-02-01"));
    AccrualTimeline timeline = AccrualTimeline.of(bond);
    LocalDate settlement = date("2026-07-21");

    assertThat(timeline.buildsAt(settlement, new BigDecimal("1000.00"))).isTrue();
    assertThat(timeline.buildsAt(settlement, new BigDecimal("100.00")))
        .as("redemptions above five times the face value")
        .isFalse();
    assertEquivalent(
        bond, List.of(day(date("2026-07-20"), "1000.00"), day(date("2026-07-21"), "100.00")));
  }

  /** Every weekday from 30 days before the first cash flow to the last, at one face value. */
  private int assertEquivalentOverSchedule(YieldInputs inputs, BigDecimal face) {
    List<LocalDate> dues =
        inputs.cashFlows().stream()
            .map(flow -> Objects.requireNonNull(flow.dueDate()))
            .sorted()
            .toList();
    if (dues.isEmpty()) {
      return 0;
    }
    List<BasisEvidenceDay> days = new ArrayList<>();
    for (LocalDate trade = dues.getFirst().minusDays(30);
        !trade.isAfter(dues.getLast());
        trade = trade.plusDays(1)) {
      if (weekday(trade)) {
        days.add(day(trade, face.toPlainString()));
      }
    }
    assertEquivalent(inputs, days);
    Set<Object> keys =
        PriceBasisDecider.assess(AccrualTimeline.of(inputs), days).stream()
            .map(a -> List.of(a.builds(), a.cumulative(), String.valueOf(a.period())))
            .collect(Collectors.toSet());
    return days.size() - keys.size();
  }

  /**
   * The reuse equals the per-day methods day by day, and so does the decision. {@code A} is
   * compared with {@link BigDecimal#equals} on purpose: LLD 26.4 asks for the scale too.
   */
  @SuppressWarnings("BigDecimalEquals")
  private void assertEquivalent(YieldInputs inputs, List<BasisEvidenceDay> days) {
    AccrualTimeline timeline = AccrualTimeline.of(inputs);
    List<Assessed> reused = PriceBasisDecider.assess(timeline, days);
    List<Assessed> perDay = perDay(timeline, days);
    for (int i = 0; i < days.size(); i++) {
      Assessed expected = perDay.get(i);
      Assessed actual = reused.get(i);
      assertThat(actual.builds())
          .as("builds %s", expected.settlement())
          .isEqualTo(expected.builds());
      assertThat(actual.cumulative())
          .as("cumulative %s", expected.settlement())
          .isEqualTo(expected.cumulative());
      assertThat(actual.period()).as("N %s", expected.settlement()).isEqualTo(expected.period());
      assertThat(Objects.equals(actual.accrued(), expected.accrued()))
          .as("A %s: %s and %s", expected.settlement(), actual.accrued(), expected.accrued())
          .isTrue();
    }
    PriceBasisDecision fast = decider.decide(inputs, days);
    PriceBasisDecision slow = decider.decide(inputs, days, PriceBasisRunReuseTest::perDay);
    assertThat(fast).isEqualTo(slow);
    assertThat(fast.evidenceEquals(slow)).isTrue();
  }

  private static List<Assessed> perDay(AccrualTimeline timeline, List<BasisEvidenceDay> days) {
    List<Assessed> assessed = new ArrayList<>();
    for (BasisEvidenceDay day : days) {
      LocalDate settlement = SettlementDate.of(day.tradeDate());
      assessed.add(
          new Assessed(
              day,
              settlement,
              timeline.buildsAt(settlement, day.faceValue()),
              timeline.cumulativeAt(settlement),
              timeline.periodOf(settlement, day.faceValue()).orElse(null),
              timeline.accruedAt(settlement, day.faceValue()).orElse(null)));
    }
    return assessed;
  }

  private static int passed(AccrualTimeline timeline, LocalDate settlement) {
    return (int) timeline.breakpoints().stream().filter(d -> !d.isAfter(settlement)).count();
  }

  private static LocalDate settlementOf(List<Assessed> assessed, String trade) {
    return assessed.stream()
        .filter(a -> a.day().tradeDate().equals(date(trade)))
        .findFirst()
        .orElseThrow()
        .settlement();
  }

  private static boolean weekday(LocalDate day) {
    return day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY;
  }

  /** A day with a close at par of its face value, enough trades to fit, and a reported price. */
  private static BasisEvidenceDay day(LocalDate trade, String face) {
    BigDecimal faceValue = new BigDecimal(face);
    return new BasisEvidenceDay(
        trade,
        faceValue.add(BigDecimal.valueOf(trade.getDayOfMonth())),
        faceValue,
        BigInteger.TEN,
        BigInteger.valueOf(3),
        trade.getDayOfMonth() % 7 == 0 ? new BigDecimal("100.00") : null);
  }

  /**
   * 10% half-yearly on 1,000, one coupon left: 1,050 due 2026-09-01; the stored coupon rate 10%,
   * within 0.03 of the dirty XIRR, as step 5 requires since D-2a5.
   */
  private static YieldInputs lastCouponBond() {
    return new YieldInputs(
        List.of(
            flow("Interest", "2026-03-01", null, "50.00"),
            flow("Interest", "2026-09-01", null, "50.00"),
            flow("Full Redemption", "2026-09-01", null, "1000.00")),
        date("2025-09-01"),
        date("2026-09-01"),
        new BigDecimal("0.10"));
  }

  /**
   * Single-trade closes of 1,040 on the weekdays of 27 to 31 July 2026: no vote and no fit, the
   * clean XIRR out of range (the 1,050 due a month later is below the dirty price) and the dirty
   * one in range, so step 5 decides.
   */
  private static List<BasisEvidenceDay> rangeStepDays() {
    List<BasisEvidenceDay> days = new ArrayList<>();
    for (LocalDate trade = date("2026-07-27"); !trade.isAfter(date("2026-07-31")); ) {
      days.add(
          new BasisEvidenceDay(
              trade,
              new BigDecimal("1040.00"),
              new BigDecimal("1000.00"),
              BigInteger.ONE,
              BigInteger.ONE,
              null));
      trade = trade.plusDays(1);
    }
    return days;
  }

  private static StoredCashFlow flow(
      String event, String due, @Nullable String record, String amount) {
    return new StoredCashFlow(
        event,
        date(due),
        record == null ? null : date(record),
        new BigDecimal(amount),
        null,
        YieldFixtures.RECORDED);
  }

  private static List<JsonNode> realBonds() throws IOException {
    try (InputStream in =
        Objects.requireNonNull(
            PriceBasisRunReuseTest.class.getResourceAsStream("/fixtures/yield/real-bonds.json"))) {
      List<JsonNode> bonds = new ArrayList<>();
      JsonMapper.builder().build().readTree(in).forEach(bonds::add);
      return bonds;
    }
  }

  /**
   * U-YLD-30 and U-YLD-34 (decision 0031): a partial-only bond builds exactly on the days whose
   * face value confirms its final partial, and an issue-level bond over a history whose face value
   * steps down (1,000 proves k = 100, 400 proves k = 250, 333.33 proves nothing) accrues on each
   * day's own face; the run reuse equals the per-day methods on both.
   */
  @Test
  void promotedAndScaledBondsReuseTheirRunsOverMixedFaceValues() {
    YieldInputs partialOnly =
        new YieldInputs(
            List.of(
                flow("Interest", "2026-07-15", null, "10"),
                flow("Interest", "2026-10-15", null, "10"),
                flow("Partial Redemption", "2026-10-15", null, "500"),
                flow("Interest", "2027-01-15", null, "5"),
                flow("Partial Redemption", "2027-01-15", null, "500")),
            date("2026-01-15"),
            date("2027-01-15"),
            null);
    YieldInputs issueLevel =
        new YieldInputs(
            List.of(
                flow("Interest", "2026-07-15", null, "2500"),
                flow("Interest", "2026-10-15", null, "2500"),
                flow("Interest", "2027-01-15", null, "2500"),
                flow("Full Redemption", "2027-01-15", null, "100000")),
            date("2026-04-15"),
            date("2027-01-15"),
            new BigDecimal("0.10"));
    String[] faces = {"1000.00", "1000.00", "400.00", "333.33", "500.00"};
    List<BasisEvidenceDay> days = new ArrayList<>();
    int i = 0;
    for (LocalDate trade = date("2026-08-03"); trade.isBefore(date("2027-01-10")); ) {
      if (weekday(trade)) {
        days.add(day(trade, faces[(i++ / 10) % faces.length]));
      }
      trade = trade.plusDays(1);
    }
    assertEquivalent(partialOnly, days);
    assertEquivalent(issueLevel, days);
    AccrualTimeline promoted = AccrualTimeline.of(partialOnly);
    AccrualTimeline scaled = AccrualTimeline.of(issueLevel);
    for (BasisEvidenceDay day : days) {
      LocalDate settlement = SettlementDate.of(day.tradeDate());
      BigDecimal face = Objects.requireNonNull(day.faceValue());
      boolean before = settlement.isBefore(date("2026-10-15"));
      boolean confirms =
          face.compareTo(before ? new BigDecimal("1000") : new BigDecimal("500")) == 0;
      assertThat(promoted.buildsAt(settlement, face))
          .as("%s %s", settlement, face)
          .isEqualTo(confirms);
      assertThat(scaled.buildsAt(settlement, face))
          .as("%s %s", settlement, face)
          .isEqualTo(face.compareTo(new BigDecimal("333.33")) != 0);
    }
  }
}
