package com.bondplatform.dataprocessing.screener.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.SortOrder;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Test cases U-SCR-37 and U-SCR-40, scope part (task D-4b1, decision 0024; LLD section 20.7,
 * "Token"): the industry group and the two chip groups enter the page-token scope only when set, so
 * a request without them keeps the scope it had before and an earlier token stays valid.
 */
class ScreenerListScopeTest {

  /** The canonical form of a request without any parameter, as released before decision 0024. */
  private static final String BEFORE_DECISION_0024 =
      "couponMax=1,2:16&couponMin=1,1:0&group=0&groupBy=0&hideDefaults=1,5:false&"
          + "includeMatured=1,5:false&interestFrequency=0&issuer=0&issuerType=0&"
          + "maturityMaxYears=1,2:10&maturityMinYears=1,1:0&order=1,3:asc&q=0&"
          + "ratingAgency=0&ratingGrade=0&security=0&seniority=0&sort=1,6:rating&"
          + "structure=0&volumePeriod=1,2:1M&";

  @Test
  void requestWithoutTheNewFiltersKeepsItsEarlierScope() {
    assertThat(canonical(ScreenerFilters.NONE)).isEqualTo(BEFORE_DECISION_0024);
    assertThat(scope(filters(Set.of(), false, Set.of(), Set.of())))
        .isEqualTo(scope(ScreenerFilters.NONE));
  }

  @Test
  void eachNewFilterChangesTheScope() {
    List<ScreenerFilters> variants =
        List.of(
            ScreenerFilters.NONE,
            filters(Set.of("Housing"), false, Set.of(), Set.of()),
            filters(Set.of("Banks"), false, Set.of(), Set.of()),
            filters(Set.of(), true, Set.of(), Set.of()),
            filters(Set.of("Housing"), true, Set.of(), Set.of()),
            filters(Set.of(), false, Set.of(TaxTreatment.TAX_FREE), Set.of()),
            filters(Set.of(), false, Set.of(TaxTreatment.NOT_KNOWN), Set.of()),
            filters(Set.of(), false, Set.of(), Set.of(SharesListed.LISTED)),
            filters(Set.of(), false, Set.of(), Set.of(SharesListed.NOT_KNOWN)));
    Set<String> scopes = new HashSet<>();
    variants.forEach(variant -> scopes.add(scope(variant)));

    assertThat(scopes).hasSameSizeAs(variants);
  }

  @Test
  void newFiltersAreWrittenInOneOrderWhateverTheRequestsOrder() {
    ScreenerFilters set =
        filters(
            Set.of("Housing", "Banks"),
            true,
            Set.of(TaxTreatment.NOT_KNOWN, TaxTreatment.TAX_FREE),
            Set.of(SharesListed.NOT_KNOWN, SharesListed.LISTED));

    assertThat(canonical(set))
        .contains(
            "industry=2,5:Banks,7:Housing&",
            "industryNotKnown=1,4:true&",
            "taxTreatment=2,8:TAX_FREE,9:NOT_KNOWN&",
            "sharesListed=2,6:LISTED,9:NOT_KNOWN&");
    assertThat(canonical(filters(Set.of("Housing"), false, Set.of(), Set.of())))
        .contains("industry=1,7:Housing&")
        .doesNotContain("industryNotKnown", "taxTreatment", "sharesListed");
  }

  private static String scope(ScreenerFilters filters) {
    return ScreenerListScope.of(
        filters, ScreenerSort.RATING, SortOrder.ASC, VolumePeriod.ONE_MONTH, false, null);
  }

  private static String canonical(ScreenerFilters filters) {
    return ScreenerListScope.canonicalText(
        filters, ScreenerSort.RATING, SortOrder.ASC, VolumePeriod.ONE_MONTH, false, null);
  }

  private static ScreenerFilters filters(
      Set<String> industries,
      boolean industryNotKnown,
      Set<TaxTreatment> taxTreatments,
      Set<SharesListed> sharesListed) {
    ScreenerFilters none = ScreenerFilters.NONE;
    return new ScreenerFilters(
        none.query(),
        none.issuers(),
        none.ratingGrades(),
        none.ratingAgencies(),
        none.couponRange(),
        none.maturityRange(),
        none.includeMatured(),
        none.issuerTypes(),
        none.backings(),
        none.repaymentPriorities(),
        none.interestFrequencies(),
        none.structures(),
        none.hideDefaults(),
        none.priceRange(),
        none.creditEnhancedOnly(),
        industries,
        industryNotKnown,
        taxTreatments,
        sharesListed);
  }
}
