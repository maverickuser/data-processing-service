package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Instant;
import java.util.Collection;

/**
 * Where the yield records are kept (LLD sections 22.1 and 24.7). Both methods run inside the
 * caller's transaction.
 */
public interface BondYieldStore {

  /**
   * Inserts the records, or replaces the stored record of the same {@code (isin, trade_date,
   * exchange_name)}, in key order so concurrent writers lock rows in one order.
   *
   * @param records the records, at most one per key
   * @param computedAt the time stored as {@code computed_at} in every record
   */
  void upsert(Collection<BondYieldRecord> records, Instant computedAt);

  /**
   * Locks the security's row {@code FOR UPDATE}, waiting for a writer that holds it, so that the
   * inputs read afterwards include everything that writer committed. The lock lasts until the
   * caller's transaction ends.
   *
   * @param isin the bond
   * @return whether the security exists
   */
  boolean lockSecurity(Isin isin);
}
