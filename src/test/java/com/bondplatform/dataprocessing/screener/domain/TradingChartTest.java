package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.TradingChart.Day;
import com.bondplatform.dataprocessing.screener.domain.TradingChart.LabelRow;
import com.bondplatform.dataprocessing.screener.domain.TradingChart.MonthLabel;
import com.bondplatform.dataprocessing.screener.domain.TradingChart.TooltipAlign;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test cases U-SCR-80 (days and volume scale), U-SCR-82 (labels) and U-SCR-83 (size range),
 * decision 0045: the trading chart gives every position, height, label and count the site draws.
 */
class TradingChartTest {

  private static final LocalDate YEAR_END = LocalDate.parse("2026-12-31");

  // U-SCR-80: days and positions

  @Test
  void placesEachMarketDayInTheMiddleOfItsSlot() {
    TradingChart chart = volumeChart(volumes(YEAR_END, 5, 0, 7), null);

    assertThat(chart.hasTrade()).isTrue();
    assertThat(chart.slotPercent()).isEqualTo(new BigDecimal("33.33"));
    assertThat(chart.days()).extracting(Day::date).containsExactlyElementsOf(weekdays(3));
    assertThat(chart.days())
        .extracting(Day::horizontalPercent)
        .containsExactly(new BigDecimal("16.67"), new BigDecimal("50.00"), new BigDecimal("83.33"));
    assertThat(chart.days())
        .extracting(Day::tooltipAlign)
        .containsExactly(TooltipAlign.START, TooltipAlign.MIDDLE, TooltipAlign.END);
  }

  @Test
  void alignsTooltipsByPositionUpToTwentyAndFromEightyPercent() {
    // 40 slots of 2.5: the 8th day is at 18.75, the 9th at 21.25, the 32nd at 78.75, the 33rd 81.25
    List<Day> days = volumeChart(everyDayTraded(40), null).days();

    assertThat(days.subList(0, 8)).extracting(Day::tooltipAlign).containsOnly(TooltipAlign.START);
    assertThat(days.subList(8, 32)).extracting(Day::tooltipAlign).containsOnly(TooltipAlign.MIDDLE);
    assertThat(days.subList(32, 40)).extracting(Day::tooltipAlign).containsOnly(TooltipAlign.END);
  }

  @Test
  void dayWithoutUnitsIsNotTradedWhetherAbsentOrZero() {
    List<LocalDate> days = weekdays(3);
    DailyVolumes volumes =
        new DailyVolumes(days, Map.of(days.get(0), BigInteger.TEN, days.get(1), BigInteger.ZERO));

    TradingChart chart = volumeChart(volumes, null);

    assertThat(chart.days()).extracting(Day::traded).containsExactly(true, false, false);
    for (Day idle : chart.days().subList(1, 3)) {
      assertThat(idle.units()).isZero();
      assertThat(idle.barHeightPercent()).isEqualTo(new BigDecimal("0.00"));
      assertThat(idle.aboveCap()).isFalse();
      assertThat(idle.topRank()).isNull();
      assertThat(idle.labelRow()).isNull();
      assertThat(idle.phoneLabel()).isFalse();
      assertThat(idle.monthLabel()).isNull();
      assertThat(idle.phoneMonthLabel()).isNull();
    }
    assertThat(chart.tiles().daysTraded())
        .isEqualTo(new TradingChart.DaysTraded(1, 3, days.get(0)));
  }

  // U-SCR-80: volume scale

  /** Units are 1 to n, so the value at a rank is the rank. */
  @ParameterizedTest(name = "{0} traded days: cap {1}, typical {2}, {3} above the cap")
  @CsvSource({"1, 1, 1, 0", "2, 2, 1, 0", "19, 19, 10, 0", "20, 19, 10, 1", "250, 238, 125, 12"})
  void capAndTypicalAreNearestRanksOfTradedDays(int traded, int cap, int typical, int above) {
    // An idle day after each traded one must not count
    int[] units = new int[traded * 2];
    IntStream.range(0, traded).forEach(index -> units[index * 2] = index + 1);

    TradingChart chart = volumeChart(volumes(YEAR_END, units), null);

    BigDecimal typicalHeight = MarketDayAxis.percentOf(decimal(typical), decimal(cap));
    assertThat(chart.volume())
        .isEqualTo(
            new TradingChart.Volume(
                units(cap), new TradingChart.TypicalDay(units(typical), typicalHeight)));
    assertThat(chart.tiles().bondsTraded())
        .isEqualTo(new TradingChart.BondsTraded(units(traded * (traded + 1) / 2), units(typical)));
    assertThat(chart.days()).filteredOn(Day::aboveCap).hasSize(above);
  }

