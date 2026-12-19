package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.domain.DatedVolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.LiquidityStatistics;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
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
 * holds them.
 */
record ScreenerVolumesResponse(
    LocalDate latestTradeDate,
    LocalDate asOfDate,
    VolumeScope scope,
    String period,
    VolumeBucket bucket,
    LocalDate firstDay,
    int bondCount,
    BigInteger totalUnits,
    List<Bar> bars,
    @Nullable Band band,
    LiquidityStatistics statistics) {

  /** Maps a dated series. */
  static ScreenerVolumesResponse of(DatedVolumeSeries dated) {
    VolumeSeries series = dated.series();
    VolumeSeries.Band band = series.band();
    return new ScreenerVolumesResponse(
        dated.latestTradeDate(),
        dated.asOfDate(),
        dated.scope(),
        dated.period().wireName(),
        dated.bucket(),
        dated.firstDay(),
        dated.bondCount(),
        series.totalUnits(),
        series.bars().stream()
            .map(bar -> new Bar(bar.firstDay(), bar.lastDay(), bar.units(), bar.heightPercent()))
            .toList(),
        band == null
            ? null
            : new Band(band.low(), band.high(), band.lowPercent(), band.highPercent()),
        dated.statistics());
  }

  /** One bar: its market days, the units traded on them and its height as a percentage. */
  record Bar(LocalDate firstDay, LocalDate lastDay, BigInteger units, int heightPercent) {}

  /** The 25th to 75th percentile of the bars' units, with their heights. */
  record Band(BigInteger low, BigInteger high, int lowPercent, int highPercent) {}
}
