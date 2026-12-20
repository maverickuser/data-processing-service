package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The window a volume series is asked for (LLD section 20.13, decision 0018): a period ending on
 * the anchor date, or chosen first and last days.
 *
 * @param period the window's length when no day is chosen, or {@code null} with a chosen day
 * @param from the chosen first day, or {@code null}
 * @param to the chosen last day, or {@code null}
 */
public record VolumeWindow(
    @Nullable VolumePeriod period, @Nullable LocalDate from, @Nullable LocalDate to) {

  /**
   * Checks that the window is one of the two kinds.
   *
   * @throws IllegalArgumentException when both or neither of a period and a day are given, or the
   *     first day is after the last
   */
  public VolumeWindow {
    if ((period == null) == (from == null && to == null)) {
      throw new IllegalArgumentException("A window is a period or chosen days");
    }
    if (from != null && to != null && from.isAfter(to)) {
      throw new IllegalArgumentException("A window's first day is not after its last");
    }
  }

  /** The window of a period ending on the anchor date. */
  public static VolumeWindow of(VolumePeriod period) {
    return new VolumeWindow(period, null, null);
  }

  /**
   * The window's days against an anchor date. Chosen days are moved into the twelve months the copy
   * covers; a missing last day is the anchor date, and a missing first day is three months before
   * the last.
   *
   * @param anchor the latest trade date held
   * @return the first and last day, both inside the window
   */
  public Days days(LocalDate anchor) {
    if (period != null) {
      return new Days(period.windowStartExclusive(anchor).plusDays(1), anchor);
    }
    LocalDate earliest = VolumePeriod.TWELVE_MONTHS.windowStartExclusive(anchor).plusDays(1);
    LocalDate last = to == null ? anchor : clamp(to, earliest, anchor);
    LocalDate first =
        from == null ? VolumePeriod.THREE_MONTHS.windowStartExclusive(last).plusDays(1) : from;
    LocalDate start = clamp(first, earliest, anchor);
    // A first day after the anchor date, without a last day, is the anchor date alone
    return new Days(start.isAfter(last) ? last : start, last);
  }

  private static LocalDate clamp(LocalDate day, LocalDate earliest, LocalDate latest) {
    if (day.isBefore(earliest)) {
      return earliest;
    }
    return day.isAfter(latest) ? latest : day;
  }

  /** A window's first and last calendar day. */
  public record Days(LocalDate first, LocalDate last) {}
}
