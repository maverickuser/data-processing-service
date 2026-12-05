package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import org.jspecify.annotations.Nullable;

/**
 * Answers {@code GET /v1/screener/facets} (LLD section 20.8) over the execution environment's copy,
 * so a facets response and a list response served by one copy always agree.
 */
public class GetScreenerFacets {

  private final ScreenerCopyHolder holder;

  /** Creates the use case over the environment's holder. */
  public GetScreenerFacets(ScreenerCopyHolder holder) {
    this.holder = holder;
  }

  /**
   * Counts the facets of a request.
   *
   * @param filters the request's filters
   * @param issuerSearch the {@code issuerSearch} text, at most 64 characters, or {@code null}
   * @return the counts with the copy's anchor and as-of dates; the as-of date is the one the rows'
   *     matured flags were derived with
   * @throws ScreenerCopyUnavailableException when the copy is due and its load fails
   */
  public DatedScreenerFacets facets(ScreenerFilters filters, @Nullable String issuerSearch) {
    ScreenerCopy copy = holder.current().copy();
    ScreenerFacets facets = ScreenerFacets.of(copy.rows(), filters, copy.asOfDate(), issuerSearch);
    return new DatedScreenerFacets(copy.anchorDate(), copy.asOfDate(), facets);
  }
}
