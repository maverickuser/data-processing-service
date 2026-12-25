package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.application.ScreenerBondList;
import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.DataAge;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroup;
import com.bondplatform.dataprocessing.screener.domain.IssuerType;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.Notch;
import com.bondplatform.dataprocessing.screener.domain.RatingAgencyGroup;
import com.bondplatform.dataprocessing.screener.domain.RatingGrade;
import com.bondplatform.dataprocessing.screener.domain.RepaymentPriority;
import com.bondplatform.dataprocessing.screener.domain.ScheduleNote;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRating;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.Structure;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.TimeToMaturity;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The body of {@code GET /v1/screener/bonds} (LLD section 20.7): every property present, a value
 * without a source {@code null}. Its only yield is {@code ytm} (decision 0020); since decision 0024
 * a row carries the latest BSE short name, the industry, the tax treatment and the listed shares,
 * and no other bond page field. It never holds an NSE symbol, an outstanding principal, a field
 * source, a storage location or a source URL (AC-7, AC-8). Enum values are their constant names,
 * except a volume period and a notch, which are written as their wire names ({@code 1M}, {@code
 * AA+}). {@code latestTradeAgeDays} and {@code stale} are the data age of {@code latestTradeDate}
 * (decision 0016), {@code null} with it.
 */
record ScreenerBondPageResponse(
    @Nullable LocalDate latestTradeDate,
    LocalDate asOfDate,
    @Nullable Long latestTradeAgeDays,
    @Nullable Boolean stale,
    String volumePeriod,
    List<Bond> items,
    @Nullable List<Group> groups,
    @Nullable String nextToken) {

  /** Maps a page of the list, row volumes summed over the page's volume period. */
  static ScreenerBondPageResponse of(ScreenerBondList page) {
    VolumePeriod period = page.volumePeriod();
    List<IssuerGroup> groups = page.groups();
    DataAge age = DataAge.of(page.latestTradeDate(), page.asOfDate());
    return new ScreenerBondPageResponse(
        page.latestTradeDate(),
        page.asOfDate(),
        age == null ? null : age.days(),
        age == null ? null : age.stale(),
        period.wireName(),
        page.items().stream().map(bond -> Bond.of(bond, period, page.asOfDate())).toList(),
        groups == null
            ? null
            : groups.stream().map(group -> Group.of(group, period, page.asOfDate())).toList(),
        page.nextToken());
  }

  /** One bond. */
  record Bond(
      String isin,
      @Nullable String issuerName,
      @Nullable String bseScripCode,
      @Nullable String bseShortName,
      @Nullable Rating rating,
      List<Rating> ratings,
      @Nullable Percent couponRate,
      @Nullable BigDecimal incomePerLakhFaceValuePerYear,
      InterestFrequency interestFrequency,
      Structure structure,
      @Nullable LocalDate redemptionDate,
      boolean matured,
      @Nullable TimeToMaturity timeToMaturity,
      LatestTrade lastTrade,
      BigInteger tradedVolume,
      Backing backing,
      RepaymentPriority repaymentPriority,
      IssuerType issuerType,
      @Nullable String industry,
      TaxTreatment taxTreatment,
      SharesListed sharesListed,
      boolean defaultOnRecord,
      boolean creditEnhanced,
      YieldFigureResponse ytm,
      @Nullable String noYieldReason,
      @Nullable ScheduleNote scheduleNote) {

    static Bond of(ScreenerBond bond, VolumePeriod period, LocalDate asOfDate) {
      ScreenerRating lead = bond.rating();
      LastTrade trade = bond.lastTrade();
      return new Bond(
          bond.isin().value(),
          bond.issuerName(),
          bond.bseScripCode(),
          bond.bseShortName(),
          lead == null ? null : Rating.of(lead),
          bond.ratings().stream().map(Rating::of).toList(),
          Percent.of(bond.couponRate()),
          bond.incomePerLakhFaceValuePerYear(),
          bond.interestFrequency(),
          bond.structure(),
          bond.redemptionDate(),
          bond.matured(),
          TimeToMaturity.of(bond.redemptionDate(), asOfDate),
          new LatestTrade(
              trade.tradeDate(), trade.closePrice(), trade.faceValue(), trade.tradedVolume()),
          bond.tradedVolume(period),
          bond.backing(),
          bond.repaymentPriority(),
          bond.issuerType(),
          bond.industry(),
          bond.taxTreatment(),
          bond.sharesListed(),
          bond.defaultOnRecord(),
          bond.creditEnhanced(),
          YieldFigureResponse.of(bond.yieldToMaturity()),
          bond.noYieldReason(),
          bond.scheduleNote());
    }
  }

  /** One agency's current rating; {@code notch} is the notch's label, such as {@code AA+}. */
  record Rating(
      RatingGrade grade,
      @Nullable String notch,
      @Nullable String text,
      RatingAgencyGroup agency,
      @Nullable String agencyName,
      @Nullable LocalDate ratingDate,
      @Nullable String outlook) {

    static Rating of(ScreenerRating rating) {
      Notch notch = rating.notch();
      return new Rating(
          rating.grade(),
          notch == null ? null : notch.label(),
          rating.text(),
          rating.agency(),
          rating.agencyName(),
          rating.ratingDate(),
          rating.outlook());
    }
  }

  /** The latest BSE daily market summary, values as stored. */
  record LatestTrade(
      LocalDate tradeDate,
      @Nullable BigDecimal closePrice,
      @Nullable BigDecimal faceValue,
      @Nullable BigInteger tradedVolume) {}

  /** A percentage in percentage points: {@code {"value": 8.94, "unit": "PERCENT"}}. */
  record Percent(BigDecimal value, String unit) {

    static @Nullable Percent of(@Nullable BigDecimal value) {
      return value == null ? null : new Percent(value, "PERCENT");
    }
  }

  /** One issuer's bonds among the matching rows. */
  record Group(
      String groupKey,
      @Nullable String issuerName,
      int bondCount,
      @Nullable GradeNotch bestRating,
      @Nullable GradeNotch worstRating,
      @Nullable CouponRange couponRange,
      @Nullable MaturityRange maturityRange,
      BigInteger tradedVolume,
      IssuerType issuerType,
      int defaultOnRecordCount,
      @Nullable Bond bond) {

    static Group of(IssuerGroup group, VolumePeriod period, LocalDate asOfDate) {
      BigDecimal couponMin = group.couponMin();
      BigDecimal couponMax = group.couponMax();
      LocalDate earliest = group.earliestRedemption();
      LocalDate latest = group.latestRedemption();
      ScreenerBond bond = group.bond();
      return new Group(
          group.groupKey().encode(),
          group.issuerName(),
          group.bondCount(),
          GradeNotch.of(group.bestRating()),
          GradeNotch.of(group.worstRating()),
          couponMin == null || couponMax == null
              ? null
              : new CouponRange(
                  new Percent(couponMin, "PERCENT"), new Percent(couponMax, "PERCENT")),
          earliest == null || latest == null ? null : new MaturityRange(earliest, latest),
          group.tradedVolume(),
          group.issuerType(),
          group.defaultOnRecordCount(),
          bond == null ? null : Bond.of(bond, period, asOfDate));
    }
  }

  /** A lead rating's grade and notch label. */
  record GradeNotch(RatingGrade grade, String notch) {

    static @Nullable GradeNotch of(@Nullable Notch notch) {
      return notch == null ? null : new GradeNotch(notch.grade(), notch.label());
    }
  }

  /** The lowest and highest coupon of a group. */
  record CouponRange(Percent min, Percent max) {}

  /** The earliest and latest redemption date of a group. */
  record MaturityRange(LocalDate earliest, LocalDate latest) {}
}
