package com.bondplatform.dataprocessing.screener.application;

/**
 * Reads the data generation, the counter that changes when stored values were recomputed (decision
 * 0033; LLD section 20.9).
 */
public interface DataGenerationSource {

  /**
   * Returns the current data generation.
   *
   * @throws org.springframework.dao.DataAccessException when it cannot be read, a missing row
   *     included
   */
  long current();
}
