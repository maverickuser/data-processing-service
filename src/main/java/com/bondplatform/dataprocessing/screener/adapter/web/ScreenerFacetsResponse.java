package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.application.DatedScreenerFacets;
import com.bondplatform.dataprocessing.screener.domain.DataAge;
import com.bondplatform.dataprocessing.screener.domain.PriceHistogram;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.CouponHistogram;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.IndustryCount;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.IssuerCount;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.MaturityHistogram;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.ValueCount;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The body of {@code GET /v1/screener/facets} (LLD section 20.8): the counts with the serving
 * copy's dates. Each chip is its value's constant name with its count; the histograms and issuers
 * and, since decision 0024, the industries are written as the domain holds them. {@code
 * latestTradeAgeDays} and {@code stale} are the data age of {@code latestTradeDate} (decision
 * 0016), {@code null} with it.
 */
record ScreenerFacetsResponse(
    @Nullable LocalDate latestTradeDate,
    LocalDate asOfDate,
    @Nullable Long latestTradeAgeDays,
    @Nullable Boolean stale,
    Totals totals,
    Groups groups,
    List<IssuerCount> issuers,
    List<IndustryCount> industries,
    int industryNotKnownCount,
    CouponHistogram couponHistogram,
    MaturityHistogram maturityHistogram,
    PriceHistogram priceHistogram,
    int creditEnhancedCount) {

  /** Maps the counts of one copy. */
  static ScreenerFacetsResponse of(DatedScreenerFacets dated) {
    ScreenerFacets facets = dated.facets();
    ScreenerFacets.Totals totals = facets.totals();
    DataAge age = DataAge.of(dated.latestTradeDate(), dated.asOfDate());
    return new ScreenerFacetsResponse(
        dated.latestTradeDate(),
        dated.asOfDate(),
        age == null ? null : age.days(),
        age == null ? null : age.stale(),
        new Totals(totals.matching(), totals.ratedAtLeastA(), totals.issuers()),
        new Groups(
            chips(facets.ratingGrade()),
            chips(facets.ratingAgency()),
            chips(facets.issuerType()),
            chips(facets.security()),
            chips(facets.seniority()),
            chips(facets.interestFrequency()),
            chips(facets.structure()),
            chips(facets.taxTreatment()),
            chips(facets.sharesListed())),
        facets.issuers(),
        facets.industries(),
        facets.industryNotKnownCount(),
        facets.couponHistogram(),
        facets.maturityHistogram(),
        facets.priceHistogram(),
        facets.creditEnhancedCount());
  }

  private static List<Chip> chips(List<? extends ValueCount<?>> counts) {
    return counts.stream().map(count -> new Chip(count.value().name(), count.count())).toList();
  }

  /** The counts over the rows matching every filter, as the API names them. */
  record Totals(int matching, @JsonProperty("ratedAOrBetter") int ratedAtLeastA, int issuers) {}

  /** Every value of each chip group, in allow-list order, zeros included. */
  record Groups(
      List<Chip> ratingGrade,
      List<Chip> ratingAgency,
      List<Chip> issuerType,
      List<Chip> security,
      List<Chip> seniority,
      List<Chip> interestFrequency,
      List<Chip> structure,
      List<Chip> taxTreatment,
      List<Chip> sharesListed) {}

  /** One chip: a filter value and the rows the list would hold with it as its group's choice. */
  record Chip(String value, int count) {}
}
