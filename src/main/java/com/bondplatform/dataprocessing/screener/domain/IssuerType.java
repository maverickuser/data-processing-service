package com.bondplatform.dataprocessing.screener.domain;

import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * A row's issuer type (LLD section 20.6). The constant names are the wire names of the {@code
 * issuerType} filter and response field, declared in the order of that allow-list (LLD section
 * 20.7). Listed or private status has no source and is not derived.
 */
public enum IssuerType {
  /** The issuer ownership type is {@code PSU} or {@code Public Sector Undertaking (PSU)}. */
  GOVERNMENT_PSU,
  /** Any other issuer ownership type, such as {@code Non PSU}. */
  NON_PSU,
  /** No issuer ownership type is stored. */
  NOT_KNOWN;

  /** The ownership types, normalised, that NSDL sends for a public sector issuer. */
  private static final Set<String> PSU_VALUES = Set.of("PSU", "PUBLIC SECTOR UNDERTAKING (PSU)");

  /**
   * Returns the issuer type of a stored {@code issuer_ownership_type}.
   *
   * @param ownershipType the value as stored, possibly {@code null}
   * @return {@link #GOVERNMENT_PSU} when the value, trimmed and with runs of whitespace read as one
   *     space, is {@code PSU} or {@code Public Sector Undertaking (PSU)} in any letter case
   *     (decision 0019); {@link #NOT_KNOWN} when it is {@code null}; otherwise {@link #NON_PSU}
   */
  public static IssuerType forOwnershipType(@Nullable String ownershipType) {
    if (ownershipType == null) {
      return NOT_KNOWN;
    }
    String value = ownershipType.strip().replaceAll("(?U)\\s+", " ").toUpperCase(Locale.ROOT);
    return PSU_VALUES.contains(value) ? GOVERNMENT_PSU : NON_PSU;
  }
}
