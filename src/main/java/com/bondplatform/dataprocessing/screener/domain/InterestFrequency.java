package com.bondplatform.dataprocessing.screener.domain;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * How often a row pays interest (LLD section 20.6). The constant names are the wire names of the
 * {@code interestFrequency} filter and response field, declared in the order of that allow-list
 * (LLD section 20.7). Each periodic frequency has a window of gaps, in days between consecutive
 * interest dates, that it covers; the windows absorb due dates moved to the next business day.
 */
public enum InterestFrequency {
  /** Gaps of 25 to 35 days. */
  MONTHLY(25, 35),
  /** Gaps of 85 to 97 days. */
  QUARTERLY(85, 97),
  /** Gaps of 175 to 190 days. */
  HALF_YEARLY(175, 190),
  /** Gaps of 355 to 375 days. */
  YEARLY(355, 375),
  /** One interest date in the whole schedule, equal to the redemption date; covers no gap. */
  AT_MATURITY,
  /** Too few dates, or no gap class holding more than half of the gaps; covers no gap. */
  OTHER;

  /** The frequencies that cover a window of gaps; only these are read by {@link #forGap}. */
  private static final Set<InterestFrequency> PERIODIC =
      Collections.unmodifiableSet(EnumSet.of(MONTHLY, QUARTERLY, HALF_YEARLY, YEARLY));

  private final long shortestGapDays;
  private final long longestGapDays;

  InterestFrequency(long shortestGapDays, long longestGapDays) {
    this.shortestGapDays = shortestGapDays;
    this.longestGapDays = longestGapDays;
  }

  /** A frequency without a gap window; {@link #forGap} never reads its bounds. */
  InterestFrequency() {
    this(0, 0);
  }

  /**
   * Returns whether a gap is shorter than every gap this frequency's window covers, as a short
   * final interest period of a bond paying at this frequency is (LLD section 20.6).
   *
   * @param gapDays the days between two consecutive interest dates
   * @return true when this is a periodic frequency and the gap is below its window; always false
   *     for {@link #AT_MATURITY} and {@link #OTHER}
   */
  public boolean windowStartsAfter(long gapDays) {
    return PERIODIC.contains(this) && gapDays < shortestGapDays;
  }

  /**
   * Returns the periodic frequency whose window, bounds included, holds a gap.
   *
   * @param gapDays the days between two consecutive interest dates
   * @return {@link #MONTHLY}, {@link #QUARTERLY}, {@link #HALF_YEARLY} or {@link #YEARLY}, or empty
   *     when the gap is in none of their windows
   */
  public static Optional<InterestFrequency> forGap(long gapDays) {
    return PERIODIC.stream()
        .filter(frequency -> frequency.shortestGapDays <= gapDays)
        .filter(frequency -> gapDays <= frequency.longestGapDays)
        .findFirst();
  }
}
