package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.review.domain.PageToken;
import org.jspecify.annotations.Nullable;

/**
 * The validated list parameters of {@code GET /v1/screener/bonds} (LLD section 20.7), with the
 * defaults applied. Built by the query parser, which applies the same caps; the list use case reads
 * it with the request's {@link ScreenerFilters}.
 *
 * @param sort the {@code sort} parameter; {@link ScreenerSort#RATING} by default
 * @param order the {@code order} parameter; the sort's {@link ScreenerSort#defaultOrder()} by
 *     default
 * @param volumePeriod the {@code volumePeriod} parameter; {@link VolumePeriod#ONE_MONTH} by default
 * @param groupByIssuer whether {@code groupBy=issuer} was sent, so the list holds one row per
 *     issuer
 * @param group the decoded {@code group} key whose bonds the list is restricted to, or {@code
 *     null}; never set together with {@code groupByIssuer}
 * @param pageToken the {@code pageToken} as sent, at most 1,024 characters, not yet decoded; or
 *     {@code null} for the first page
 */
public record ScreenerListOptions(
    ScreenerSort sort,
    SortOrder order,
    VolumePeriod volumePeriod,
    boolean groupByIssuer,
    @Nullable IssuerGroupKey group,
    @Nullable String pageToken) {

  /**
   * The longest {@code pageToken} accepted, in characters ({@link String#length()}): the longest
   * token {@link PageToken} decodes, so no token the list issues is refused here.
   */
  public static final int MAX_PAGE_TOKEN_LENGTH = PageToken.MAX_LENGTH;

  /** No list parameter: the first page of bonds by rating, best first, over one month's volume. */
  public static final ScreenerListOptions DEFAULT =
      new ScreenerListOptions(
          ScreenerSort.RATING,
          ScreenerSort.RATING.defaultOrder(),
          VolumePeriod.ONE_MONTH,
          false,
          null,
          null);

  /**
   * Checks the combination and the token's length.
   *
   * @throws IllegalArgumentException if both {@code groupByIssuer} and {@code group} are set, or
   *     the page token is longer than {@link #MAX_PAGE_TOKEN_LENGTH}
   */
  public ScreenerListOptions {
    if (groupByIssuer && group != null) {
      throw new IllegalArgumentException("A group is expanded only without groupBy");
    }
    if (pageToken != null && pageToken.length() > MAX_PAGE_TOKEN_LENGTH) {
      throw new IllegalArgumentException("Page token must be within the cap");
    }
  }
}
