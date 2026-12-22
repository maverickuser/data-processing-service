package com.bondplatform.dataprocessing.screener.domain;

/**
 * The evidence a bond's {@link PriceBasis} was decided from (LLD section 26.4, decision 0028). It
 * lives in the screener's domain for the reason {@link PriceBasis} does.
 */
public enum PriceBasisSource {
  /** BSE's reported clean prices. */
  SOURCE,
  /** The bond's schedule or its price path. */
  INFERRED,
  /** No evidence: clean by default. */
  DEFAULT
}
