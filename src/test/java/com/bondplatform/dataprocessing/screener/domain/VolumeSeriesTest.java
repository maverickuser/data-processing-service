package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Test case U-SCR-20, decision 0015: a volume series puts the window's market days into day, week
 * or month bars with exact units, draws each bar against the tallest and gives the usual range.
 */
class VolumeSeriesTest {

  // Thursday 2026-01-29 to Tuesday 2026-02-03; Friday 2026-01-30 has no trade by these bonds
  private static final LocalDate THU = LocalDate.parse("2026-01-29");
  private static final LocalDate FRI = LocalDate.parse("2026-01-30");
  private static final LocalDate MON = LocalDate.parse("2026-02-02");
  private static final LocalDate TUE = LocalDate.parse("2026-02-03");
  private static final DailyVolumes VOLUMES =
      new DailyVolumes(
          List.of(THU, FRI, MON, TUE),
          Map.of(THU, BigInteger.valueOf(30), MON, BigInteger.valueOf(7), TUE, BigInteger.TEN));

  @Test
  void dayBarsKeepEveryMarketDayAndQuietDaysAreZero() {
    VolumeSeries series = VolumeSeries.of(VOLUMES, VolumeBucket.DAY);

    assertThat(series.bars())
        .containsExactly(
            new VolumeSeries.Bar(THU, THU, BigInteger.valueOf(30), 100),
            new VolumeSeries.Bar(FRI, FRI, BigInteger.ZERO, 0),
            new VolumeSeries.Bar(MON, MON, BigInteger.valueOf(7), 23),
            new VolumeSeries.Bar(TUE, TUE, BigInteger.TEN, 33));
    assertThat(series.totalUnits()).isEqualTo(BigInteger.valueOf(47));
    // Nearest rank over 0, 7, 10, 30: the 1st and the 3rd value
    assertThat(series.band())
        .isEqualTo(new VolumeSeries.Band(BigInteger.ZERO, BigInteger.TEN, 0, 33));
  }

  @Test
  void weekBarsRunMondayToSundayAndSpanTheirFirstAndLastMarketDay() {
    VolumeSeries series = VolumeSeries.of(VOLUMES, VolumeBucket.WEEK);

    assertThat(series.bars())
        .containsExactly(
            new VolumeSeries.Bar(THU, FRI, BigInteger.valueOf(30), 100),
            new VolumeSeries.Bar(MON, TUE, BigInteger.valueOf(17), 56));
    assertThat(series.band())
        .isEqualTo(new VolumeSeries.Band(BigInteger.valueOf(17), BigInteger.valueOf(30), 56, 100));
  }

  @Test
  void monthBarsFollowTheCalendarMonth() {
    VolumeSeries series = VolumeSeries.of(VOLUMES, VolumeBucket.MONTH);

    assertThat(series.bars())
        .containsExactly(
            new VolumeSeries.Bar(THU, FRI, BigInteger.valueOf(30), 100),
            new VolumeSeries.Bar(MON, TUE, BigInteger.valueOf(17), 56));
  }

  /** Review R4: a week across a month end is one week bar and two month bars; Sunday stays in. */
  @Test
  void weekAcrossMonthEndDiffersFromItsMonthsAndKeepsSundaySession() {
    LocalDate tue = LocalDate.parse("2026-02-24");
    LocalDate fri = LocalDate.parse("2026-02-27");
    LocalDate sun = LocalDate.parse("2026-03-01");
    LocalDate mon = LocalDate.parse("2026-03-02");
    DailyVolumes volumes =
        new DailyVolumes(
            List.of(tue, fri, sun, mon),
            Map.of(
                tue,
                BigInteger.ONE,
                fri,
                BigInteger.TWO,
                sun,
                BigInteger.valueOf(4),
                mon,
                BigInteger.valueOf(8)));

    assertThat(VolumeSeries.of(volumes, VolumeBucket.WEEK).bars())
        .containsExactly(
            new VolumeSeries.Bar(tue, sun, BigInteger.valueOf(7), 87),
            new VolumeSeries.Bar(mon, mon, BigInteger.valueOf(8), 100));
    assertThat(VolumeSeries.of(volumes, VolumeBucket.MONTH).bars())
        .containsExactly(
            new VolumeSeries.Bar(tue, fri, BigInteger.valueOf(3), 25),
            new VolumeSeries.Bar(sun, mon, BigInteger.valueOf(12), 100));
  }

  @Test
  void windowWithoutTradesHasFlatBarsAndZeroBand() {
    VolumeSeries series =
        VolumeSeries.of(new DailyVolumes(List.of(THU, FRI), Map.of()), VolumeBucket.DAY);

    assertThat(series.bars()).extracting(VolumeSeries.Bar::heightPercent).containsExactly(0, 0);
    assertThat(series.totalUnits()).isZero();
    assertThat(series.band())
        .isEqualTo(new VolumeSeries.Band(BigInteger.ZERO, BigInteger.ZERO, 0, 0));
  }

  @Test
  void windowWithoutMarketDaysHasNoBarsAndNoBand() {
    VolumeSeries series = VolumeSeries.of(new DailyVolumes(List.of(), Map.of()), VolumeBucket.WEEK);

    assertThat(series.bars()).isEmpty();
    assertThat(series.totalUnits()).isZero();
    assertThat(series.band()).isNull();
  }

  @Test
  void unitsBeyondLongRangeStayExact() {
    BigInteger huge = new BigInteger("123456789012345678901234567890");
    VolumeSeries series =
        VolumeSeries.of(new DailyVolumes(List.of(THU), Map.of(THU, huge)), VolumeBucket.DAY);

    assertThat(series.totalUnits()).isEqualTo(huge);
    assertThat(series.bars().getFirst().heightPercent()).isEqualTo(100);
  }

  @Test
  void wireNamesAreTheConstantNamesOnly() {
    assertThat(VolumeBucket.forWireName("WEEK")).contains(VolumeBucket.WEEK);
    assertThat(VolumeBucket.forWireName("week")).isEmpty();
    assertThat(VolumeScope.forWireName("ISSUER")).contains(VolumeScope.ISSUER);
    assertThat(VolumeScope.forWireName("issuer")).isEmpty();
  }
}
