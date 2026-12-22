package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;

/** Reads what the bond details need beyond a screener row (LLD section 20.12, decision 0014). */
public interface BondDetailSource {

  /**
   * Reads one security's details, collateral assets, scheduled cash flows, yield record and, since
   * decision 0024, bond page fields and guarantees in one read-only transaction, so they show one
   * moment.
   *
   * @param isin the security, which is in the screener copy
   * @param tradeDate the bond's last trade date in the copy, whose BSE yield record is read
   * @return its values; all {@code null} or empty when the security is no longer stored
   * @throws org.springframework.dao.DataAccessException when reading the database fails
   */
  BondDetailFacts read(Isin isin, LocalDate tradeDate);
}
