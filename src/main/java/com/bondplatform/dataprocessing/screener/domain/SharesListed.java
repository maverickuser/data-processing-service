package com.bondplatform.dataprocessing.screener.domain;

import org.jspecify.annotations.Nullable;

/**
 * Whether the issuer's shares are listed, read from its CIN (LLD section 20.6, decision 0024). The
 * constant names are the wire names of the {@code sharesListed} filter and response field, declared
 * in the order of that allow-list (LLD section 20.7).
 */
public enum SharesListed {
  /** The CIN starts with {@code L}. */
  LISTED,
  /** The CIN starts with {@code U}. */
  NOT_LISTED,
  /** No CIN is stored, or it starts with any other character. */
  NOT_KNOWN;

  /**
   * Returns the listed status of a stored {@code issuer_cin}; nothing else is read from the CIN.
   *
   * @param cin the CIN as stored, possibly {@code null}
   * @return {@link #LISTED} when the trimmed CIN starts with {@code L} and {@link #NOT_LISTED} with
   *     {@code U}, in either letter case; {@link #NOT_KNOWN} for anything else, including {@code
   *     null} and blank
   */
  public static SharesListed ofCin(@Nullable String cin) {
    if (cin == null) {
      return NOT_KNOWN;
    }
    String value = cin.strip();
    if (value.isEmpty()) {
      return NOT_KNOWN;
    }
    return switch (Character.toUpperCase(value.charAt(0))) {
      case 'L' -> LISTED;
      case 'U' -> NOT_LISTED;
      default -> NOT_KNOWN;
    };
  }
}
