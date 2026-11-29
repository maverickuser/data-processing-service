package com.bondplatform.dataprocessing.screener.domain;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * Whether a row is backed by collateral (LLD section 20.6). The constant names are the wire names
 * of the {@code security} filter and the {@code backing} response field, declared in the order of
 * that allow-list (LLD section 20.7).
 */
public enum Backing {
  /** The collateral status is {@code Secured}. */
  SECURED,
  /** The collateral status is {@code Unsecured}. */
  UNSECURED,
  /** Any other collateral status, or none. */
  NOT_KNOWN;

  /**
   * Returns the backing of a stored {@code collateral_status}.
   *
   * @param collateralStatus the value as stored, possibly {@code null}
   * @return {@link #SECURED} or {@link #UNSECURED} when the value, trimmed, is {@code Secured} or
   *     {@code Unsecured} in any letter case; otherwise {@link #NOT_KNOWN}
   */
  public static Backing forCollateralStatus(@Nullable String collateralStatus) {
    if (collateralStatus == null) {
      return NOT_KNOWN;
    }
    return switch (collateralStatus.strip().toUpperCase(Locale.ROOT)) {
      case "SECURED" -> SECURED;
      case "UNSECURED" -> UNSECURED;
      default -> NOT_KNOWN;
    };
  }
}
