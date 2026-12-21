package com.bondplatform.dataprocessing.publication.domain;

/**
 * What a publication's yield step wrote: the records per headline outcome and how long computing
 * and writing them took (LLD sections 24.7 and 24.9). The caller records the metric from it after
 * the publication commits.
 *
 * @param counts the number of records written per headline outcome
 * @param durationMillis the milliseconds spent computing and writing them, 0 or more
 */
public record YieldWrite(YieldCounts counts, long durationMillis) {

  /** What a publication that wrote no yield record reports. */
  public static final YieldWrite NONE = new YieldWrite(YieldCounts.none(), 0);

  /**
   * Checks the duration.
   *
   * @throws IllegalArgumentException if the duration is negative
   */
  public YieldWrite {
    if (durationMillis < 0) {
      throw new IllegalArgumentException("A duration is 0 or more");
    }
  }
}
