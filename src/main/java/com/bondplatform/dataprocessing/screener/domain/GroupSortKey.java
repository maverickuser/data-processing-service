package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The values the group sorts of {@link ScreenerSort} read (LLD section 20.7). A group and a page
 * position after a group both have them, so one comparator orders groups and finds the groups after
 * a position.
 */
interface GroupSortKey {

  /** Returns the best lead notch of the group's rows, or {@code null} when none is rated. */
  @Nullable Notch bestRating();

  /** Returns the highest coupon of the group's rows, or {@code null} when none is known. */
  @Nullable BigDecimal couponMax();

  /** Returns the earliest redemption date, or {@code null} when none is known. */
  @Nullable LocalDate earliestRedemption();

  /** Returns the lowest latest close price, or {@code null} when none is known. */
  @Nullable BigDecimal lowestPrice();

  /** Returns the highest shown yield of the group's rows, or {@code null} when none is shown. */
  @Nullable BigDecimal highestYield();

  /** Returns the issuer name, or {@code null} for the group of rows without one. */
  @Nullable String issuerName();

  /** Returns the summed traded volume of the requested period, in bond units. */
  BigInteger tradedVolume();
}
