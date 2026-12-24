package com.bondplatform.dataprocessing.publication.application;

import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Instant;
import java.util.List;

/**
 * What the reported-trades publication asks, in its own transaction and after its upsert, to review
 * the price basis of the file's tracked bonds (LLD sections 26.1 and 26.6). Declared here so that
 * {@code publication} names no {@code bondyield} type; {@code bondyield} implements it.
 */
public interface PriceBasisReviewer {

  /**
   * Reviews the price basis of each listed bond that has a BSE summary; a bond without one is left
   * alone. The caller holds the listed bonds' row locks. A database failure propagates and fails
   * the caller's transaction.
   *
   * @param isins the locked ISINs, in ISIN order
   * @param now the transaction's time
   * @return the records a basis change recomputed per outcome, with the decisions in force and the
   *     changes made ({@link
   *     com.bondplatform.dataprocessing.publication.domain.YieldCounts#basis}), and the review's
   *     milliseconds
   */
  YieldWrite reviewFor(List<Isin> isins, Instant now);
}
