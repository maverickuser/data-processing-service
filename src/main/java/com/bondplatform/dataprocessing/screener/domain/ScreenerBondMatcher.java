package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Evaluates {@link ScreenerFilters} against the rows of one copy (LLD section 20.7). Build one per
 * request: the {@code q} words and the maturity bounds are worked out once, so {@link #test}
 * allocates nothing. One pass over {@code n} rows costs {@code O(n)} set and range checks plus, for
 * {@code q}, {@code O(words × field length × word length)} character comparisons per row.
 */
public final class ScreenerBondMatcher implements Predicate<ScreenerBond> {

  private static final Pattern WHITESPACE = Pattern.compile("\\p{IsWhite_Space}+");

  private final ScreenerFilters filters;
  private final List<String> queryWords;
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
    String query = filters.query();
    this.queryWords = query == null ? List.of() : List.of(WHITESPACE.split(query));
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
    return (filters.includeMatured() || !bond.matured())
        && !(filters.hideDefaults() && bond.defaultOnRecord())
        && allows(filters.ratingGrades(), bond.grade())
        && (filters.ratingAgencies().isEmpty()
            || !Collections.disjoint(filters.ratingAgencies(), bond.ratedBy()))
        && allows(filters.issuerTypes(), bond.issuerType())
        && allows(filters.backings(), bond.backing())
        && allows(filters.repaymentPriorities(), bond.repaymentPriority())
        && allows(filters.interestFrequencies(), bond.interestFrequency())
        && allows(filters.structures(), bond.structure())
        && filters.couponRange().matches(bond.couponRate())
        && matchesMaturity(bond.redemptionDate())
        && matchesIssuer(bond.issuerName())
        && matchesQuery(bond);
  }

  private static <T> boolean allows(Set<T> selected, T value) {
    return selected.isEmpty() || selected.contains(value);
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

  private boolean matchesQuery(ScreenerBond bond) {
    for (String word : queryWords) {
      if (!containsIgnoringCase(bond.issuerName(), word)
          && !containsIgnoringCase(bond.isin().value(), word)
          && !containsIgnoringCase(bond.bseScripCode(), word)) {
        return false;
      }
    }
    return true;
  }

  /** Plain substring search ignoring case, character by character; no pattern characters. */
  private static boolean containsIgnoringCase(@Nullable String text, String word) {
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
