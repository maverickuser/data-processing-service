package com.bondplatform.dataprocessing.contract.domain;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The tables a mapping contract may write to and the internal fields each one has (LLD sections 15
 * and 22.1).
 *
 * <p>A mapping contract is checked against this closed set at startup, so it cannot name a table
 * outside the accepted securities data, misspell an internal field, map a value of the wrong type
 * (text into a date column, a decimal into a whole-number column), or leave out a constant the
 * table requires.
 */
public final class InternalModel {

  /** The table that holds one row per security, trade date, and exchange. */
  public static final String DAILY_MARKET_SUMMARIES =
      "securities_data.security_daily_market_summaries";

  /** The table that holds one BSE reported-trades row per security, trade date, and exchange. */
  public static final String REPORTED_TRADE_SUMMARIES =
      "securities_data.security_reported_trade_summaries";

  /** The table that holds one row per security. */
  public static final String SECURITIES = "securities_data.securities";

  /** The table that holds a security's scheduled payments. */
  public static final String CASH_FLOWS = "securities_data.security_cash_flows";

  /** The table that holds a security's exchange listings. */
  public static final String LISTINGS = "securities_data.security_listings";

  /** The table that holds a security's credit-rating observations. */
  public static final String RATINGS = "securities_data.security_ratings";

  /** The table that holds the assets securing a security. */
  public static final String COLLATERAL_ASSETS = "securities_data.security_collateral_assets";

  /** The table that holds a security's guarantees (decision 0022). */
  public static final String GUARANTEES = "securities_data.security_guarantees";

