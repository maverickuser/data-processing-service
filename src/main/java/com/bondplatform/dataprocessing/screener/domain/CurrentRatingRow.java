package com.bondplatform.dataprocessing.screener.domain;

import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * One agency's current rating of a security as loaded for the screener copy (LLD section 20.9,
 * second load statement): the observation chosen for that agency by the rule of section 13.6.
 *
 * @param agencyName the {@code rating_agency_name} as stored
 * @param rating the rating text as stored
 * @param ratingDate the rating date as stored
 * @param outlook the outlook as stored
 * @param firstRecordedAt when the observation was first recorded
 */
public record CurrentRatingRow(
    @Nullable String agencyName,
    @Nullable String rating,
    @Nullable LocalDate ratingDate,
    @Nullable String outlook,
    Instant firstRecordedAt) {

  /** Returns this rating with its notch, grade and agency group derived. */
  public ScreenerRating toScreenerRating() {
    return ScreenerRating.of(agencyName, rating, ratingDate, outlook);
  }
}
