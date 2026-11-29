package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import java.util.Comparator;
import org.jspecify.annotations.Nullable;

/**
 * The two orders of a row's current ratings (LLD sections 20.6 and 20.7). Agency names compare in
 * {@code C} collation, which is Unicode code-point order, with a missing name last.
 */
public final class CurrentRatingOrder {

  private static final Comparator<@Nullable String> AGENCY_NAME =
      Comparator.nullsLast(CurrentRatingOrder::compareCodePoints);

  private static final Comparator<CurrentRatingRow> BY_PREFERENCE =
      Comparator.comparing(
          (CurrentRatingRow row) -> RatingAgencyGroup.forAgencyName(row.agencyName()),
          RatingAgencyGroup.byPreference());

  private static final Comparator<CurrentRatingRow> FOR_LISTING =
      BY_PREFERENCE.thenComparing(CurrentRatingRow::agencyName, AGENCY_NAME);

  private static final Comparator<CurrentRatingRow> FOR_LEAD =
      BY_PREFERENCE
          .thenComparing(
              CurrentRatingRow::ratingDate,
              Comparator.nullsLast(Comparator.<LocalDate>reverseOrder()))
          .thenComparing(CurrentRatingRow::firstRecordedAt, Comparator.reverseOrder())
          .thenComparing(CurrentRatingRow::agencyName, AGENCY_NAME);

  private CurrentRatingOrder() {}

  /** Returns the order of a row's {@code ratings} list: agency preference, then agency name. */
  public static Comparator<CurrentRatingRow> forListing() {
    return FOR_LISTING;
  }

  /**
   * Returns the lead-rating order, most eligible first: agency preference, then the latest rating
   * date with an undated rating after every dated one, then the latest {@code first_recorded_at},
   * then agency name. It does not skip ratings without a notch; the caller does.
   */
  public static Comparator<CurrentRatingRow> forLead() {
    return FOR_LEAD;
  }

  private static int compareCodePoints(String left, String right) {
    int leftIndex = 0;
    int rightIndex = 0;
    while (leftIndex < left.length() && rightIndex < right.length()) {
      int leftCodePoint = left.codePointAt(leftIndex);
      int rightCodePoint = right.codePointAt(rightIndex);
      if (leftCodePoint != rightCodePoint) {
        return Integer.compare(leftCodePoint, rightCodePoint);
      }
      leftIndex += Character.charCount(leftCodePoint);
      rightIndex += Character.charCount(rightCodePoint);
    }
    return Boolean.compare(leftIndex < left.length(), rightIndex < right.length());
  }
}
