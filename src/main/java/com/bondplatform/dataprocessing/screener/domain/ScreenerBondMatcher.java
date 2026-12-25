package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Evaluates {@link ScreenerFilters} against the rows of one copy (LLD section 20.7). Build one per
 * request: the {@code q} words and the maturity bounds are worked out once, so {@link #test}
 * allocates nothing. One pass over {@code n} rows costs {@code O(n)} set and range checks plus, for
 * {@code q}, {@code O(words × field length × word length)} character comparisons per row.
 *
 * <p>Whatever the filters, a row too close to maturity matches nothing (decision 0036), so the
 * list, its facets and a bond's position leave it out alike. It stays a row of the copy.
 */
public final class ScreenerBondMatcher implements Predicate<ScreenerBond> {

  /** What {@link #failedFacetGroups} returns for a row that no facet counts. */
  static final int EXCLUDED = -1;

  private final ScreenerFilters filters;
  private final RatingAgencyGroup[] ratingAgencies;
  private final String[] queryWords;
  private final boolean industryActive;
  private final boolean maturityActive;
  private final LocalDate earliestRedemption;
  private final @Nullable LocalDate latestRedemption;

  /**
   * Prepares the filters for one copy.
   *
   * @param filters the validated filters
   * @param asOfDate the copy's as-of date, from which the maturity range is measured
   */
  public ScreenerBondMatcher(ScreenerFilters filters, LocalDate asOfDate) {
    this.filters = filters;
    this.ratingAgencies = filters.ratingAgencies().toArray(new RatingAgencyGroup[0]);
    this.queryWords = filters.queryWords().toArray(new String[0]);
    this.industryActive = !filters.industries().isEmpty() || filters.industryNotKnown();
    this.maturityActive = filters.maturityRange().isActive();
    this.earliestRedemption = filters.maturityRange().earliest(asOfDate);
    this.latestRedemption = filters.maturityRange().latest(asOfDate);
  }

  /**
   * Returns whether a row passes every filter group.
   *
   * @param bond a row of the copy
   * @return {@code true} when every group either is unset or matches the row
   */
  @Override
  public boolean test(ScreenerBond bond) {
    return failedFacetGroups(bond) == 0;
  }

  /**
   * Returns which of the filter groups that a facet leaves out (LLD section 20.8) the row fails, so
   * one pass can count every facet. Allocates nothing.
   *
   * @param bond a row of the copy
   * @return {@link #EXCLUDED} when the row is too close to maturity or fails a filter that no facet
   *     leaves out ({@code q}, {@code includeMatured}, {@code hideDefaults}); otherwise the bits of
   *     the {@link FacetGroup}s it fails, {@code 0} when it passes every filter
   */
  int failedFacetGroups(ScreenerBond bond) {
    if (isTooCloseToMaturity(bond)
        || (!filters.includeMatured() && bond.matured())
        || (filters.hideDefaults() && bond.defaultOnRecord())
        || !matchesQuery(bond)) {
      return EXCLUDED;
    }
    return bit(FacetGroup.RATING_GRADE, allows(filters.ratingGrades(), bond.grade()))
        | bit(FacetGroup.RATING_AGENCY, isRatedBySelectedAgency(bond.ratedBy()))
        | bit(FacetGroup.ISSUER_TYPE, allows(filters.issuerTypes(), bond.issuerType()))
        | bit(FacetGroup.SECURITY, allows(filters.backings(), bond.backing()))
        | bit(FacetGroup.SENIORITY, allows(filters.repaymentPriorities(), bond.repaymentPriority()))
        | bit(
            FacetGroup.INTEREST_FREQUENCY,
            allows(filters.interestFrequencies(), bond.interestFrequency()))
        | bit(FacetGroup.STRUCTURE, allows(filters.structures(), bond.structure()))
        | bit(FacetGroup.COUPON, filters.couponRange().matches(bond.couponRate()))
        | bit(FacetGroup.MATURITY, matchesMaturity(bond.redemptionDate()))
        | bit(FacetGroup.ISSUER, matchesIssuer(bond.issuerName()))
        | bit(FacetGroup.PRICE, filters.priceRange().matches(bond.closePrice()))
        | bit(FacetGroup.CREDIT_ENHANCEMENT, !filters.creditEnhancedOnly() || bond.creditEnhanced())
        | bit(FacetGroup.INDUSTRY, matchesIndustry(bond.industry()))
        | bit(FacetGroup.TAX_TREATMENT, allows(filters.taxTreatments(), bond.taxTreatment()))
        | bit(FacetGroup.SHARES_LISTED, allows(filters.sharesListed(), bond.sharesListed()));
  }

  /** Returns whether the row's yield is withheld for being too close to maturity. */
  private static boolean isTooCloseToMaturity(ScreenerBond bond) {
    return bond.yieldToMaturity().reason() == YieldReason.TOO_CLOSE_TO_MATURITY;
  }

  private static int bit(FacetGroup group, boolean passes) {
    return passes ? 0 : group.bit();
  }

  private static <T> boolean allows(Set<T> selected, T value) {
    return selected.isEmpty() || selected.contains(value);
  }

  /** Indexed loop over an array, so no iterator is allocated per row. */
  private boolean isRatedBySelectedAgency(Set<RatingAgencyGroup> ratedBy) {
    if (ratingAgencies.length == 0) {
      return true;
    }
    for (int index = 0; index < ratingAgencies.length; index++) {
      if (ratedBy.contains(ratingAgencies[index])) {
        return true;
      }
    }
    return false;
  }

  private boolean matchesMaturity(@Nullable LocalDate redemptionDate) {
    if (!maturityActive) {
      return true;
    }
    return redemptionDate != null
        && !redemptionDate.isBefore(earliestRedemption)
        && (latestRedemption == null || !redemptionDate.isAfter(latestRedemption));
  }

  private boolean matchesIssuer(@Nullable String issuerName) {
    return filters.issuers().isEmpty()
        || (issuerName != null && filters.issuers().contains(issuerName));
  }

  /**
   * The industry group: either the industry equals a selected one exactly, or the row has none and
   * {@code industryNotKnown} is set. A row without an industry never matches a selected name.
   */
  private boolean matchesIndustry(@Nullable String industry) {
    if (!industryActive) {
      return true;
    }
    return industry == null ? filters.industryNotKnown() : filters.industries().contains(industry);
  }

  private boolean matchesQuery(ScreenerBond bond) {
    for (int index = 0; index < queryWords.length; index++) {
      if (!matchesWord(bond, queryWords[index])) {
        return false;
      }
    }
    return true;
  }

  /** Returns whether a word occurs in any searched field of the row; a null field never matches. */
  private static boolean matchesWord(ScreenerBond bond, String word) {
    if (containsIgnoringCase(bond.issuerName(), word)
        || containsIgnoringCase(bond.isin().value(), word)
        || containsIgnoringCase(bond.bseScripCode(), word)
        || containsIgnoringCase(bond.bondName(), word)
        || containsIgnoringCase(bond.bseShortName(), word)) {
      return true;
    }
    List<String> formerNames = bond.formerIssuerNames();
    for (int index = 0; index < formerNames.size(); index++) {
      if (containsIgnoringCase(formerNames.get(index), word)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Returns whether text contains a word, ignoring case character by character, as plain text with
   * no pattern characters; {@code null} text contains nothing.
   */
  static boolean containsIgnoringCase(@Nullable String text, String word) {
    if (text == null) {
      return false;
    }
    int lastStart = text.length() - word.length();
    for (int start = 0; start <= lastStart; start++) {
      if (text.regionMatches(true, start, word, 0, word.length())) {
        return true;
      }
    }
    return false;
  }
}
