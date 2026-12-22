package com.bondplatform.dataprocessing.admission.application;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The ISINs to fetch again from NSDL (LLD section 25.4, decision 0026). */
public interface RefetchList {

  /** The most ISINs one page holds. */
  int PAGE_SIZE = 1_000;

  /**
   * One page of the list.
   *
   * @param done whether no ISIN follows this page
   * @param nextIsin the last ISIN of the page to continue after; {@code null} when done
   * @param isins the page's ISINs, ascending
   */
  record Page(boolean done, @Nullable Isin nextIsin, List<Isin> isins) {

    /** Copies the ISINs. */
    public Page {
      isins = List.copyOf(isins);
    }
  }

  /**
   * Returns, ascending after {@code afterIsin}, at most {@link #PAGE_SIZE} ISINs with a BSE summary
   * in the screener window and either no completed NSDL job pinned to the current NSDL source
   * contract, or neither a bond name nor a finest industry level stored.
   *
   * @param afterIsin the last ISIN already listed, or {@code null} to start at the first
   */
  Page page(@Nullable Isin afterIsin);
}
