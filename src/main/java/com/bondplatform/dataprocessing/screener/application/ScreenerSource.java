package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import java.time.LocalDate;

/** Reads the raw values of a screener copy from the database (LLD section 20.9). */
public interface ScreenerSource {

  /**
   * Reads the anchor date, every universe security and its current ratings in one read-only
   * transaction, so every value shows one moment. Without any BSE summary the load has no anchor
   * and no rows.
   *
   * @param asOfDate the copy's as-of date, from which each security's interest dates are chosen
   * @return the raw values of the copy
   * @throws org.springframework.dao.DataAccessException when a statement fails or times out, a row
   *     cannot be read into its values, or the transaction cannot begin, commit or roll back; every
   *     failure of reading the database is of this type
   */
  ScreenerLoad load(LocalDate asOfDate);
}