  @Test
  void barAboveTheCapIsFullAndMarkedAndOneAtTheCapIsOnlyFull() {
    // 20 traded days, so the cap is the 19th value
    int[] units = new int[20];
    Arrays.fill(units, 3);
    units[4] = 8;
    units[5] = 1_000;

    TradingChart chart = volumeChart(volumes(YEAR_END, units), null);

    assertThat(chart.volume().cap()).isEqualTo(units(8));
    Day atCap = chart.days().get(4);
    assertThat(atCap.barHeightPercent()).isEqualTo(new BigDecimal("100.00"));
    assertThat(atCap.aboveCap()).isFalse();
    assertThat(atCap.topRank()).isNull();
    Day aboveCap = chart.days().get(5);
    assertThat(aboveCap.barHeightPercent()).isEqualTo(new BigDecimal("100.00"));
    assertThat(aboveCap.aboveCap()).isTrue();
    assertThat(aboveCap.topRank()).isEqualTo(1);
    assertThat(aboveCap.units()).isEqualTo(units(1_000));
    assertThat(chart.days().get(0).barHeightPercent()).isEqualTo(new BigDecimal("37.50"));
  }

  @Test
  void ranksOnlyTheThreeLargestAboveCapDaysAndTheLaterFirstOnTies() {
    // 100 traded days: the cap is the 95th value, 1, and five days are above it
    int[] units = new int[100];
    Arrays.fill(units, 1);
    units[10] = 50;
    units[11] = 90;
    units[12] = 50;
    units[40] = 50;
    units[41] = 20;

    List<Day> days = volumeChart(volumes(YEAR_END, units), null).days();

    assertThat(days).filteredOn(Day::aboveCap).hasSize(5);
    Map<Integer, Integer> ranks = new HashMap<>();
    for (int index = 0; index < days.size(); index++) {
      Integer rank = days.get(index).topRank();
      if (rank != null) {
        ranks.put(index, rank);
      }
    }
    assertThat(ranks).containsExactlyInAnyOrderEntriesOf(Map.of(11, 1, 40, 2, 12, 3));
  }

  @Test
  void unitsBeyondLongRangeStayExact() {
    BigInteger huge = new BigInteger("123456789012345678901234567890");
    DailyVolumes volumes = new DailyVolumes(List.of(YEAR_END), Map.of(YEAR_END, huge));

    TradingChart chart = volumeChart(volumes, null);

    assertThat(chart.tiles().bondsTraded()).isEqualTo(new TradingChart.BondsTraded(huge, huge));
    assertThat(chart.days().getFirst().barHeightPercent()).isEqualTo(new BigDecimal("100.00"));
  }

  @Test
  void windowWithoutMarketDaysHasNoDaysAndNoScale() {
    TradingChart chart = volumeChart(new DailyVolumes(List.of(), Map.of()), null);

    assertThat(chart)
        .isEqualTo(
            new TradingChart(
                false,
                new BigDecimal("0.00"),
                List.of(),
                new TradingChart.Tiles(
                    new TradingChart.BondsTraded(BigInteger.ZERO, null),
                    new TradingChart.DaysTraded(0, 0, null)),
                new TradingChart.Volume(null, null),
                null));
  }

  @Test
  void windowWithoutTradedDayKeepsItsDaysAndHasNoScale() {
    TradingChart chart =
        volumeChart(volumes(YEAR_END, 0, 0), new VolumeRange(BigInteger.ONE, null));

    assertThat(chart.hasTrade()).isFalse();
    assertThat(chart.slotPercent()).isEqualTo(new BigDecimal("50.00"));
    assertThat(chart.days()).hasSize(2).noneMatch(Day::traded);
    assertThat(chart.days()).extracting(Day::barHeightPercent).containsOnly(new BigDecimal("0.00"));
    assertThat(chart.volume()).isEqualTo(new TradingChart.Volume(null, null));
    assertThat(chart.tiles())
        .isEqualTo(
            new TradingChart.Tiles(
                new TradingChart.BondsTraded(BigInteger.ZERO, null),
                new TradingChart.DaysTraded(0, 2, null)));
    assertThat(chart.sizeFilter()).isEqualTo(new TradingChart.SizeFilter(0, 0));
  }

  // U-SCR-82: labels

