package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * One agency's current rating as the screener presents it (LLD sections 20.6 and 20.7), with the
 * notch, grade and agency group derived from the stored text and agency name.
 *
 * @param grade the notch's grade, or {@link RatingGrade#UNRATED} when there is no notch
 * @param notch the notch read from {@code text}, or {@code null} when it has none
 * @param text the rating as stored
 * @param agency the group of {@code agencyName}
 * @param agencyName the agency name as stored
 * @param ratingDate the rating date as stored
 * @param outlook the outlook as stored
 */
public record ScreenerRating(
    RatingGrade grade,
    @Nullable Notch notch,
    @Nullable String text,
    RatingAgencyGroup agency,
    @Nullable String agencyName,
    @Nullable LocalDate ratingDate,
    @Nullable String outlook) {

  /**
   * Rejects a notch that is not the text's, a grade that is not the notch's, and an agency group
   * that is not the agency name's.
   *
   * @throws IllegalArgumentException if any derived value disagrees with its source
   */
  public ScreenerRating {
    if (notch != Notch.read(text).orElse(null)) {
      throw new IllegalArgumentException("Rating notch must be the notch of its text");
    }
    if (grade != gradeOf(notch)) {
      throw new IllegalArgumentException("Rating grade must be the grade of its notch");
    }
    if (agency != RatingAgencyGroup.forAgencyName(agencyName)) {
      throw new IllegalArgumentException(
          "Rating agency group must be the group of its agency name");
    }
  }

  /**
   * Derives a rating's notch, grade and agency group from its stored values.
   *
   * @param agencyName the agency name as stored, possibly {@code null}
   * @param text the rating as stored, possibly {@code null}
   * @param ratingDate the rating date, possibly {@code null}
   * @param outlook the outlook, possibly {@code null}
   * @return the rating; {@link RatingGrade#UNRATED} with no notch when the text has none
   */
  public static ScreenerRating of(
      @Nullable String agencyName,
      @Nullable String text,
      @Nullable LocalDate ratingDate,
      @Nullable String outlook) {
    Notch notch = Notch.read(text).orElse(null);
    return new ScreenerRating(
        gradeOf(notch),
        notch,
        text,
        RatingAgencyGroup.forAgencyName(agencyName),
        agencyName,
        ratingDate,
        outlook);
  }

  private static RatingGrade gradeOf(@Nullable Notch notch) {
    return notch == null ? RatingGrade.UNRATED : notch.grade();
  }
}
