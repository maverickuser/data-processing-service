package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.BondPosition;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBondMatcher;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import com.bondplatform.dataprocessing.screener.domain.SortOrder;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.Optional;

/**
 * Answers where a bond stands in the flat screener list for given filters and sort (LLD section
 * 20.14, decision 0025), for the site's Previous and Next. It reads the copy once and uses the
 * list's own matcher and comparator, so the position agrees with the list pages of the same copy.
 * No database is read beyond a due copy load.
 */
public class GetScreenerBondPosition {

  private final ScreenerCopyHolder holder;

  /** Creates the use case. */
  public GetScreenerBondPosition(ScreenerCopyHolder holder) {
    this.holder = holder;
  }

  /**
   * Returns a bond's position.
   *
   * @param isin the bond
   * @param filters the list's filters
   * @param sort the list's sort
   * @param order the list's order
   * @param period the volume period the {@code volume} sort reads
   * @return the position with the copy's dates, or empty when the bond is not a row of the copy
   * @throws ScreenerCopyUnavailableException when the copy is due and its load fails
   */
  public Optional<DatedBondPosition> find(
      Isin isin, ScreenerFilters filters, ScreenerSort sort, SortOrder order, VolumePeriod period) {
    ScreenerCopy copy = holder.current().copy();
    if (copy.rows().stream().noneMatch(bond -> bond.isin().equals(isin))) {
      return Optional.empty();
    }
    BondPosition position =
        BondPosition.of(
            copy.rows(),
            new ScreenerBondMatcher(filters, copy.asOfDate()),
            sort.comparator(order, period),
            isin);
    return Optional.of(new DatedBondPosition(copy.anchorDate(), copy.asOfDate(), position));
  }
}
