package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.domain.DatedVolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.LiquidityStatistics;
import com.bondplatform.dataprocessing.screener.domain.TradingChart;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.VolumeRange;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.screener.domain.VolumeSeries;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The body of {@code GET /v1/screener/bonds/{isin}/volumes} (LLD section 20.13, decision 0015):
 * every bar's units and drawn height, the total and the usual range, so the site only renders.
 * {@code statistics} is the window's liquidity statistics (decision 0016), written as the domain
 * holds them. Since decision 0018, {@code period} is {@code null} for chosen days, {@code lastDay}
 * closes the window, and with a range of the reader's own each bar says whether it is within it.
 * {@code chart} is the daily trading chart (decision 0045), {@code null} for week and month bars.
 */
record ScreenerVolumesResponse(
    LocalDate latestTradeDate,
    LocalDate asOfDate,
    VolumeScope scope,
    @Nullable String period,
    VolumeBucket bucket,
    LocalDate firstDay,
    LocalDate lastDay,
    int bondCount,
    BigInteger totalUnits,
    List<Bar> bars,
    @Nullable Band band,
    @Nullable Range range,
    LiquidityStatistics statistics,
    @Nullable TradingChartResponse chart) {

  /** Maps a dated series. */
  static ScreenerVolumesResponse of(DatedVolumeSeries dated, @Nullable VolumeRange range) {
    VolumeSeries series = dated.series();
    VolumeSeries.Band band = series.band();
    VolumePeriod period = dated.period();
    TradingChart chart = dated.chart();
    return new ScreenerVolumesResponse(
        dated.latestTradeDate(),
        dated.asOfDate(),
        dated.scope(),
        period == null ? null : period.wireName(),
        dated.bucket(),
        dated.firstDay(),
        dated.lastDay(),
        dated.bondCount(),
        series.totalUnits(),
        series.bars().stream()
            .map(
                bar ->
                    new Bar(
                        bar.firstDay(),
                        bar.lastDay(),
                        bar.units(),
                        bar.heightPercent(),
                        range == null ? null : range.contains(bar.units())))
            .toList(),
        band == null
            ? null
            : new Band(band.low(), band.high(), band.lowPercent(), band.highPercent()),
        range == null
            ? null
            : new Range(
                range.min(),
                range.max(),
                (int) series.bars().stream().filter(bar -> range.contains(bar.units())).count(),
                series.bars().size()),
        dated.statistics(),
        chart == null ? null : TradingChartResponse.of(chart));
  }

  /** One bar: its market days, the units traded on them and its height as a percentage. */
  record Bar(
      LocalDate firstDay,
      LocalDate lastDay,
      BigInteger units,
      int heightPercent,
      @Nullable Boolean inRange) {}

  /** The reader's range as asked, how many bars are within it, and how many bars there are. */
  record Range(@Nullable BigInteger min, @Nullable BigInteger max, int barsInRange, int barCount) {}

  /** The 25th to 75th percentile of the bars' units, with their heights. */
  record Band(BigInteger low, BigInteger high, int lowPercent, int highPercent) {}
}
