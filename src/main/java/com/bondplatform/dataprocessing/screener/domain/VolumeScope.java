package com.bondplatform.dataprocessing.screener.domain;

import java.util.Arrays;
import java.util.Optional;

/** Whose trading a volume series sums (LLD section 20.13, decision 0015). */
public enum VolumeScope {
  /** The bond alone. */
  BOND,
  /** Every bond of the copy with the bond's issuer name, matured bonds included. */
  ISSUER;

  /**
   * Returns the scope a wire name names.
   *
   * @param wireName the parameter value, such as {@code ISSUER}
   * @return the scope, or empty when the name is not one
   */
  public static Optional<VolumeScope> forWireName(String wireName) {
    return Arrays.stream(values()).filter(scope -> scope.name().equals(wireName)).findFirst();
  }
}