  @ParameterizedTest(name = "{0} market days label every {1}th traded day")
  @CsvSource({"5, 1", "22, 1", "70, 1", "71, 2", "126, 2", "250, 4"})
  void dayLabelsAlternateBetweenTwoRowsWithoutCrowding(int marketDays, int step) {
    List<Day> days = volumeChart(everyDayTraded(marketDays), null).days();

    Map<LabelRow, Integer> lastInRow = new HashMap<>();
    LabelRow expected = LabelRow.TOP;
    for (int index = 0; index < days.size(); index++) {
      LabelRow row = days.get(index).labelRow();
      if (index % step != 0) {
        assertThat(row).as("day %s", index).isNull();
        continue;
      }
      assertThat(row).as("day %s", index).isEqualTo(expected);
      Integer previous = lastInRow.put(expected, index);
      if (previous != null) {
        assertThat(index - previous).isGreaterThanOrEqualTo(2 * step);
      }
      expected = expected == LabelRow.TOP ? LabelRow.BOTTOM : LabelRow.TOP;
    }
  }

  @Test
  void dayLabelsCountTradedDaysOnly() {
    // 71 market days, so every other traded day; days 0, 3, 4 and 9 are traded
    int[] units = new int[71];
    units[0] = units[3] = units[4] = units[9] = 1;

    List<Day> days = volumeChart(volumes(YEAR_END, units), null).days();

    assertThat(indexes(days, day -> day.labelRow() != null)).containsExactly(0, 4);
    assertThat(days.get(0).labelRow()).isEqualTo(LabelRow.TOP);
    assertThat(days.get(4).labelRow()).isEqualTo(LabelRow.BOTTOM);
  }

  @Test
  void phoneLabelsTheFirstTradedDayOfEachWeekAcrossTheYearEnd() {
    // Monday 21 December 2026 to Friday 8 January 2027; 21 December is idle
    LocalDate last = LocalDate.parse("2027-01-08");
    int[] units = new int[15];
    Arrays.fill(units, 1);
    units[0] = 0;

    List<Day> days = volumeChart(volumes(last, units), null).days();

    // 1 January belongs to the week of 28 December
    assertThat(days)
        .filteredOn(Day::phoneLabel)
        .extracting(Day::date)
        .containsExactly(
            LocalDate.parse("2026-12-22"),
            LocalDate.parse("2026-12-28"),
            LocalDate.parse("2027-01-04"));
  }

  @Test
  void phoneLabelsOnlyTheFridayBeforeTheFollowingMonday() {
    // Friday 4 to Thursday 31 December 2026: 20 market days, so labels are at least 2 apart
    int[] units = new int[20];
    Arrays.fill(units, 1);

    List<Day> days = volumeChart(volumes(YEAR_END, units), null).days();

    assertThat(days.get(0).date().getDayOfWeek()).isEqualTo(DayOfWeek.FRIDAY);
    assertThat(indexes(days, Day::phoneLabel)).containsExactly(0, 6, 11, 16);
  }

  @ParameterizedTest(name = "{0} market days")
  @ValueSource(ints = {5, 22, 70, 71, 126, 250})
  void phoneLabelsKeepTheirLeastDistance(int marketDays) {
    List<Integer> labelled =
        indexes(volumeChart(everyDayTraded(marketDays), null).days(), Day::phoneLabel);

    assertThat(labelled).isNotEmpty().startsWith(0);
    for (int index = 1; index < labelled.size(); index++) {
      assertThat((labelled.get(index) - labelled.get(index - 1)) * 100)
          .isGreaterThanOrEqualTo(7 * marketDays);
    }
  }

  @Test
  void phoneLabelsCountOnlyWeeksWithTrades() {
    // 75 market days from Friday 18 September 2026, so every other week that has a trade
    int[] units = new int[75];
    // Weeks of 21 September, 5 October (the week between is idle), 12 October and 19 October
    units[1] = units[11] = units[16] = units[21] = 1;

    List<Day> days = volumeChart(volumes(YEAR_END, units), null).days();

    assertThat(days.get(1).date()).isEqualTo(LocalDate.parse("2026-09-21"));
    assertThat(indexes(days, Day::phoneLabel)).containsExactly(1, 16);
  }

  @Test
  void monthLabelsOfSixMonthsFitWidePlotAndPhone() {
    List<Day> days = volumeChart(everyDayTraded(126), null).days();

    assertThat(days.getFirst().date()).isEqualTo(LocalDate.parse("2026-07-09"));
    assertThat(labelsByMonth(days, Day::monthLabel))
        .containsExactly(
            Map.entry(Month.JULY, MonthLabel.START),
            Map.entry(Month.AUGUST, MonthLabel.START),
            Map.entry(Month.SEPTEMBER, MonthLabel.START),
            Map.entry(Month.OCTOBER, MonthLabel.START),
            Map.entry(Month.NOVEMBER, MonthLabel.START),
            Map.entry(Month.DECEMBER, MonthLabel.START));
    assertThat(labelsByMonth(days, Day::phoneMonthLabel))
        .containsExactly(
            Map.entry(Month.AUGUST, MonthLabel.START),
            Map.entry(Month.OCTOBER, MonthLabel.START),
            Map.entry(Month.DECEMBER, MonthLabel.END));
  }

