package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * What the yield calculation reads (LLD section 24.1): a bond's stored NSDL inputs and its BSE
 * summaries. A failing read is a database failure and reaches the caller as the persistence layer's
 * exception.
 */
public interface BondYieldInputs {

  /**
   * Reads the inputs of every listed bond in two statements, one for the scheduled cash flows and
   * one for the securities.
   *
   * @param isins the bonds; duplicates are read once
   * @return one entry per listed bond; a bond with no stored security or cash flow has no cash
   *     flows and no dates
   */
  Map<Isin, YieldInputs> inputsFor(Collection<Isin> isins);

  /**
   * Reads every listed bond's evidence window in one statement (LLD section 26.6): its BSE
   * summaries with a trade date in {@code (L − 12 months, L]}, {@code L} the bond's own latest BSE
   * trade date, each with that day's reported weighted average price if one is stored.
   *
   * @param isins the bonds; duplicates are read once
   * @return one entry per listed bond, oldest day first; empty for a bond without a BSE summary
   */
  Map<Isin, List<BasisEvidenceDay>> evidenceFor(Collection<Isin> isins);

  /**
   * Reads one bond's BSE summaries, oldest first.
   *
   * @param isin the bond
   * @param fromExclusive only summaries with a later trade date, or {@code null} for all
   * @return the summaries as stored
   */
  List<YieldPrices> bseSummaries(Isin isin, @Nullable LocalDate fromExclusive);

  /**
   * Reads the ISINs that have a BSE summary, in ascending order.
   *
   * @param afterIsin only ISINs after this one, or {@code null} for all
   * @param limit the most ISINs to return, 1 or more
   * @return at most {@code limit} ISINs
   */
  List<Isin> isinsWithBseSummaries(@Nullable Isin afterIsin, int limit);

  /**
   * Reads the latest BSE trade date, the anchor of the recompute window.
   *
   * @return the date, or empty when no BSE summary is stored
   */
  Optional<LocalDate> anchorDate();
}
