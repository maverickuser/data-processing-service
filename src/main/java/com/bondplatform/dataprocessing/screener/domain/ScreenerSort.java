package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * The {@code sort} parameter of LLD section 20.7, declared in the order of its allow-list, with its
 * default order. Each sort builds one {@link Comparator} over the copy's rows: unknown values go
 * last in both orders, and the ISIN, ascending, breaks every remaining tie, so no two rows compare
 * equal. The comparators read stored references and enum ordinals only, so a comparison allocates
 * nothing; sorting {@code n} rows takes {@code O(n log n)} comparisons.
 */
public enum ScreenerSort {
  /** {@code rating}: the lead rating's rank, best first by default; unrated rows have no rank. */
  RATING("rating", SortOrder.ASC),
  /** {@code coupon}: the coupon, highest first by default. */
  COUPON("coupon", SortOrder.DESC),
  /** {@code maturity}: the redemption date, soonest first by default. */
  MATURITY("maturity", SortOrder.ASC),
  /** {@code price}: the latest close price, lowest first by default. */
  PRICE("price", SortOrder.ASC),
  /** {@code issuer}: the issuer name in code-point order, ascending by default. */
  ISSUER("issuer", SortOrder.ASC),
  /** {@code volume}: the traded volume of the volume period, largest first by default. */
  VOLUME("volume", SortOrder.DESC);

  private static final Comparator<ScreenerBond> BY_ISIN =
      Comparator.comparing(bond -> bond.isin().value());

  /** The rating sort's tie-break, whatever its order: coupon descending, unknown last. */
  private static final Comparator<ScreenerBond> BY_COUPON_DESCENDING =
      Comparator.comparing(
          ScreenerBond::couponRate, Comparator.nullsLast(Comparator.<BigDecimal>reverseOrder()));

  private final String wireName;
  private final SortOrder defaultOrder;

  ScreenerSort(String wireName, SortOrder defaultOrder) {
    this.wireName = wireName;
    this.defaultOrder = defaultOrder;
  }

  /**
   * Returns the sort with a wire name, matched exactly.
   *
   * @param wireName the parameter value, such as {@code rating}
   * @return the sort, or empty for any other value
   */
  public static Optional<ScreenerSort> forWireName(String wireName) {
    return Arrays.stream(values()).filter(sort -> sort.wireName.equals(wireName)).findFirst();
  }

  /** Returns the name used in requests, such as {@code rating}. */
  public String wireName() {
    return wireName;
  }

  /** Returns the order used when the request names none. */
  public SortOrder defaultOrder() {
    return defaultOrder;
  }

  /**
   * Builds the row order of this sort.
   *
   * @param order the requested order
   * @param period the volume period, read only by {@link #VOLUME}
   * @return a total order over rows: the sort value in {@code order} with unknown values last; for
   *     {@link #RATING} then coupon descending with unknown coupons last; then ISIN ascending
   */
  public Comparator<ScreenerBond> comparator(SortOrder order, VolumePeriod period) {
    Comparator<ScreenerBond> bySortValue =
        switch (this) {
          case RATING ->
              unknownLast(ScreenerSort::leadNotch, order.<Notch>apply(Comparator.naturalOrder()))
                  .thenComparing(BY_COUPON_DESCENDING);
          case COUPON ->
              unknownLast(
                  ScreenerBond::couponRate, order.apply(Comparator.<BigDecimal>naturalOrder()));
          case MATURITY ->
              unknownLast(
                  ScreenerBond::redemptionDate, order.apply(Comparator.<LocalDate>naturalOrder()));
          case PRICE ->
              unknownLast(
                  bond -> bond.lastTrade().closePrice(),
                  order.apply(Comparator.<BigDecimal>naturalOrder()));
          case ISSUER ->
              unknownLast(ScreenerBond::issuerName, order.<String>apply(CodePointOrder::compare));
          case VOLUME ->
              Comparator.comparing(
                  (ScreenerBond bond) -> bond.tradedVolume(period),
                  order.apply(Comparator.<BigInteger>naturalOrder()));
        };
    return bySortValue.thenComparing(BY_ISIN);
  }

  /** Notches are declared best first, so their natural order is the rank. */
  private static @Nullable Notch leadNotch(ScreenerBond bond) {
    ScreenerRating lead = bond.rating();
    return lead == null ? null : lead.notch();
  }

  private static <T> Comparator<ScreenerBond> unknownLast(
      Function<ScreenerBond, @Nullable T> sortValue, Comparator<T> knownOrder) {
    return Comparator.comparing(sortValue, Comparator.nullsLast(knownOrder));
  }
}
