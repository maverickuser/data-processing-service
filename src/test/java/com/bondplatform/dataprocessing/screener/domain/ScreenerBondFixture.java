package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Builds screener rows for filter and sort tests, one attribute at a time. */
final class ScreenerBondFixture {

  private String isin = "INE000000001";
  private @Nullable String issuerName = "ISSUER";
  private @Nullable String bseScripCode = "970001";
  private final List<ScreenerRating> ratings = new ArrayList<>();
  private @Nullable BigDecimal couponRate;
  private InterestFrequency interestFrequency = InterestFrequency.OTHER;
  private Structure structure = Structure.NOT_KNOWN;
  private @Nullable LocalDate redemptionDate;
  private boolean matured;
  private @Nullable BigDecimal closePrice;
  private final Map<VolumePeriod, BigInteger> volumes = new EnumMap<>(VolumePeriod.class);
  private Backing backing = Backing.NOT_KNOWN;
  private RepaymentPriority repaymentPriority = RepaymentPriority.NOT_KNOWN;
  private IssuerType issuerType = IssuerType.NOT_KNOWN;
  private YieldFigure yieldToMaturity = YieldFigure.absent(YieldReason.NOT_YET_COMPUTED);
  private @Nullable String bondName;
  private @Nullable String bseShortName;
  private List<String> formerIssuerNames = List.of();
  private @Nullable String industry;
  private TaxTreatment taxTreatment = TaxTreatment.NOT_KNOWN;
  private SharesListed sharesListed = SharesListed.NOT_KNOWN;

  ScreenerBondFixture() {
    for (VolumePeriod period : VolumePeriod.values()) {
      volumes.put(period, BigInteger.ZERO);
    }
  }

  static ScreenerBondFixture bond(String isin) {
    ScreenerBondFixture fixture = new ScreenerBondFixture();
    fixture.isin = isin;
    return fixture;
  }

  ScreenerBondFixture issuer(@Nullable String name) {
    issuerName = name;
    return this;
  }

  ScreenerBondFixture scripCode(@Nullable String code) {
    bseScripCode = code;
    return this;
  }

  /** Adds an agency's current rating; the first notched one, in call order, is the lead. */
  ScreenerBondFixture rated(String agencyName, String text) {
    ratings.add(ScreenerRating.of(agencyName, text, null, null));
    return this;
  }

  ScreenerBondFixture coupon(@Nullable String percent) {
    couponRate = percent == null ? null : new BigDecimal(percent);
    return this;
  }

  ScreenerBondFixture frequency(InterestFrequency frequency) {
    interestFrequency = frequency;
    return this;
  }

  ScreenerBondFixture structure(Structure value) {
    structure = value;
    return this;
  }

  /** Sets the redemption date and the matured flag against an as-of date. */
  ScreenerBondFixture redeems(@Nullable LocalDate date, LocalDate asOfDate) {
    redemptionDate = date;
    matured = Maturity.isMatured(date, asOfDate);
    return this;
  }

  ScreenerBondFixture price(@Nullable String price) {
    closePrice = price == null ? null : new BigDecimal(price);
    return this;
  }

  ScreenerBondFixture volume(VolumePeriod period, long units) {
    volumes.put(period, BigInteger.valueOf(units));
    return this;
  }

  ScreenerBondFixture backing(Backing value) {
    backing = value;
    return this;
  }

  ScreenerBondFixture priority(RepaymentPriority value) {
    repaymentPriority = value;
    return this;
  }

  ScreenerBondFixture issuerType(IssuerType value) {
    issuerType = value;
    return this;
  }

  ScreenerBondFixture bondName(@Nullable String name) {
    bondName = name;
    return this;
  }

  ScreenerBondFixture shortName(@Nullable String name) {
    bseShortName = name;
    return this;
  }

  ScreenerBondFixture formerNames(String... names) {
    formerIssuerNames = List.of(names);
    return this;
  }

  ScreenerBondFixture industry(@Nullable String name) {
    industry = name;
    return this;
  }

  ScreenerBondFixture tax(TaxTreatment value) {
    taxTreatment = value;
    return this;
  }

  ScreenerBondFixture listed(SharesListed value) {
    sharesListed = value;
    return this;
  }

  /** Gives the row a shown yield (0.0769 is 7.69%). */
  ScreenerBondFixture ytm(String value) {
    yieldToMaturity = YieldFigure.shown(new BigDecimal(value));
    return this;
  }

  /** Gives the row a yield with no value and this reason. */
  ScreenerBondFixture noYield(YieldReason reason) {
    yieldToMaturity = YieldFigure.absent(reason);
    return this;
  }

  /** Gives the row a stored value that is out of the shown range, which the sort never reads. */
  ScreenerBondFixture outOfRangeYield(String value) {
    yieldToMaturity = YieldFigure.outOfRange(new BigDecimal(value));
    return this;
  }

  /** Gives the row a stored value of a price too close to maturity, which the sort never reads. */
  ScreenerBondFixture tooCloseYield(String value) {
    yieldToMaturity = YieldFigure.tooCloseToMaturity(new BigDecimal(value));
    return this;
  }

  ScreenerBond build() {
    ScreenerRating lead =
        ratings.stream().filter(rating -> rating.notch() != null).findFirst().orElse(null);
    Set<RatingAgencyGroup> ratedBy = EnumSet.noneOf(RatingAgencyGroup.class);
    ratings.stream()
        .filter(rating -> rating.notch() != null)
        .forEach(rating -> ratedBy.add(rating.agency()));
    boolean defaultOnRecord = ratings.stream().anyMatch(rating -> rating.notch() == Notch.D);
    return new ScreenerBond(
        Isin.of(isin),
        issuerName,
        bseScripCode,
        lead,
        ratings,
        ratedBy,
        couponRate,
        null,
        interestFrequency,
        structure,
        redemptionDate,
        matured,
        new LastTrade(LocalDate.parse("2026-11-27"), closePrice, null, null),
        new TradedVolumes(volumes),
        backing,
        repaymentPriority,
        issuerType,
        defaultOnRecord,
        CreditEnhancement.anyMarked(ratings),
        yieldToMaturity,
        bondName,
        bseShortName,
        formerIssuerNames,
        industry,
        taxTreatment,
        sharesListed,
        null);
  }
}
