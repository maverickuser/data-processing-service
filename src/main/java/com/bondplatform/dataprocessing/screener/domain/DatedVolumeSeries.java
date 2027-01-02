package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * A volume series with what it covers (LLD section 20.13, decision 0015).
 *
 * @param latestTradeDate the copy's anchor date, where a period's window ends
 * @param asOfDate the copy's as-of date
 * @param scope whose trading is summed
 * @param period the window's length ending on the anchor date, or {@code null} for chosen days
 * @param bucket the bar length
 * @param firstDay the window's first calendar day
 * @param lastDay the window's last calendar day
 * @param bondCount the bonds summed: 1, or the issuer's bonds in the copy
 * @param series the bars, total and band
 * @param statistics how often the bonds traded over the window (decision 0016), from the same daily
 *     volumes as the bars
 * @param chart the daily trading chart (decision 0045), or {@code null} unless the bars are days
 */
public record DatedVolumeSeries(
    LocalDate latestTradeDate,
    LocalDate asOfDate,
    VolumeScope scope,
    @Nullable VolumePeriod period,
    VolumeBucket bucket,
    LocalDate firstDay,
    LocalDate lastDay,
    int bondCount,
    VolumeSeries series,
    LiquidityStatistics statistics,
    @Nullable TradingChart chart) {}
