package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigInteger;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * A row's traded volume for every {@link VolumePeriod} (LLD section 20.6): the sum of {@code
 * traded_volume}, in bond units, over its BSE summaries in the period's window. A null volume adds
 * nothing, and a period without a summary has {@code 0}.
 *
 * @param byPeriod the sum for each period; unmodifiable
 */
public record TradedVolumes(Map<VolumePeriod, BigInteger> byPeriod) {

  /**
   * Keeps an unmodifiable copy of the sums.
   *
   * @throws IllegalArgumentException if a period has no sum or a sum is negative
   */
  public TradedVolumes {
    EnumMap<VolumePeriod, BigInteger> sums = new EnumMap<>(VolumePeriod.class);
    sums.putAll(byPeriod);
    if (sums.size() != VolumePeriod.values().length) {
      throw new IllegalArgumentException("Traded volumes must have a sum for every period");
    }
    if (sums.values().stream().anyMatch(sum -> sum.signum() < 0)) {
      throw new IllegalArgumentException("Traded volumes must not be negative");
    }
    byPeriod = Collections.unmodifiableMap(sums);
  }

  /** Returns the summed volume of one period, never negative. */
  public BigInteger forPeriod(VolumePeriod period) {
    // The constructor guarantees a sum for every period.
    return Objects.requireNonNull(byPeriod.get(period));
  }
}
