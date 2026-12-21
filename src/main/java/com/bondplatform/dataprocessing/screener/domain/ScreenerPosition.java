package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerSort.COUPON;
import static com.bondplatform.dataprocessing.screener.domain.ScreenerSort.ISSUER;
import static com.bondplatform.dataprocessing.screener.domain.ScreenerSort.MATURITY;
import static com.bondplatform.dataprocessing.screener.domain.ScreenerSort.PRICE;
import static com.bondplatform.dataprocessing.screener.domain.ScreenerSort.RATING;
import static com.bondplatform.dataprocessing.screener.domain.ScreenerSort.VOLUME;
import static com.bondplatform.dataprocessing.screener.domain.ScreenerSort.YTM;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Where a page of the screener list ended (LLD section 20.7): the last row's sort values and ISIN,
 * or the last group's sort value and issuer name. Its text is the position of the list's {@code
 * PageToken}. The next page holds the rows or groups that the same comparator puts strictly after
 * it, so a reload of the copy between pages shifts no unchanged row. A position keeps only the
 * values its sort reads; the others are {@code null} (zero for a volume) and are never compared.
 */
public sealed interface ScreenerPosition {

  /**
   * Returns the position's text, which {@code decodeAfterBond} or {@code decodeAfterGroup} reads.
   */
  String encode();

  /** Returns the sort the position belongs to. */
  ScreenerSort sort();

