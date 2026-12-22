package com.bondplatform.dataprocessing.screener.domain;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The validated filter parameters of LLD section 20.7, one component per filter row. An empty set
 * does not restrict; a set is an OR within its group, and the groups combine with AND. Built by the
 * query parser, which applies the same caps; {@link ScreenerBondMatcher} evaluates it.
 *
 * @param query the {@code q} text, at most 64 characters, with no Unicode whitespace ({@code
 *     \p{IsWhite_Space}}, no-break space included) at either end, so it has at least one word; or
 *     {@code null}
 * @param issuers the names of the issuer parameter, at most 20, each 1–256 characters, matched
 *     exactly
 * @param ratingGrades the values of the ratingGrade parameter, matched against the lead rating's
 *     grade
 * @param ratingAgencies the values of the ratingAgency parameter, matched against the rated-by set
 * @param couponRange the coupon range; {@link CouponRange#WHOLE} by default
 * @param maturityRange the maturity range; {@link MaturityRange#WHOLE} by default
 * @param includeMatured whether matured rows are kept; {@code false} by default
 * @param issuerTypes the values of the issuerType parameter
 * @param backings the {@code security} values
 * @param repaymentPriorities the {@code seniority} values
 * @param interestFrequencies the values of the interestFrequency parameter
 * @param structures the values of the structure parameter
 * @param hideDefaults whether rows that are a recorded default are excluded; {@code false} by
 *     default
 * @param priceRange the close-price range; {@link PriceRange#WHOLE} by default
 * @param creditEnhancedOnly whether only credit-enhanced rows are kept; {@code false} by default
 * @param industries the {@code industry} values (decision 0024), at most 20, each 1–256 characters,
 *     matched exactly with the row's industry
 * @param industryNotKnown whether rows without an industry match; with {@code industries} one
 *     group, matched with OR
 * @param taxTreatments the values of the taxTreatment parameter
 * @param sharesListed the values of the sharesListed parameter
 */
public record ScreenerFilters(
    @Nullable String query,
    Set<String> issuers,
    Set<RatingGrade> ratingGrades,
    Set<RatingAgencyGroup> ratingAgencies,
    CouponRange couponRange,
    MaturityRange maturityRange,
    boolean includeMatured,
    Set<IssuerType> issuerTypes,
    Set<Backing> backings,
    Set<RepaymentPriority> repaymentPriorities,
    Set<InterestFrequency> interestFrequencies,
    Set<Structure> structures,
    boolean hideDefaults,
    PriceRange priceRange,
    boolean creditEnhancedOnly,
    Set<String> industries,
    boolean industryNotKnown,
    Set<TaxTreatment> taxTreatments,
    Set<SharesListed> sharesListed) {

  /** The longest {@code q} text, in characters. */
  public static final int MAX_QUERY_LENGTH = 64;

  /** The most {@code industry} values. */
  public static final int MAX_INDUSTRIES = 20;

  /** The longest {@code industry} value, in characters. */
  public static final int MAX_INDUSTRY_LENGTH = 256;

  /** The most {@code issuer} values. */
  public static final int MAX_ISSUERS = 20;

  /** The longest {@code issuer} value, in characters. */
  public static final int MAX_ISSUER_LENGTH = 256;

  /** A run of Unicode whitespace, no-break space included, which separates {@code q} words. */
  private static final Pattern WORD_SEPARATOR = Pattern.compile("\\p{IsWhite_Space}+");

  /** Text that neither starts nor ends with Unicode whitespace, so it has at least one word. */
  private static final Pattern TRIMMED_TEXT =
      Pattern.compile("[^\\p{IsWhite_Space}](?:.*[^\\p{IsWhite_Space}])?", Pattern.DOTALL);

  /** No filter set: every row of the universe that is not matured. */
  public static final ScreenerFilters NONE =
      new ScreenerFilters(
          null,
          Set.of(),
          Set.of(),
          Set.of(),
          CouponRange.WHOLE,
          MaturityRange.WHOLE,
          false,
          Set.of(),
          Set.of(),
          Set.of(),
          Set.of(),
          Set.of(),
          false,
          PriceRange.WHOLE,
          false,
          Set.of(),
          false,
          Set.of(),
          Set.of());

  /**
   * Checks the caps and keeps unmodifiable copies of the sets.
   *
   * @throws IllegalArgumentException if {@code query} is too long, has no word, or starts or ends
   *     with Unicode whitespace, or the issuers or industries are too many or one is empty or too
   *     long
   */
  public ScreenerFilters {
    if (query != null
        && (query.length() > MAX_QUERY_LENGTH || !TRIMMED_TEXT.matcher(query).matches())) {
      throw new IllegalArgumentException("Query must be trimmed, non-blank and within the cap");
    }
    if (issuers.size() > MAX_ISSUERS
        || issuers.stream().anyMatch(name -> name.isEmpty() || name.length() > MAX_ISSUER_LENGTH)) {
      throw new IllegalArgumentException("Issuers must be within the caps");
    }
    if (industries.size() > MAX_INDUSTRIES
        || industries.stream()
            .anyMatch(name -> name.isEmpty() || name.length() > MAX_INDUSTRY_LENGTH)) {
      throw new IllegalArgumentException("Industries must be within the caps");
    }
    issuers = Set.copyOf(issuers);
    industries = Set.copyOf(industries);
    ratingGrades = enumSet(RatingGrade.class, ratingGrades);
    ratingAgencies = enumSet(RatingAgencyGroup.class, ratingAgencies);
    issuerTypes = enumSet(IssuerType.class, issuerTypes);
    backings = enumSet(Backing.class, backings);
    repaymentPriorities = enumSet(RepaymentPriority.class, repaymentPriorities);
    interestFrequencies = enumSet(InterestFrequency.class, interestFrequencies);
    structures = enumSet(Structure.class, structures);
    taxTreatments = enumSet(TaxTreatment.class, taxTreatments);
    sharesListed = enumSet(SharesListed.class, sharesListed);
  }

  /**
   * Returns how many of the 18 filter rows are set to other than their default: each non-empty
   * group, a {@code q} text, an active coupon, maturity or price range, {@code
   * includeMatured=true}, {@code hideDefaults=true} and {@code creditEnhanced=true}. A whole range
   * is not counted, and the industry group (the industries and {@code industryNotKnown}) counts
   * once.
   *
   * @return a count from 0 to 18
   */
  public int activeGroupCount() {
    boolean[] active = {
      query != null,
      !issuers.isEmpty(),
      !ratingGrades.isEmpty(),
      !ratingAgencies.isEmpty(),
      couponRange.isActive(),
      maturityRange.isActive(),
      includeMatured,
      !issuerTypes.isEmpty(),
      !backings.isEmpty(),
      !repaymentPriorities.isEmpty(),
      !interestFrequencies.isEmpty(),
      !structures.isEmpty(),
      hideDefaults,
      priceRange.isActive(),
      creditEnhancedOnly,
      !industries.isEmpty() || industryNotKnown,
      !taxTreatments.isEmpty(),
      !sharesListed.isEmpty()
    };
    int count = 0;
    for (boolean set : active) {
      if (set) {
        count++;
      }
    }
    return count;
  }

  /**
   * Returns the words of the {@code q} text: the text split at every run of Unicode whitespace.
   *
   * @return the words in order, never blank; empty without a {@code q} text
   */
  public List<String> queryWords() {
    return query == null ? List.of() : List.of(WORD_SEPARATOR.split(query));
  }

  private static <E extends Enum<E>> Set<E> enumSet(Class<E> type, Collection<E> values) {
    EnumSet<E> copy = EnumSet.noneOf(type);
    copy.addAll(values);
    return Collections.unmodifiableSet(copy);
  }
}
