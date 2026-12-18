package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.shared.domain.Isin;

/** Reads what the bond details need beyond a screener row (LLD section 20.12, decision 0014). */
public interface BondDetailSource {

  /**
   * Reads one security's details, collateral assets and scheduled cash flows in one read-only
   * transaction, so they show one moment.
   *
   * @param isin the security, which is in the screener copy
   * @return its values; all {@code null} or empty when the security is no longer stored
   * @throws org.springframework.dao.DataAccessException when reading the database fails
   */
  BondDetailFacts read(Isin isin);
}
