package com.bondplatform.dataprocessing.screener.domain;

/**
 * The screener's rating grade (LLD section 20.6), best first. The constant names are the wire names
 * of the {@code ratingGrade} filter and of every {@code grade} in a response.
 */
public enum RatingGrade {
  /** Notch {@code AAA}. */
  AAA,
  /** Notches {@code AA+}, {@code AA} and {@code AA-}. */
  AA,
  /** Notches {@code A+}, {@code A} and {@code A-}. */
  A,
  /** Notches {@code BBB+}, {@code BBB} and {@code BBB-}. */
  BBB,
  /** Notches {@code BB+} to {@code C}. */
  BELOW_BBB,
  /** Notch {@code D}. */
  DEFAULT,
  /** No notch: withdrawn, suspended, short-term, unrecognised, blank, or no rating. */
  UNRATED
}
