package com.bondplatform.dataprocessing.screener.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The immutable in-memory screener copy of one execution environment (LLD section 20.9): every
 * universe row with its derived attributes, the two dates the copy fixes when it is loaded (section
 * 20.6), and when it was loaded. Safe to read concurrently.
 *
 * @param rows every universe row, each ISIN once
 * @param anchorDate the latest BSE trade date at load ({@code latestTradeDate}), or {@code null}
 *     when there was no BSE summary
 * @param asOfDate the {@code Asia/Kolkata} date at load, the "today" of every date rule
 * @param loadedAt the clock time of the load, from which the copy's age is measured
 */
public record ScreenerCopy(
    List<ScreenerBond> rows, @Nullable LocalDate anchorDate, LocalDate asOfDate, Instant loadedAt) {

  /** The zone whose calendar date is the as-of date. */
  public static final ZoneId AS_OF_ZONE = ZoneId.of("Asia/Kolkata");

  /**
   * Keeps an unmodifiable copy of the rows.
   *
   * @throws IllegalArgumentException if there are rows without an anchor date
   */
  public ScreenerCopy {
    rows = List.copyOf(rows);
    if (anchorDate == null && !rows.isEmpty()) {
      throw new IllegalArgumentException("A copy without an anchor date has no rows");
    }
  }

  /**
   * Returns the as-of date of a copy loaded at an instant: that instant's date in {@code
   * Asia/Kolkata}.
   */
  public static LocalDate asOfDateAt(Instant loadedAt) {
    return LocalDate.ofInstant(loadedAt, AS_OF_ZONE);
  }

  /** Returns the anchor date, or empty when the copy was loaded without any BSE summary. */
  public Optional<LocalDate> anchor() {
    return Optional.ofNullable(anchorDate);
  }
}
