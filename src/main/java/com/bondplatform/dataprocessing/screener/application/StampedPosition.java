package com.bondplatform.dataprocessing.screener.application;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The position text of a screener list's page token (LLD section 20.7, "Copy stamp"): the {@code
 * latestTradeDate} and as-of date of the copy that issued the token, then the {@code
 * ScreenerPosition} text. The stamp is carried but never compared: when the serving copy has other
 * dates, paging still continues by position.
 *
 * @param latestTradeDate the issuing copy's anchor date, or {@code null} when it had none
 * @param asOfDate the issuing copy's as-of date
 * @param position the position text of the page's last row or group
 */
record StampedPosition(@Nullable LocalDate latestTradeDate, LocalDate asOfDate, String position) {

  private static final char SEPARATOR = ',';
  private static final String NO_DATE = "-";

  /** Returns the text: each date ({@code -} when absent) followed by a comma, then the position. */
  String encode() {
    String anchor = latestTradeDate == null ? NO_DATE : latestTradeDate.toString();
    return anchor + SEPARATOR + asOfDate + SEPARATOR + position;
  }

  /**
   * Reads a stamped position.
   *
   * @param text the position text of a page token
   * @return the stamp and position; empty when the stamp is malformed
   */
  static Optional<StampedPosition> decode(String text) {
    int first = text.indexOf(SEPARATOR);
    int second = text.indexOf(SEPARATOR, first + 1);
    if (first < 0 || second < 0) {
      return Optional.empty();
    }
    try {
      String anchor = text.substring(0, first);
      return Optional.of(
          new StampedPosition(
              anchor.equals(NO_DATE) ? null : LocalDate.parse(anchor),
              LocalDate.parse(text.substring(first + 1, second)),
              text.substring(second + 1)));
    } catch (DateTimeException e) {
      return Optional.empty();
    }
  }
}
