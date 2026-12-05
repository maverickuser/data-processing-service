package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.IssuerGroup;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One page of the screener bond list (LLD section 20.7), with the dates of the copy it was read
 * from.
 *
 * @param latestTradeDate the serving copy's anchor date, or {@code null} when it had none
 * @param asOfDate the serving copy's as-of date
 * @param volumePeriod the request's volume period
 * @param items the rows in sort order; empty in group mode
 * @param groups the issuer groups in sort order in group mode, otherwise {@code null}
 * @param nextToken the token of the next page, at most {@code PageToken.MAX_LENGTH} characters, or
 *     {@code null} on the last page
 */
public record ScreenerBondList(
    @Nullable LocalDate latestTradeDate,
    LocalDate asOfDate,
    VolumePeriod volumePeriod,
    List<ScreenerBond> items,
    @Nullable List<IssuerGroup> groups,
    @Nullable String nextToken) {

  /** Keeps unmodifiable copies of the lists. */
  public ScreenerBondList {
    items = List.copyOf(items);
    groups = groups == null ? null : List.copyOf(groups);
  }
}
