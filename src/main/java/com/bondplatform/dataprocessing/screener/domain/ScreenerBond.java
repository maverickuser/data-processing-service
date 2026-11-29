package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigInteger;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One screener row with its derived attributes (LLD sections 20.6 and 20.7), built by {@link
 * ScreenerRowBuilder}.
 *
 * @param isin the security
 * @param issuerName the issuer name as stored
 * @param bseScripCode the BSE scrip code of the latest summary, as stored
 * @param rating the lead rating, or {@code null} when the row is {@link RatingGrade#UNRATED}
 * @param ratings every agency's current rating, by agency preference then agency name
 * @param ratedBy the agency groups of the current ratings that have a notch; empty when unrated
 * @param lastTrade the latest BSE summary, its fields as stored
 * @param tradedVolumes the traded-volume sums of every period
 * @param defaultOnRecord whether any agency's current rating has notch {@code D}
 */
public record ScreenerBond(
    Isin isin,
    @Nullable String issuerName,
    @Nullable String bseScripCode,
    @Nullable ScreenerRating rating,
    List<ScreenerRating> ratings,
    Set<RatingAgencyGroup> ratedBy,
    LastTrade lastTrade,
    TradedVolumes tradedVolumes,
    boolean defaultOnRecord) {

  /**
   * Keeps unmodifiable copies of the collections.
   *
   * @throws IllegalArgumentException if the lead rating has no notch
   */
  public ScreenerBond {
    if (rating != null && rating.notch() == null) {
      throw new IllegalArgumentException("A lead rating must have a notch");
    }
    ratings = List.copyOf(ratings);
    EnumSet<RatingAgencyGroup> groups = EnumSet.noneOf(RatingAgencyGroup.class);
    groups.addAll(ratedBy);
    ratedBy = Collections.unmodifiableSet(groups);
  }

  /** Returns the lead rating's grade, or {@link RatingGrade#UNRATED} without a lead rating. */
  public RatingGrade grade() {
    return rating == null ? RatingGrade.UNRATED : rating.grade();
  }

  /** Returns the traded volume of one period, in bond units. */
  public BigInteger tradedVolume(VolumePeriod period) {
    return tradedVolumes.forPeriod(period);
  }
}
