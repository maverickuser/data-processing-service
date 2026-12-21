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
 * equal. Each sort also orders issuer groups by their group sort value, ties going to the issuer
 * name with the unnamed group last. The comparators read stored references and enum ordinals only,
 * so a comparison allocates nothing; sorting {@code n} rows takes {@code O(n log n)} comparisons.
 * The same comparators place a row or group against a {@link ScreenerPosition}.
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
  VOLUME("volume", SortOrder.DESC),
  /**
   * {@code ytm}: the shown yield to maturity, highest first by default; every row without a shown
   * yield (any reason, {@code OUT_OF_RANGE} included) goes last in both orders. Not yet accepted by
   * the query parser (decision 0020, task D-4b).
   */
  YTM("ytm", SortOrder.DESC);

  private static final Comparator<BondSortKey> BY_ISIN =
      Comparator.comparing(row -> row.isin().value());

  /** The rating sort's tie-break, whatever its order: coupon descending, unknown last. */
  private static final Comparator<BondSortKey> BY_COUPON_DESCENDING =
      Comparator.comparing(
          BondSortKey::couponRate, Comparator.nullsLast(Comparator.<BigDecimal>reverseOrder()));

  /** The group sorts' tie-break: issuer name ascending in code-point order, unnamed last. */
  private static final Comparator<GroupSortKey> BY_ISSUER_NAME =
      Comparator.comparing(GroupSortKey::issuerName, Comparator.nullsLast(CodePointOrder::compare));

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
    return keyComparator(order, period)::compare;
  }

  /**
   * Builds the group order of this sort (LLD section 20.7): the group sort value in {@code order}
   * with unknown values last, then the issuer name ascending in code-point order with the unnamed
   * group last. Groups have distinct issuer names, so no two compare equal.
   *
   * @param order the requested order
   * @return the order of the groups of one page request
   */
  public Comparator<IssuerGroup> groupComparator(SortOrder order) {
    return groupKeyComparator(order)::compare;
  }

  /** The row order over sort keys, which also places a row against a page position. */
  Comparator<BondSortKey> keyComparator(SortOrder order, VolumePeriod period) {
    Comparator<BondSortKey> bySortValue =
        switch (this) {
          case RATING ->
              unknownLast(BondSortKey::leadNotch, order.<Notch>apply(Comparator.naturalOrder()))
                  .thenComparing(BY_COUPON_DESCENDING);
          case COUPON ->
              unknownLast(
                  BondSortKey::couponRate, order.apply(Comparator.<BigDecimal>naturalOrder()));
          case MATURITY ->
              unknownLast(
                  BondSortKey::redemptionDate, order.apply(Comparator.<LocalDate>naturalOrder()));
          case PRICE ->
              unknownLast(
                  BondSortKey::closePrice, order.apply(Comparator.<BigDecimal>naturalOrder()));
          case ISSUER ->
              unknownLast(BondSortKey::issuerName, order.<String>apply(CodePointOrder::compare));
          case VOLUME ->
              Comparator.comparing(
                  (BondSortKey row) -> row.tradedVolume(period),
                  order.apply(Comparator.<BigInteger>naturalOrder()));
          case YTM ->
              unknownLast(
                  BondSortKey::shownYield, order.apply(Comparator.<BigDecimal>naturalOrder()));
        };
    return bySortValue.thenComparing(BY_ISIN);
  }

  /** The group order over sort keys, which also places a group against a page position. */
  Comparator<GroupSortKey> groupKeyComparator(SortOrder order) {
    Comparator<GroupSortKey> bySortValue =
        switch (this) {
          case RATING ->
              unknownLast(GroupSortKey::bestRating, order.<Notch>apply(Comparator.naturalOrder()));
          case COUPON ->
              unknownLast(
                  GroupSortKey::couponMax, order.apply(Comparator.<BigDecimal>naturalOrder()));
          case MATURITY ->
              unknownLast(
                  GroupSortKey::earliestRedemption,
                  order.apply(Comparator.<LocalDate>naturalOrder()));
          case PRICE ->
              unknownLast(
                  GroupSortKey::lowestPrice, order.apply(Comparator.<BigDecimal>naturalOrder()));
          case ISSUER ->
              unknownLast(GroupSortKey::issuerName, order.<String>apply(CodePointOrder::compare));
          case VOLUME ->
              Comparator.comparing(
                  GroupSortKey::tradedVolume, order.apply(Comparator.<BigInteger>naturalOrder()));
          case YTM ->
              unknownLast(
                  GroupSortKey::highestYield, order.apply(Comparator.<BigDecimal>naturalOrder()));
        };
    return bySortValue.thenComparing(BY_ISSUER_NAME);
  }

  private static <K, T> Comparator<K> unknownLast(
      Function<K, @Nullable T> sortValue, Comparator<T> knownOrder) {
    return Comparator.comparing(sortValue, Comparator.nullsLast(knownOrder));
  }
}
