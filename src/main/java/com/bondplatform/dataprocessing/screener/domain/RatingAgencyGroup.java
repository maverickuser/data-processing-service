package com.bondplatform.dataprocessing.screener.domain;

import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The group of a rating agency (LLD section 20.6). The constant names are the wire names of the
 * {@code ratingAgency} filter and of every {@code agency} in a response, declared in the order of
 * that allow-list (LLD section 20.7); the agency preference used for the lead rating is {@link
 * #byPreference()}.
 */
public enum RatingAgencyGroup {
  /** Agency names starting {@code CRISIL}; preferred first. */
  CRISIL(1),
  /** Agency names starting {@code ICRA}; preferred second. */
  ICRA(2),
  /** Agency names starting {@code INDIA RATING}; preferred fourth. */
  INDIA_RATINGS(4),
  /** Agency names starting {@code CARE}; preferred third. */
  CARE(3),
  /** Any other agency name, or none; preferred last. */
  OTHER(5);

  private static final Comparator<RatingAgencyGroup> BY_PREFERENCE =
      Comparator.comparingInt(RatingAgencyGroup::preferenceRank);

  /** A run of Unicode whitespace, {@code -} or {@code _}, which names compare as one space. */
  private static final Pattern SEPARATOR_RUN = Pattern.compile("[\\p{IsWhite_Space}_-]+");

  private final int preferenceRank;

  RatingAgencyGroup(int preferenceRank) {
    this.preferenceRank = preferenceRank;
  }

  /**
   * Returns the group of an agency name, matched on the start of the name once it is uppercased,
   * {@code -} and {@code _} are read as spaces, every run of Unicode whitespace (no-break space
   * included) is one space, and the ends are trimmed.
   *
   * @param agencyName the agency name as stored, possibly {@code null} or blank
   * @return the matching group, or {@link #OTHER} for any other name or none
   */
  public static RatingAgencyGroup forAgencyName(@Nullable String agencyName) {
    if (agencyName == null) {
      return OTHER;
    }
    String name =
        SEPARATOR_RUN.matcher(agencyName).replaceAll(" ").strip().toUpperCase(Locale.ROOT);
    if (name.startsWith("CRISIL")) {
      return CRISIL;
    }
    if (name.startsWith("ICRA")) {
      return ICRA;
    }
    if (name.startsWith("INDIA RATING")) {
      return INDIA_RATINGS;
    }
    if (name.startsWith("CARE")) {
      return CARE;
    }
    return OTHER;
  }

  /**
   * Returns the agency preference order: {@code CRISIL}, {@code ICRA}, {@code CARE}, {@code
   * INDIA_RATINGS}, then {@code OTHER}, most preferred first.
   */
  public static Comparator<RatingAgencyGroup> byPreference() {
    return BY_PREFERENCE;
  }

  /** Returns this group's place in the agency preference, from 1 (most preferred) to 5. */
  public int preferenceRank() {
    return preferenceRank;
  }
}
