package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider.Assessed;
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
 * and evidence equal those computed per day.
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

    assertThat(bonds).isEqualTo(66 + 5);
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
    assertThat(timeline.accruedAt(after).orElseThrow().signum())
        .as("ex-interest after the record date")
        .isNegative();
    assertThat(timeline.accruedAt(before).orElseThrow().signum()).isPositive();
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
              timeline.periodOf(settlement).orElse(null),
              timeline.accruedAt(settlement).orElse(null)));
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
}
