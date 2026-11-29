package com.bondplatform.dataprocessing.screener.domain;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * A row's issuer type (LLD section 20.6). The constant names are the wire names of the {@code
 * issuerType} filter and response field, declared in the order of that allow-list (LLD section
 * 20.7). Listed or private status has no source and is not derived.
 */
public enum IssuerType {
  /** The issuer ownership type is {@code PSU}. */
  GOVERNMENT_PSU,
  /** Any other issuer ownership type, such as {@code Non PSU}. */
  NON_PSU,
  /** No issuer ownership type is stored. */
  NOT_KNOWN;

  /**
   * Returns the issuer type of a stored {@code issuer_ownership_type}.
   *
   * @param ownershipType the value as stored, possibly {@code null}
   * @return {@link #GOVERNMENT_PSU} when the value, trimmed, is {@code PSU} in any letter case;
   *     {@link #NOT_KNOWN} when it is {@code null}; otherwise {@link #NON_PSU}
   */
  public static IssuerType forOwnershipType(@Nullable String ownershipType) {
    if (ownershipType == null) {
      return NOT_KNOWN;
    }
    return ownershipType.strip().toUpperCase(Locale.ROOT).equals("PSU") ? GOVERNMENT_PSU : NON_PSU;
  }
}
