package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.Map;

/**
 * What one {@link ReviewPriceBases#review} returned (LLD section 26.6, step 3).
 *
 * @param decisions the decision in force for each reviewed bond; a listed bond without a BSE
 *     summary has none
 * @param counts the decisions per basis and source, per change, and the summaries recomputed
 * @param recomputed the records a basis change recomputed, per headline outcome
 */
public record PriceBasisReview(
    Map<Isin, PriceBasisDecision> decisions, PriceBasisCounts counts, YieldCounts recomputed) {

  /** Copies the decisions. */
  public PriceBasisReview {
    decisions = Map.copyOf(decisions);
  }

  /** Returns the records the review recomputed, with its counts, for the caller's own counts. */
  public YieldCounts written() {
    return recomputed.withBasis(counts);
  }

  /** Whether the review changed a reviewed bond's basis, so it recomputed the bond's summaries. */
  public boolean basisChanged() {
    return counts.byChange().containsKey("BASIS_CHANGED");
  }
}
