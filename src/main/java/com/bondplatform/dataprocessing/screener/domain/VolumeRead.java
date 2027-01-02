package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import java.util.Map;

/**
 * What one read of a volume window found (LLD section 20.13, decision 0045).
 *
 * @param volumes the market days and the chosen bonds' units on each
 * @param trades the stored trading of the one bond asked for, by trade date; empty when none was
 */
public record VolumeRead(DailyVolumes volumes, Map<LocalDate, DailyTrade> trades) {

  /** Keeps an unmodifiable copy of the trades. */
  public VolumeRead {
    trades = Map.copyOf(trades);
  }
}
