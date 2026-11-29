package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import java.time.Period;
import java.util.Arrays;
import java.util.Optional;

/**
 * A traded-volume period of the {@code volumePeriod} parameter (LLD sections 20.6 and 20.7),
 * declared in the order of its allow-list. A period {@code P} covers the trade dates in {@code
 * (anchor − P, anchor]}.
 */
public enum VolumePeriod {
  /** {@code 1D}: the anchor date only. */
  ONE_DAY("1D", Period.ofDays(1)),
  /** {@code 1W}: 7 days. */
  ONE_WEEK("1W", Period.ofDays(7)),
  /** {@code 1M}: 1 calendar month. */
  ONE_MONTH("1M", Period.ofMonths(1)),
  /** {@code 2M}: 2 calendar months. */
  TWO_MONTHS("2M", Period.ofMonths(2)),
  /** {@code 3M}: 3 calendar months. */
  THREE_MONTHS("3M", Period.ofMonths(3)),
  /** {@code 4M}: 4 calendar months. */
  FOUR_MONTHS("4M", Period.ofMonths(4)),
  /** {@code 5M}: 5 calendar months. */
  FIVE_MONTHS("5M", Period.ofMonths(5)),
  /** {@code 6M}: 6 calendar months. */
  SIX_MONTHS("6M", Period.ofMonths(6)),
  /** {@code 7M}: 7 calendar months. */
  SEVEN_MONTHS("7M", Period.ofMonths(7)),
  /** {@code 8M}: 8 calendar months. */
  EIGHT_MONTHS("8M", Period.ofMonths(8)),
  /** {@code 9M}: 9 calendar months. */
  NINE_MONTHS("9M", Period.ofMonths(9)),
  /** {@code 10M}: 10 calendar months. */
  TEN_MONTHS("10M", Period.ofMonths(10)),
  /** {@code 11M}: 11 calendar months. */
  ELEVEN_MONTHS("11M", Period.ofMonths(11)),
  /** {@code 12M}: 12 calendar months, the whole universe window. */
  TWELVE_MONTHS("12M", Period.ofMonths(12));

  private final String wireName;
  private final Period length;

  VolumePeriod(String wireName, Period length) {
    this.wireName = wireName;
    this.length = length;
  }

  /**
   * Returns the period with a wire name, matched exactly.
   *
   * @param wireName the parameter value, such as {@code 1M}
   * @return the period, or empty when no period has that wire name
   */
  public static Optional<VolumePeriod> forWireName(String wireName) {
    return Arrays.stream(values()).filter(period -> period.wireName.equals(wireName)).findFirst();
  }

  /** Returns the name used in requests and responses, such as {@code 1W} or {@code 12M}. */
  public String wireName() {
    return wireName;
  }

  /**
   * Returns the exclusive start of this period's window: the anchor minus the period, in days for
   * {@code 1D} and {@code 1W} and in calendar months otherwise.
   *
   * @param anchor the copy's anchor date, the window's inclusive end
   * @return the latest trade date that is outside the window
   */
  public LocalDate windowStartExclusive(LocalDate anchor) {
    return anchor.minus(length);
  }
}
