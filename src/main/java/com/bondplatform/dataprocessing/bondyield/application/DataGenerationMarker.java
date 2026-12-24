package com.bondplatform.dataprocessing.bondyield.application;

/**
 * Tells the screener copies that stored values were recomputed (decision 0033; LLD section 24.8).
 */
public interface DataGenerationMarker {

  /**
   * Adds one to the data generation in its own transaction.
   *
   * @return the new value
   * @throws org.springframework.dao.DataAccessException when the counter was not advanced, an
   *     update of no row included
   */
  long advance();
}
