package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

/** Test case U-SCR-01: the list options of LLD section 20.7 keep the parser's caps. */
class ScreenerListOptionsTest {

  @Test
  void defaultIsTheFirstPageByRatingBestFirstOverOneMonth() {
    assertThat(ScreenerListOptions.DEFAULT)
        .isEqualTo(
            new ScreenerListOptions(
                ScreenerSort.RATING, SortOrder.ASC, VolumePeriod.ONE_MONTH, false, null, null));
  }

  @Test
  void refusesGroupTogetherWithGroupBy() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new ScreenerListOptions(
                    ScreenerSort.RATING,
                    SortOrder.ASC,
                    VolumePeriod.ONE_MONTH,
                    true,
                    new IssuerGroupKey(null),
                    null));
  }

  @Test
  void acceptsTokenAtTheCapAndRefusesLongerOne() {
    String atCap = "t".repeat(ScreenerListOptions.MAX_PAGE_TOKEN_LENGTH);
    assertThat(options(atCap).pageToken()).isEqualTo(atCap);
    assertThatIllegalArgumentException().isThrownBy(() -> options(atCap + "t"));
  }

  @Test
  void acceptsGroupByAloneAndGroupAlone() {
    assertThat(
            new ScreenerListOptions(
                    ScreenerSort.ISSUER, SortOrder.DESC, VolumePeriod.ONE_DAY, true, null, null)
                .groupByIssuer())
        .isTrue();
    assertThat(
            new ScreenerListOptions(
                    ScreenerSort.ISSUER,
                    SortOrder.DESC,
                    VolumePeriod.ONE_DAY,
                    false,
                    new IssuerGroupKey("ACME"),
                    null)
                .group())
        .isEqualTo(new IssuerGroupKey("ACME"));
  }

  private static ScreenerListOptions options(String pageToken) {
    return new ScreenerListOptions(
        ScreenerSort.RATING, SortOrder.ASC, VolumePeriod.ONE_MONTH, false, null, pageToken);
  }
}
