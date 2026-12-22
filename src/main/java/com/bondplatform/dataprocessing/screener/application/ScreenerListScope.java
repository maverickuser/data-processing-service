package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.IssuerGroupKey;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import com.bondplatform.dataprocessing.screener.domain.SortOrder;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * The page-token scope of a screener list request (LLD section 20.7): the canonical form of every
 * parameter except {@code pageToken}, hashed. Parameter names are sorted, each set's values are in
 * one fixed order, decimals lose trailing zeros, {@code q} is its case-folded search words and
 * defaults are written out (the price bounds, {@code creditEnhanced} and the filters of decision
 * 0024 only when set), so two requests for the same list share a scope. The hash keeps the token's
 * length independent of the parameters, which may hold 20 issuer names of 256 characters.
 */
final class ScreenerListScope {

  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

  private ScreenerListScope() {}

  /**
   * Returns the scope of a list request: the unpadded URL-safe Base64 of the SHA-256 of {@link
   * #canonicalText}, 43 characters.
   */
  static String of(
      ScreenerFilters filters,
      ScreenerSort sort,
      SortOrder order,
      VolumePeriod period,
      boolean groupByIssuer,
      @Nullable IssuerGroupKey group) {
    byte[] text =
        canonicalText(filters, sort, order, period, groupByIssuer, group)
            .getBytes(StandardCharsets.UTF_8);
    try {
      return ENCODER.encodeToString(MessageDigest.getInstance("SHA-256").digest(text));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("Every Java runtime has SHA-256", e);
    }
  }

  /**
   * Returns the canonical form of the parameters: each name in sorted order, {@code =}, its value
   * count and each value as its length, {@code :} and its text, so no two forms are equal unless
   * their parameters are.
   */
  static String canonicalText(
      ScreenerFilters filters,
      ScreenerSort sort,
      SortOrder order,
      VolumePeriod period,
      boolean groupByIssuer,
      @Nullable IssuerGroupKey group) {
    Map<String, Collection<String>> parameters = new TreeMap<>();
    parameters.put("q", searchWords(filters));
    parameters.put("issuer", filters.issuers().stream().sorted().toList());
    parameters.put("ratingGrade", names(filters.ratingGrades()));
    parameters.put("ratingAgency", names(filters.ratingAgencies()));
    parameters.put("couponMin", List.of(plain(filters.couponRange().min())));
    parameters.put("couponMax", List.of(plain(filters.couponRange().max())));
    parameters.put("maturityMinYears", List.of(plain(filters.maturityRange().minYears())));
    parameters.put("maturityMaxYears", List.of(plain(filters.maturityRange().maxYears())));
    parameters.put("includeMatured", List.of(Boolean.toString(filters.includeMatured())));
    parameters.put("issuerType", names(filters.issuerTypes()));
    parameters.put("security", names(filters.backings()));
    parameters.put("seniority", names(filters.repaymentPriorities()));
    parameters.put("interestFrequency", names(filters.interestFrequencies()));
    parameters.put("structure", names(filters.structures()));
    parameters.put("hideDefaults", List.of(Boolean.toString(filters.hideDefaults())));
    // Decision 0013: the newer filters are written only when set, so a request without them has
    // the scope it had before they existed and a page token issued then is still accepted
    BigDecimal priceMin = filters.priceRange().min();
    BigDecimal priceMax = filters.priceRange().max();
    if (priceMin != null) {
      parameters.put("priceMin", List.of(plain(priceMin)));
    }
    if (priceMax != null) {
      parameters.put("priceMax", List.of(plain(priceMax)));
    }
    if (filters.creditEnhancedOnly()) {
      parameters.put("creditEnhanced", List.of("true"));
    }
    // Decision 0024: likewise written only when set, so earlier tokens stay valid
    if (!filters.industries().isEmpty()) {
      parameters.put("industry", filters.industries().stream().sorted().toList());
    }
    if (filters.industryNotKnown()) {
      parameters.put("industryNotKnown", List.of("true"));
    }
    if (!filters.taxTreatments().isEmpty()) {
      parameters.put("taxTreatment", names(filters.taxTreatments()));
    }
    if (!filters.sharesListed().isEmpty()) {
      parameters.put("sharesListed", names(filters.sharesListed()));
    }
    parameters.put("sort", List.of(sort.wireName()));
    parameters.put("order", List.of(order.wireName()));
    parameters.put("volumePeriod", List.of(period.wireName()));
    parameters.put("groupBy", groupByIssuer ? List.of("issuer") : List.of());
    parameters.put("group", group == null ? List.of() : List.of(group.encode()));
    StringBuilder out = new StringBuilder();
    parameters.forEach(
        (name, values) -> {
          out.append(name).append('=').append(values.size());
          values.forEach(value -> out.append(',').append(value.length()).append(':').append(value));
          out.append('&');
        });
    return out.toString();
  }

  /**
   * Returns the {@code q} words as the matcher reads them: split at Unicode whitespace, each code
   * point folded as {@link String#regionMatches(boolean, int, String, int, int)} compares ignoring
   * case (upper case, then lower case), sorted and distinct, since every word must occur in any
   * order.
   */
  private static List<String> searchWords(ScreenerFilters filters) {
    return filters.queryWords().stream().map(ScreenerListScope::fold).distinct().sorted().toList();
  }

  private static String fold(String word) {
    StringBuilder folded = new StringBuilder(word.length());
    word.codePoints()
        .forEach(
            point -> folded.appendCodePoint(Character.toLowerCase(Character.toUpperCase(point))));
    return folded.toString();
  }

  /** Enum sets iterate in declaration order, the allow-list order of section 20.7. */
  private static List<String> names(Collection<? extends Enum<?>> values) {
    return values.stream().map(Enum::name).toList();
  }

  private static String plain(BigDecimal value) {
    return value.stripTrailingZeros().toPlainString();
  }
}
