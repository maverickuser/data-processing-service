package com.bondplatform.dataprocessing.screener.application;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;

/**
 * The screener copy could not be loaded because reading the database failed or timed out (LLD
 * section 20.9). It is transient: the holder keeps no stale copy, so the next call that finds the
 * copy due loads again, and a screener request that meets it answers {@code 503} with {@code
 * Retry-After}.
 */
public final class ScreenerCopyUnavailableException extends TransientDataAccessResourceException {

  /** Wraps the failure of the load; its message names no stored value. */
  public ScreenerCopyUnavailableException(DataAccessException cause) {
    super("The screener copy could not be loaded", cause);
  }
}
