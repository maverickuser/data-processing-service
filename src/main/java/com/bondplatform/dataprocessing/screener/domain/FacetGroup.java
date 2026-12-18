package com.bondplatform.dataprocessing.screener.domain;

/**
 * The filter groups that a facet of LLD section 20.8 leaves out: the seven chip groups, the issuer
 * list, the three histograms and the credit-enhancement count. Each has one bit in {@link
 * ScreenerBondMatcher#failedFacetGroups}.
 */
enum FacetGroup {
  /** The {@code ratingGrade} chips. */
  RATING_GRADE(1 << 0),
  /** The {@code ratingAgency} chips. */
  RATING_AGENCY(1 << 1),
  /** The {@code issuerType} chips. */
  ISSUER_TYPE(1 << 2),
  /** The {@code security} chips. */
  SECURITY(1 << 3),
  /** The {@code seniority} chips. */
  SENIORITY(1 << 4),
  /** The {@code interestFrequency} chips. */
  INTEREST_FREQUENCY(1 << 5),
  /** The {@code structure} chips. */
  STRUCTURE(1 << 6),
  /** The {@code issuers} list. */
  ISSUER(1 << 7),
  /** The coupon histogram. */
  COUPON(1 << 8),
  /** The maturity histogram. */
  MATURITY(1 << 9),
  /** The price histogram. */
  PRICE(1 << 10),
  /** The credit-enhancement count. */
  CREDIT_ENHANCEMENT(1 << 11);

  private final int bit;

  FacetGroup(int bit) {
    this.bit = bit;
  }

  /** Returns this group's bit, which no other group shares. */
  int bit() {
    return bit;
  }
}