  private static final Map<String, Target> TARGETS =
      Map.of(
          DAILY_MARKET_SUMMARIES,
          Target.record(
              Map.ofEntries(
                  Map.entry("isin", FieldType.TEXT),
                  Map.entry("securityCode", FieldType.TEXT),
                  Map.entry("securityShortName", FieldType.TEXT),
                  Map.entry("openPrice", FieldType.DECIMAL),
                  Map.entry("highPrice", FieldType.DECIMAL),
                  Map.entry("lowPrice", FieldType.DECIMAL),
                  Map.entry("closePrice", FieldType.DECIMAL),
                  Map.entry("tradedVolume", FieldType.INTEGER),
                  Map.entry("numberOfTrades", FieldType.INTEGER),
                  Map.entry("turnover", FieldType.DECIMAL),
                  Map.entry("faceValue", FieldType.DECIMAL))),
          REPORTED_TRADE_SUMMARIES,
          Target.record(
              Map.ofEntries(
                  Map.entry("isin", FieldType.TEXT),
                  Map.entry("securityCode", FieldType.TEXT),
                  Map.entry("couponRate", FieldType.PERCENT),
                  Map.entry("maturityDate", FieldType.DATE),
                  Map.entry("lastTradedPrice", FieldType.DECIMAL),
                  Map.entry("weightedAveragePrice", FieldType.DECIMAL),
                  Map.entry("weightedAverageYield", FieldType.PERCENT),
                  Map.entry("turnoverLakh", FieldType.DECIMAL),
                  Map.entry("faceValue", FieldType.DECIMAL))),
          SECURITIES,
          Target.record(
              Map.ofEntries(
                  Map.entry("issuerName", FieldType.TEXT),
                  Map.entry("issuerOwnershipType", FieldType.TEXT),
                  Map.entry("instrumentType", FieldType.TEXT),
                  Map.entry("allotmentDate", FieldType.DATE),
                  Map.entry("redemptionDate", FieldType.DATE),
                  Map.entry("originalFaceValue", FieldType.DECIMAL),
                  Map.entry("totalIssueSize", FieldType.DECIMAL),
                  Map.entry("seniorityRepayment", FieldType.TEXT),
                  Map.entry("collateralStatus", FieldType.TEXT),
                  Map.entry("assetCoverageBasis", FieldType.TEXT),
                  Map.entry("assetCoverage", FieldType.PERCENT),
                  Map.entry("couponRate", FieldType.PERCENT),
                  Map.entry("couponType", FieldType.TEXT),
                  Map.entry("securityName", FieldType.TEXT),
                  Map.entry("formerIssuerName1", FieldType.TEXT),
                  Map.entry("formerIssuerName2", FieldType.TEXT),
                  Map.entry("formerIssuerName3", FieldType.TEXT),
                  Map.entry("issuerCin", FieldType.TEXT),
                  Map.entry("issuerNature", FieldType.TEXT),
                  Map.entry("industryMacro", FieldType.TEXT),
                  Map.entry("industrySector", FieldType.TEXT),
                  Map.entry("industry", FieldType.TEXT),
                  Map.entry("industryBasic", FieldType.TEXT),
                  Map.entry("issueMode", FieldType.TEXT),
                  Map.entry("taxFree", FieldType.TEXT),
                  Map.entry("incomeTaxSection", FieldType.TEXT),
                  Map.entry("subscriptionOpeningDate", FieldType.DATE),
                  Map.entry("subscriptionScheduledClosingDate", FieldType.DATE),
                  Map.entry("subscriptionActualClosingDate", FieldType.DATE),
                  Map.entry("guaranteeStatus", FieldType.TEXT),
                  Map.entry("redemptionType", FieldType.TEXT),
                  Map.entry("defaultedRedemption", FieldType.TEXT),
                  Map.entry("callOptionDates", FieldType.TEXT),
                  Map.entry("callOptionDeadline", FieldType.TEXT),
                  Map.entry("callOptionNotice", FieldType.TEXT),
                  Map.entry("callOptionPriceBasis", FieldType.TEXT),
                  Map.entry("putOptionDates", FieldType.TEXT),
                  Map.entry("putOptionDeadline", FieldType.TEXT),
                  Map.entry("putOptionNotice", FieldType.TEXT),
                  Map.entry("putOptionPriceBasis", FieldType.TEXT),
                  Map.entry("listingStatus", FieldType.TEXT),
                  Map.entry("couponBasis", FieldType.TEXT),
                  Map.entry("couponRateText", FieldType.TEXT),
                  Map.entry("couponResetText", FieldType.TEXT),
                  Map.entry("interestFrequencyText", FieldType.TEXT),
                  Map.entry("dayCountConvention", FieldType.TEXT),
                  Map.entry("stepUpAvailable", FieldType.TEXT),
                  Map.entry("stepDownAvailable", FieldType.TEXT),
                  Map.entry("redemptionPremium", FieldType.TEXT),
                  Map.entry("perpetualInNature", FieldType.TEXT),
                  Map.entry("instrumentDescription", FieldType.TEXT))),
          CASH_FLOWS,
          Target.collection(
              Map.of("sourceCategory", Set.of("SCHEDULE", "INTEREST")),
              Map.of(
                  "eventType", FieldType.TEXT,
                  "recordDate", FieldType.DATE,
                  "dueDate", FieldType.DATE,
                  "amountPayable", FieldType.DECIMAL,
                  "paymentDate", FieldType.DATE,
                  "newFaceValue", FieldType.DECIMAL)),
          LISTINGS,
          Target.collection(
              Map.of(), Map.of("exchangeName", FieldType.TEXT, "listingDate", FieldType.DATE)),
          RATINGS,
          Target.collection(
              Map.of("sourceCategory", Set.of("CURRENT", "EARLIER")),
              Map.of(
                  "ratingAgencyName", FieldType.TEXT,
                  "rating", FieldType.TEXT,
                  "outlook", FieldType.TEXT,
                  "ratingAction", FieldType.TEXT,
                  "ratingDate", FieldType.DATE,
                  "ratingChangeDate", FieldType.DATE,
                  "verificationDate", FieldType.DATE)),
          COLLATERAL_ASSETS,
          Target.collection(
              Map.of(),
              Map.of(
                  "assetType", FieldType.TEXT,
                  "collateralDescription", FieldType.TEXT,
                  "remarks", FieldType.TEXT)),
          GUARANTEES,
          Target.collection(
              Map.of(),
              Map.of(
                  "guaranteedBy", FieldType.TEXT,
                  "guaranteeNature", FieldType.TEXT,
                  "otherDetails", FieldType.TEXT,
                  "guaranteePercent", FieldType.DECIMAL)));

  private InternalModel() {}

  /** Returns the shape of the named table, or empty if no mapping may write to it. */
  public static Optional<Target> target(String qualifiedTable) {
    return Optional.ofNullable(TARGETS.get(qualifiedTable));
  }

  /**
   * What a mapping may put into one table.
   *
   * @param appendOnly whether the table holds collection entries rather than one record
   * @param fields the internal fields a canonical field may map to, each with the type it stores
   * @param constants the internal fields that must be given a constant, with their allowed values
   */
  public record Target(
      boolean appendOnly, Map<String, FieldType> fields, Map<String, Set<String>> constants) {

    private static Target record(Map<String, FieldType> fields) {
      return new Target(false, fields, Map.of());
    }

    private static Target collection(
        Map<String, Set<String>> constants, Map<String, FieldType> fields) {
      return new Target(true, fields, constants);
    }
  }
}