  /**
   * Reads the position after a row.
   *
   * @param text the position text of a page token
   * @param sort the request's sort, which fixes the fields the text holds
   * @return the position; empty when the text is malformed for that sort (the edge answers {@code
   *     400})
   */
  static Optional<AfterBond> decodeAfterBond(String text, ScreenerSort sort) {
    try {
      // Fields are read in the order AfterBond.encode writes them
      PositionText in = PositionText.reader(text);
      Notch notch = sort == RATING ? in.notch() : null;
      BigDecimal coupon = sort == RATING || sort == COUPON ? in.decimal() : null;
      LocalDate date = sort == MATURITY ? in.date() : null;
      BigDecimal price = sort == PRICE ? in.decimal() : null;
      String name = sort == ISSUER ? in.text() : null;
      BigDecimal yield = sort == YTM ? in.decimal() : null;
      BigInteger volume = sort == VOLUME ? in.integer() : BigInteger.ZERO;
      AfterBond position =
          new AfterBond(sort, notch, coupon, date, price, yield, name, volume, in.isin());
      in.end();
      return Optional.of(position);
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /**
   * Reads the position after a group.
   *
   * @param text the position text of a page token
   * @param sort the request's sort, which fixes the fields the text holds
   * @return the position; empty when the text is malformed for that sort (the edge answers {@code
   *     400})
   */
  static Optional<AfterGroup> decodeAfterGroup(String text, ScreenerSort sort) {
    try {
      // Fields are read in the order AfterGroup.encode writes them
      PositionText in = PositionText.reader(text);
      Notch best = sort == RATING ? in.notch() : null;
      BigDecimal couponMax = sort == COUPON ? in.decimal() : null;
      LocalDate earliest = sort == MATURITY ? in.date() : null;
      BigDecimal lowestPrice = sort == PRICE ? in.decimal() : null;
      BigDecimal highestYield = sort == YTM ? in.decimal() : null;
      BigInteger volume = sort == VOLUME ? in.integer() : BigInteger.ZERO;
      AfterGroup position =
          new AfterGroup(
              sort, best, couponMax, earliest, lowestPrice, highestYield, in.text(), volume);
      in.end();
      return Optional.of(position);
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /**
   * The position after a row: the row's values that {@code sort} reads, and its ISIN.
   *
   * @param sort the sort the position belongs to
   * @param leadNotch the lead notch, for {@link ScreenerSort#RATING}
   * @param couponRate the coupon, for {@link ScreenerSort#RATING} and {@link ScreenerSort#COUPON}
   * @param redemptionDate the redemption date, for {@link ScreenerSort#MATURITY}
   * @param closePrice the close price, for {@link ScreenerSort#PRICE}
   * @param shownYield the shown yield to maturity, for {@link ScreenerSort#YTM}
   * @param issuerName the issuer name, for {@link ScreenerSort#ISSUER}
   * @param volume the requested period's volume, for {@link ScreenerSort#VOLUME}
   * @param isin the row's ISIN
   */
  record AfterBond(
      ScreenerSort sort,
      @Nullable Notch leadNotch,
      @Nullable BigDecimal couponRate,
      @Nullable LocalDate redemptionDate,
      @Nullable BigDecimal closePrice,
      @Nullable BigDecimal shownYield,
      @Nullable String issuerName,
      BigInteger volume,
      Isin isin)
      implements ScreenerPosition, BondSortKey {

    /**
     * Returns the position after a row.
     *
     * @param row the last row of a page
     * @param sort the request's sort
     * @param period the request's volume period
     * @return the row's values that {@code sort} reads, and its ISIN
     */
    public static AfterBond after(ScreenerBond row, ScreenerSort sort, VolumePeriod period) {
      return new AfterBond(
          sort,
          sort == RATING ? row.leadNotch() : null,
          sort == RATING || sort == COUPON ? row.couponRate() : null,
          sort == MATURITY ? row.redemptionDate() : null,
          sort == PRICE ? row.closePrice() : null,
          sort == YTM ? row.shownYield() : null,
          sort == ISSUER ? row.issuerName() : null,
          sort == VOLUME ? row.tradedVolume(period) : BigInteger.ZERO,
          row.isin());
    }

    @Override
    public String encode() {
      String isinText = isin.value();
      return switch (sort) {
        case RATING -> PositionText.write(leadNotch, couponRate, isinText);
        case COUPON -> PositionText.write(couponRate, isinText);
        case MATURITY -> PositionText.write(redemptionDate, isinText);
        case PRICE -> PositionText.write(closePrice, isinText);
        case ISSUER -> PositionText.write(issuerName, isinText);
        case VOLUME -> PositionText.write(volume, isinText);
        case YTM -> PositionText.write(shownYield, isinText);
      };
    }

    /** Returns the stored volume, which is the request's period's. */
    @Override
    public BigInteger tradedVolume(VolumePeriod period) {
      return volume;
    }
  }

  /**
   * The position after a group: the group's sort value for {@code sort}, and its issuer name.
   *
   * @param sort the sort the position belongs to
   * @param bestRating the best lead notch, for {@link ScreenerSort#RATING}
   * @param couponMax the highest coupon, for {@link ScreenerSort#COUPON}
   * @param earliestRedemption the earliest redemption date, for {@link ScreenerSort#MATURITY}
   * @param lowestPrice the lowest price, for {@link ScreenerSort#PRICE}
   * @param highestYield the highest shown yield, for {@link ScreenerSort#YTM}
   * @param issuerName the issuer name, {@code null} for the unnamed group
   * @param tradedVolume the summed volume, for {@link ScreenerSort#VOLUME}
   */
  record AfterGroup(
      ScreenerSort sort,
      @Nullable Notch bestRating,
      @Nullable BigDecimal couponMax,
      @Nullable LocalDate earliestRedemption,
      @Nullable BigDecimal lowestPrice,
      @Nullable BigDecimal highestYield,
      @Nullable String issuerName,
      BigInteger tradedVolume)
      implements ScreenerPosition, GroupSortKey {

    /**
     * Returns the position after a group.
     *
     * @param group the last group of a page
     * @param sort the request's sort
     * @return the group's sort value for {@code sort}, and its issuer name
     */
    public static AfterGroup after(IssuerGroup group, ScreenerSort sort) {
      return new AfterGroup(
          sort,
          sort == RATING ? group.bestRating() : null,
          sort == COUPON ? group.couponMax() : null,
          sort == MATURITY ? group.earliestRedemption() : null,
          sort == PRICE ? group.lowestPrice() : null,
          sort == YTM ? group.highestYield() : null,
          group.issuerName(),
          sort == VOLUME ? group.tradedVolume() : BigInteger.ZERO);
    }

    @Override
    public String encode() {
      return switch (sort) {
        case RATING -> PositionText.write(bestRating, issuerName);
        case COUPON -> PositionText.write(couponMax, issuerName);
        case MATURITY -> PositionText.write(earliestRedemption, issuerName);
        case PRICE -> PositionText.write(lowestPrice, issuerName);
        case ISSUER -> PositionText.write(issuerName);
        case VOLUME -> PositionText.write(tradedVolume, issuerName);
        case YTM -> PositionText.write(highestYield, issuerName);
      };
    }
  }
}
