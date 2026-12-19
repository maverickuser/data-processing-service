package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigInteger;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Test case U-SCR-25, decision 0016 (AC-6 as amended at G2): liquidity statistics count market
 * days, days traded and the longest run without a trade from the first traded day, and treat a
 * window where nothing traded as idle throughout.
 */
class LiquidityStatisticsTest {

  private static final List<LocalDate> SIXTY_DAYS = weekdays(LocalDate.parse("2026-01-05"), 60);

  @Test
  void everyDayTradedHasNoGapAndStartsOnTheFirstMarketDay() {
    List<LocalDate> days = SIXTY_DAYS.subList(0, 5);

    LiquidityStatistics statistics = LiquidityStatistics.of(tradedOn(days, days));

    assertThat(statistics).isEqualTo(new LiquidityStatistics(days.get(0), 5, 5, 0, days.get(4)));
  }

  @Test
  void bondFirstTradedLateIsNotIdleBeforeItsFirstTrade() {
    // First traded on the 40th of 60 market days, then every day but the 50th
    List<LocalDate> traded = new ArrayList<>(SIXTY_DAYS.subList(39, 60));
    traded.remove(SIXTY_DAYS.get(49));

    LiquidityStatistics statistics = LiquidityStatistics.of(tradedOn(SIXTY_DAYS, traded));

    assertThat(statistics)
        .isEqualTo(new LiquidityStatistics(SIXTY_DAYS.get(39), 21, 20, 1, SIXTY_DAYS.get(59)));
  }

  @Test
  void nothingTradedIsIdleForTheWholeWindow() {
    LiquidityStatistics statistics = LiquidityStatistics.of(tradedOn(SIXTY_DAYS, List.of()));

    assertThat(statistics).isEqualTo(new LiquidityStatistics(null, 60, 0, 60, null));
  }

  @Test
  void dayWithZeroUnitsAndAbsentDayAreBothNotTraded() {
    List<LocalDate> days = SIXTY_DAYS.subList(0, 4);
    Map<LocalDate, BigInteger> units =
        Map.of(
            days.get(0), BigInteger.TEN, days.get(1), BigInteger.ZERO, days.get(3), BigInteger.ONE);

    LiquidityStatistics statistics = LiquidityStatistics.of(new DailyVolumes(days, units));

    assertThat(statistics).isEqualTo(new LiquidityStatistics(days.get(0), 4, 2, 2, days.get(3)));
  }

  @Test
  void longestOfSeveralGapsWinsAndGapOpenAtTheEndCounts() {
    List<LocalDate> days = SIXTY_DAYS.subList(0, 12);
    // Gaps of 2 (days 1-2), 3 (days 4-6), then one open from day 8 to the last, of 4
    List<LocalDate> traded = List.of(days.get(0), days.get(3), days.get(7));

    LiquidityStatistics statistics = LiquidityStatistics.of(tradedOn(days, traded));

    assertThat(statistics).isEqualTo(new LiquidityStatistics(days.get(0), 12, 3, 4, days.get(7)));
  }

  @Test
  void longestGapBetweenTradesWinsOverShorterOpenOne() {
    List<LocalDate> days = SIXTY_DAYS.subList(0, 8);
    List<LocalDate> traded = List.of(days.get(1), days.get(6));

    LiquidityStatistics statistics = LiquidityStatistics.of(tradedOn(days, traded));

    assertThat(statistics).isEqualTo(new LiquidityStatistics(days.get(1), 7, 2, 4, days.get(6)));
  }

  @Test
  void unitsBeyondLongRangeCountAsTraded() {
    List<LocalDate> days = SIXTY_DAYS.subList(0, 1);
    BigInteger huge = BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE);

    LiquidityStatistics statistics =
        LiquidityStatistics.of(new DailyVolumes(days, Map.of(days.get(0), huge)));

    assertThat(statistics).isEqualTo(new LiquidityStatistics(days.get(0), 1, 1, 0, days.get(0)));
  }

  @Test
  void noMarketDayGivesZerosAndNoDays() {
    LiquidityStatistics statistics = LiquidityStatistics.of(new DailyVolumes(List.of(), Map.of()));

    assertThat(statistics).isEqualTo(new LiquidityStatistics(null, 0, 0, 0, null));
  }

  @Test
  void rejectsNegativeCountsAndOnlyOneTradedDay() {
    LocalDate day = SIXTY_DAYS.get(0);
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new LiquidityStatistics(day, -1, 0, 0, day));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new LiquidityStatistics(day, 1, -1, 0, day));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new LiquidityStatistics(day, 1, 1, -1, day));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new LiquidityStatistics(day, 1, 1, 0, null));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new LiquidityStatistics(null, 1, 1, 0, day));
  }

  private static DailyVolumes tradedOn(List<LocalDate> marketDays, List<LocalDate> traded) {
    Map<LocalDate, BigInteger> units = new HashMap<>();
    for (LocalDate day : traded) {
      units.put(day, BigInteger.valueOf(100));
    }
    return new DailyVolumes(marketDays, units);
  }

  private static List<LocalDate> weekdays(LocalDate start, int count) {
    List<LocalDate> days = new ArrayList<>();
    for (LocalDate day = start; days.size() < count; day = day.plusDays(1)) {
      if (day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY) {
        days.add(day);
      }
    }
    return List.copyOf(days);
  }
}
