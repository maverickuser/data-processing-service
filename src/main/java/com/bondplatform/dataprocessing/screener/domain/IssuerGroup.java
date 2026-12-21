package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One issuer's row in group mode (LLD section 20.7): the aggregates of the matching rows that share
 * an issuer name, or of the rows without one.
 *
 * @param issuerName the issuer name, or {@code null} for the group of rows without one
 * @param bondCount the number of rows, at least 1
 * @param bestRating the best lead notch among the rows, or {@code null} when none is rated
 * @param worstRating the worst lead notch among the rows, or {@code null} when none is rated
 * @param couponMin the lowest known coupon, or {@code null} when no row has one
 * @param couponMax the highest known coupon, or {@code null} when no row has one
 * @param earliestRedemption the earliest known redemption date, or {@code null} when none is known
 * @param latestRedemption the latest known redemption date, or {@code null} when none is known
 * @param lowestPrice the lowest known latest close price, read by the price sort only and not part
 *     of the response; {@code null} when none is known
 * @param highestYield the highest shown yield to maturity, read by the yield sort only and not part
 *     of the response; {@code null} when no row shows one
 * @param tradedVolume the rows' traded volume of the requested period, summed
 * @param issuerType the rows' common issuer type, or {@link IssuerType#NOT_KNOWN} when they differ
 * @param defaultOnRecordCount the number of rows that are a recorded default
 * @param bond the single row when {@code bondCount} is 1, otherwise {@code null}
 */
public record IssuerGroup(
    @Nullable String issuerName,
    int bondCount,
    @Nullable Notch bestRating,
    @Nullable Notch worstRating,
    @Nullable BigDecimal couponMin,
    @Nullable BigDecimal couponMax,
    @Nullable LocalDate earliestRedemption,
    @Nullable LocalDate latestRedemption,
    @Nullable BigDecimal lowestPrice,
    @Nullable BigDecimal highestYield,
    BigInteger tradedVolume,
    IssuerType issuerType,
    int defaultOnRecordCount,
    @Nullable ScreenerBond bond)
    implements GroupSortKey {

  /**
   * Checks the counts.
   *
   * @throws IllegalArgumentException if {@code bondCount} is below 1, {@code defaultOnRecordCount}
   *     is outside {@code 0..bondCount}, or {@code bond} is present when {@code bondCount} is not 1
   *     or absent when it is
   */
  public IssuerGroup {
    if (bondCount < 1 || defaultOnRecordCount < 0 || defaultOnRecordCount > bondCount) {
      throw new IllegalArgumentException("Group counts must be within the group");
    }
    if ((bond != null) != (bondCount == 1)) {
      throw new IllegalArgumentException("A group carries its bond exactly when it has one");
    }
  }

  /**
   * Groups rows by issuer name, the rows without one forming one group.
   *
   * @param rows the matching rows, in any order
   * @param period the volume period whose volumes are summed
   * @return one group per distinct issuer name, the unnamed group included when a row has no name,
   *     in no particular order
   */
  public static List<IssuerGroup> groupByIssuer(List<ScreenerBond> rows, VolumePeriod period) {
    Map<IssuerGroupKey, Aggregate> aggregates = new LinkedHashMap<>();
    for (ScreenerBond row : rows) {
      aggregates
          .computeIfAbsent(new IssuerGroupKey(row.issuerName()), key -> new Aggregate(row))
          .add(row, period);
    }
    List<IssuerGroup> groups = new ArrayList<>(aggregates.size());
    for (Aggregate aggregate : aggregates.values()) {
      groups.add(aggregate.toGroup());
    }
    return groups;
  }

  /** Returns the group's {@code groupKey}. */
  public IssuerGroupKey groupKey() {
    return new IssuerGroupKey(issuerName);
  }

  /** The running aggregates of one group while its rows are read; local to one call. */
  private static final class Aggregate {
    private final ScreenerBond first;
    private int bondCount;
    private @Nullable Notch bestRating;
    private @Nullable Notch worstRating;
    private @Nullable BigDecimal couponMin;
    private @Nullable BigDecimal couponMax;
    private @Nullable LocalDate earliestRedemption;
    private @Nullable LocalDate latestRedemption;
    private @Nullable BigDecimal lowestPrice;
    private @Nullable BigDecimal highestYield;
    private BigInteger tradedVolume = BigInteger.ZERO;
    private IssuerType issuerType;
    private int defaultOnRecordCount;

    Aggregate(ScreenerBond first) {
      this.first = first;
      this.issuerType = first.issuerType();
    }

    void add(ScreenerBond row, VolumePeriod period) {
      bondCount++;
      bestRating = least(bestRating, row.leadNotch(), Comparator.naturalOrder());
      worstRating = least(worstRating, row.leadNotch(), Comparator.reverseOrder());
      couponMin = least(couponMin, row.couponRate(), Comparator.naturalOrder());
      couponMax = least(couponMax, row.couponRate(), Comparator.reverseOrder());
      earliestRedemption =
          least(earliestRedemption, row.redemptionDate(), Comparator.naturalOrder());
      latestRedemption = least(latestRedemption, row.redemptionDate(), Comparator.reverseOrder());
      lowestPrice = least(lowestPrice, row.closePrice(), Comparator.naturalOrder());
      highestYield = least(highestYield, row.shownYield(), Comparator.reverseOrder());
      tradedVolume = tradedVolume.add(row.tradedVolume(period));
      if (row.issuerType() != issuerType) {
        issuerType = IssuerType.NOT_KNOWN;
      }
      if (row.defaultOnRecord()) {
        defaultOnRecordCount++;
      }
    }

    IssuerGroup toGroup() {
      return new IssuerGroup(
          first.issuerName(),
          bondCount,
          bestRating,
          worstRating,
          couponMin,
          couponMax,
          earliestRedemption,
          latestRedemption,
          lowestPrice,
          highestYield,
          tradedVolume,
          issuerType,
          defaultOnRecordCount,
          bondCount == 1 ? first : null);
    }

    /** The first of two values by an order, an unknown value never winning over a known one. */
    private static <T> @Nullable T least(
        @Nullable T current, @Nullable T candidate, Comparator<? super T> order) {
      if (current == null) {
        return candidate;
      }
      return candidate != null && order.compare(candidate, current) < 0 ? candidate : current;
    }
  }
}
