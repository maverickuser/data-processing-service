package com.bondplatform.dataprocessing.screener.domain;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The validated filter parameters of LLD section 20.7, one component per filter row. An empty set
 * does not restrict; a set is an OR within its group, and the groups combine with AND. Built by the
 * query parser, which applies the same caps; {@link ScreenerBondMatcher} evaluates it.
 *
 * @param query the {@code q} text, trimmed and non-blank, at most 64 characters, or {@code null}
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
    boolean hideDefaults) {

  /** The longest {@code q} text, in characters. */
  public static final int MAX_QUERY_LENGTH = 64;

  /** The most {@code issuer} values. */
  public static final int MAX_ISSUERS = 20;

  /** The longest {@code issuer} value, in characters. */
  public static final int MAX_ISSUER_LENGTH = 256;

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
          false);

  /**
   * Checks the caps and keeps unmodifiable copies of the sets.
   *
   * @throws IllegalArgumentException if {@code query} is blank, untrimmed or too long, or the
   *     issuers are too many or one is empty or too long
   */
  public ScreenerFilters {
    if (query != null
        && (query.isEmpty() || !query.strip().equals(query) || query.length() > MAX_QUERY_LENGTH)) {
      throw new IllegalArgumentException("Query must be trimmed, non-blank and within the cap");
    }
    if (issuers.size() > MAX_ISSUERS
        || issuers.stream().anyMatch(name -> name.isEmpty() || name.length() > MAX_ISSUER_LENGTH)) {
      throw new IllegalArgumentException("Issuers must be within the caps");
    }
    issuers = Set.copyOf(issuers);
    ratingGrades = enumSet(RatingGrade.class, ratingGrades);
    ratingAgencies = enumSet(RatingAgencyGroup.class, ratingAgencies);
    issuerTypes = enumSet(IssuerType.class, issuerTypes);
    backings = enumSet(Backing.class, backings);
    repaymentPriorities = enumSet(RepaymentPriority.class, repaymentPriorities);
    interestFrequencies = enumSet(InterestFrequency.class, interestFrequencies);
    structures = enumSet(Structure.class, structures);
  }

  /**
   * Returns how many of the 13 filter rows are set to other than their default: each non-empty
   * group, a {@code q} text, an active coupon or maturity range, {@code includeMatured=true} and
   * {@code hideDefaults=true}. A whole range is not counted.
   *
   * @return a count from 0 to 13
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
      hideDefaults
    };
    int count = 0;
    for (boolean set : active) {
      if (set) {
        count++;
      }
    }
    return count;
  }

  private static <E extends Enum<E>> Set<E> enumSet(Class<E> type, Collection<E> values) {
    EnumSet<E> copy = EnumSet.noneOf(type);
    copy.addAll(values);
    return Collections.unmodifiableSet(copy);
  }
}