  @Test
  void monthLabelsOfTwelveMonthsAreComparedWithTheLastKeptOne() {
    List<Day> days = volumeChart(everyDayTraded(250), null).days();

    assertThat(days.getFirst().date()).isEqualTo(LocalDate.parse("2026-01-16"));
    assertThat(labelsByMonth(days, Day::monthLabel))
        .containsExactly(
            Map.entry(Month.FEBRUARY, MonthLabel.START),
            Map.entry(Month.APRIL, MonthLabel.START),
            Map.entry(Month.JUNE, MonthLabel.START),
            Map.entry(Month.AUGUST, MonthLabel.START),
            Map.entry(Month.OCTOBER, MonthLabel.START),
            Map.entry(Month.DECEMBER, MonthLabel.END));
    assertThat(labelsByMonth(days, Day::phoneMonthLabel))
        .containsExactly(
            Map.entry(Month.MARCH, MonthLabel.START),
            Map.entry(Month.JUNE, MonthLabel.START),
            Map.entry(Month.DECEMBER, MonthLabel.END));
  }

  // U-SCR-83: size range

  @Test
  void sizeRangeMarksTradedDaysOnlyWithItsEndsIncluded() {
    VolumeRange range = new VolumeRange(units(10), units(20));

    TradingChart chart = volumeChart(volumes(YEAR_END, 9, 10, 0, 20, 21), range);

    assertThat(chart.days())
        .extracting(Day::outsideRange)
        .containsExactly(true, false, null, false, true);
    assertThat(chart.sizeFilter()).isEqualTo(new TradingChart.SizeFilter(2, 4));
  }

  @Test
  void sizeRangeChangesNoBarTileCapOrMedian() {
    DailyVolumes volumes = everyDayTraded(40);

    TradingChart plain = volumeChart(volumes, null);
    TradingChart filtered = volumeChart(volumes, new VolumeRange(null, units(5)));

    assertThat(plain.sizeFilter()).isNull();
    assertThat(plain.days()).extracting(Day::outsideRange).containsOnlyNulls();
    assertThat(filtered.sizeFilter()).isEqualTo(new TradingChart.SizeFilter(5, 40));
    assertThat(filtered)
        .usingRecursiveComparison()
        .ignoringFields("sizeFilter", "days.outsideRange")
        .isEqualTo(plain);
  }

  private static TradingChart volumeChart(DailyVolumes volumes, @Nullable VolumeRange range) {
    return TradingChart.of(volumes, Map.of(), VolumeScope.BOND, range);
  }

  /** The market days are the weekdays ending on a day; each has the units at its index. */
  private static DailyVolumes volumes(LocalDate last, int... units) {
    List<LocalDate> days = weekdays(last, units.length);
    Map<LocalDate, BigInteger> unitsByDay = new HashMap<>();
    for (int index = 0; index < units.length; index++) {
      if (units[index] > 0) {
        unitsByDay.put(days.get(index), units(units[index]));
      }
    }
    return new DailyVolumes(days, unitsByDay);
  }

  /** Weekdays to 31 December 2026 with 1, 2, 3 and so on units. */
  private static DailyVolumes everyDayTraded(int marketDays) {
    return volumes(YEAR_END, IntStream.rangeClosed(1, marketDays).toArray());
  }

  private static List<LocalDate> weekdays(int count) {
    return weekdays(YEAR_END, count);
  }

  private static List<LocalDate> weekdays(LocalDate last, int count) {
    List<LocalDate> days = new ArrayList<>();
    for (LocalDate day = last; days.size() < count; day = day.minusDays(1)) {
      if (day.getDayOfWeek().compareTo(DayOfWeek.FRIDAY) <= 0) {
        days.addFirst(day);
      }
    }
    return days;
  }

  private static List<Integer> indexes(List<Day> days, Predicate<Day> chosen) {
    return IntStream.range(0, days.size())
        .filter(index -> chosen.test(days.get(index)))
        .boxed()
        .toList();
  }

  private static Map<Month, MonthLabel> labelsByMonth(
      List<Day> days, Function<Day, @Nullable MonthLabel> label) {
    Map<Month, MonthLabel> labels = new LinkedHashMap<>();
    for (Day day : days) {
      MonthLabel monthLabel = label.apply(day);
      if (monthLabel != null) {
        labels.put(day.date().getMonth(), monthLabel);
      }
    }
    return labels;
  }

  private static BigInteger units(int units) {
    return BigInteger.valueOf(units);
  }

  private static BigDecimal decimal(int value) {
    return BigDecimal.valueOf(value);
  }
}
