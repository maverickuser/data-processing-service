package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;

/**
 * A volume series with what it covers (LLD section 20.13, decision 0015).
 *
 * @param latestTradeDate the copy's anchor date: the window's last day
 * @param asOfDate the copy's as-of date
 * @param scope whose trading is summed
 * @param period the window's length, ending on the anchor date
 * @param bucket the bar length
 * @param firstDay the window's first calendar day
 * @param bondCount the bonds summed: 1, or the issuer's bonds in the copy
 * @param series the bars, total and band
 * @param statistics how often the bonds traded over the window (decision 0016), from the same daily
 *     volumes as the bars
 */
public record DatedVolumeSeries(
    LocalDate latestTradeDate,
    LocalDate asOfDate,
    VolumeScope scope,
    VolumePeriod period,
    VolumeBucket bucket,
    LocalDate firstDay,
    int bondCount,
    VolumeSeries series,
    LiquidityStatistics statistics) {}
