package com.bondplatform.dataprocessing.screener.domain;

import org.jspecify.annotations.Nullable;

/**
 * Whether a bond's interest is tax free (LLD section 20.6, decision 0024). The constant names are
 * the wire names of the {@code taxTreatment} filter and response field, declared in the order of
 * that allow-list (LLD section 20.7).
 */
public enum TaxTreatment {
  /** The stored {@code tax_free} is {@code Yes}. */
  TAX_FREE,
  /** The stored {@code tax_free} is {@code No}. */
  TAXABLE,
  /** No {@code tax_free} is stored, or it is any other text. */
  NOT_KNOWN;

  /**
   * Returns the tax treatment of a stored {@code tax_free} text.
   *
   * @param taxFree the text as stored, possibly {@code null}
   * @return {@link #TAX_FREE} for {@code Yes} and {@link #TAXABLE} for {@code No}, each trimmed and
   *     in any letter case; {@link #NOT_KNOWN} for anything else, including {@code null}
   */
  public static TaxTreatment ofTaxFree(@Nullable String taxFree) {
    if (taxFree == null) {
      return NOT_KNOWN;
    }
    String value = taxFree.strip();
    if (value.equalsIgnoreCase("Yes")) {
      return TAX_FREE;
    }
    return value.equalsIgnoreCase("No") ? TAXABLE : NOT_KNOWN;
  }
}
