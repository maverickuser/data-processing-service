package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The raw values of one screener load (LLD section 20.9), all read in one transaction so they show
 * one moment: the anchor date, every universe security, and each one's current ratings.
 *
 * @param anchorDate the latest trade date of any BSE summary, or {@code null} when there is none
 * @param securities every universe security, each ISIN once
 * @param currentRatings each universe security's current ratings, one per agency; a security
 *     without ratings may be absent
 */
public record ScreenerLoad(
    @Nullable LocalDate anchorDate,
    List<ScreenerSecurityRow> securities,
    Map<Isin, List<CurrentRatingRow>> currentRatings) {

  /** The load of a database without BSE summaries: no anchor and an empty universe. */
  public static final ScreenerLoad NO_ANCHOR = new ScreenerLoad(null, List.of(), Map.of());

  /**
   * Keeps unmodifiable copies of the rows.
   *
   * @throws IllegalArgumentException if there are rows without an anchor date, or an ISIN appears
   *     twice
   */
  public ScreenerLoad {
    securities = List.copyOf(securities);
    currentRatings =
        currentRatings.entrySet().stream()
            .collect(
                Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> List.copyOf(e.getValue())));
    if (anchorDate == null && !(securities.isEmpty() && currentRatings.isEmpty())) {
      throw new IllegalArgumentException("A load without an anchor date has no rows");
    }
    if (securities.stream().map(ScreenerSecurityRow::isin).distinct().count()
        != securities.size()) {
      throw new IllegalArgumentException("A load holds each security once");
    }
  }

  /** Returns the anchor date, or empty when no BSE summary exists. */
  public Optional<LocalDate> anchor() {
    return Optional.ofNullable(anchorDate);
  }

  /** Returns a security's current ratings, one per agency, or an empty list when it has none. */
  public List<CurrentRatingRow> currentRatingsOf(Isin isin) {
    return currentRatings.getOrDefault(isin, List.of());
  }
}
