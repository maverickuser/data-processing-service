package com.bondplatform.dataprocessing.publication.application;

import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Instant;

/**
 * What the NSDL publication calls, in its own transaction, when a request changed a yield input
 * (LLD sections 24.1 and 24.7). Declared here so that {@code publication} names no {@code
 * bondyield} type; {@code bondyield} implements it.
 */
public interface SecurityYieldRecomputer {

  /**
   * Recomputes the records of the bond's BSE summaries inside the recompute window. A database
   * failure propagates and fails the caller's transaction; a defect in a calculation does not.
   *
   * @param isin the bond, whose security row the caller has locked
   * @param now the transaction's time, stored as the records' {@code computed_at}
   * @return the number of records written per headline outcome
   */
  YieldCounts recomputeFor(Isin isin, Instant now);
}
