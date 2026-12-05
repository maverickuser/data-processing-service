package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The screener facets (LLD section 20.8) with the dates of the copy they were counted over.
 *
 * @param latestTradeDate the serving copy's anchor date, or {@code null} when it had none
 * @param asOfDate the serving copy's as-of date
 * @param facets the counts
 */
public record DatedScreenerFacets(
    @Nullable LocalDate latestTradeDate, LocalDate asOfDate, ScreenerFacets facets) {}
