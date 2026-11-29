package com.bondplatform.dataprocessing.screener.domain;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Builds a screener row from its loaded raw values by the rules of LLD section 20.6. Pure: it reads
 * nothing but its arguments and keeps no state, so one instance may build every row of a copy.
 */
public final class ScreenerRowBuilder {

  /** Creates a builder. */
  public ScreenerRowBuilder() {}

  /**
   * Builds one row.
   *
   * <p>The ratings list holds every current rating in {@link CurrentRatingOrder#forListing()}
   * order. The lead rating is the first rating with a notch in {@link CurrentRatingOrder#forLead()}
   * order, so ratings without a notch are skipped; with none the row is unrated. The rated-by set
   * holds the agency groups of the ratings with a notch, and the row is a recorded default when any
   * current rating has notch {@code D}, whatever the lead rating is.
   *
   * @param security the security's loaded scalar values, latest trade and volumes
   * @param currentRatings each agency's current rating of the security, in any order
   * @return the row
   */
  public ScreenerBond build(ScreenerSecurityRow security, List<CurrentRatingRow> currentRatings) {
    List<ScreenerRating> ratings =
        currentRatings.stream()
            .sorted(CurrentRatingOrder.forListing())
            .map(CurrentRatingRow::toScreenerRating)
            .toList();
    return new ScreenerBond(
        security.isin(),
        security.issuerName(),
        security.bseScripCode(),
        leadRating(currentRatings),
        ratings,
        ratedBy(ratings),
        security.lastTrade(),
        security.tradedVolumes(),
        ratings.stream().anyMatch(rating -> rating.notch() == Notch.D));
  }

  private static @Nullable ScreenerRating leadRating(List<CurrentRatingRow> currentRatings) {
    return currentRatings.stream()
        .sorted(CurrentRatingOrder.forLead())
        .map(CurrentRatingRow::toScreenerRating)
        .filter(rating -> rating.notch() != null)
        .findFirst()
        .orElse(null);
  }

  private static Set<RatingAgencyGroup> ratedBy(List<ScreenerRating> ratings) {
    Set<RatingAgencyGroup> groups = EnumSet.noneOf(RatingAgencyGroup.class);
    ratings.stream()
        .filter(rating -> rating.notch() != null)
        .forEach(rating -> groups.add(rating.agency()));
    return groups;
  }
}
