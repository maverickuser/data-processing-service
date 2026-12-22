package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.BondPosition;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * A bond's position in the screener list (LLD section 20.14, decision 0025) with the dates of the
 * copy it was found in.
 *
 * @param latestTradeDate the serving copy's anchor date, or {@code null} when it had none
 * @param asOfDate the serving copy's as-of date
 * @param position the bond's position, total and neighbours
 */
public record DatedBondPosition(
    @Nullable LocalDate latestTradeDate, LocalDate asOfDate, BondPosition position) {}
