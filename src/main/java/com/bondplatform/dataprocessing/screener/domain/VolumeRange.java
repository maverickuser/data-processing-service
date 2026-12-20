package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigInteger;
import org.jspecify.annotations.Nullable;

/**
 * A reader's own volume range per bar (LLD section 20.13, decision 0018); at least one end is set.
 *
 * @param min the fewest units a bar needs, or {@code null} for no lower end
 * @param max the most units a bar may have, or {@code null} for no upper end
 */
public record VolumeRange(@Nullable BigInteger min, @Nullable BigInteger max) {

  /**
   * Checks the ends.
   *
   * @throws IllegalArgumentException when neither end is set, or the lower is above the upper
   */
  public VolumeRange {
    if (min == null && max == null) {
      throw new IllegalArgumentException("A range has an end");
    }
    if (min != null && max != null && min.compareTo(max) > 0) {
      throw new IllegalArgumentException("A range's lower end is not above its upper end");
    }
  }

  /** Whether a bar's units are within the range, its ends included; a bar without trades is not. */
  public boolean contains(BigInteger units) {
    return units.signum() > 0
        && (min == null || units.compareTo(min) >= 0)
        && (max == null || units.compareTo(max) <= 0);
  }
}
