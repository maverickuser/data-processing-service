package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.application.ScreenerBondList;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerListOptions;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What the controller learned about a screener request, for the request log of {@link
 * ScreenerRequestObserver} (LLD section 20.10). Only fixed wire names and counts: never a parameter
 * value.
 *
 * @param mode {@code list}, {@code groups}, {@code group}, {@code facets}, {@code bond}, {@code
 *     volumes} or {@code position}
 * @param sort the sort's wire name, or {@code null} for the facets, a bond and a volume series
 * @param activeFilterGroups how many filter rows are set to other than their default, 0 to 18
 * @param pageSize the rows or groups returned; 0 until the use case has answered
 */
record ScreenerRequestDetails(
    String mode, @Nullable String sort, int activeFilterGroups, int pageSize) {

  /** The request attribute the controller stores the details in. */
  static final String ATTRIBUTE = ScreenerRequestDetails.class.getName();

  /** Returns the details of a parsed bond list request, before its page is read. */
  static ScreenerRequestDetails ofBondList(ScreenerFilters filters, ScreenerListOptions options) {
    String mode = options.groupByIssuer() ? "groups" : options.group() != null ? "group" : "list";
    return new ScreenerRequestDetails(
        mode, options.sort().wireName(), filters.activeGroupCount(), 0);
  }

  /** Returns the details of a parsed facets request. */
  static ScreenerRequestDetails ofFacets(ScreenerFilters filters) {
    return new ScreenerRequestDetails("facets", null, filters.activeGroupCount(), 0);
  }

  /**
   * Returns the details of a parsed position request (decision 0025): its sort and filter count,
   * and no page.
   */
  static ScreenerRequestDetails ofPosition(ScreenerFilters filters, ScreenerSort sort) {
    return new ScreenerRequestDetails("position", sort.wireName(), filters.activeGroupCount(), 0);
  }

  /** Returns the details of a parsed volume series request (decision 0015): no filter, no page. */
  static ScreenerRequestDetails ofVolumes() {
    return new ScreenerRequestDetails("volumes", null, 0, 0);
  }

  /** Returns the details of a parsed bond details request (decision 0014): no filter, no page. */
  static ScreenerRequestDetails ofBond() {
    return new ScreenerRequestDetails("bond", null, 0, 0);
  }

  /** Returns these details with the size of the page served. */
  ScreenerRequestDetails withPage(ScreenerBondList page) {
    List<?> served = page.groups() == null ? page.items() : page.groups();
    return new ScreenerRequestDetails(mode, sort, activeFilterGroups, served.size());
  }

  /** Stores the details in the request for the observer, replacing any stored before. */
  void storeIn(HttpServletRequest request) {
    request.setAttribute(ATTRIBUTE, this);
  }

  /**
   * Returns the details the controller stored in the request, or {@code null} when it stored none.
   */
  static @Nullable ScreenerRequestDetails of(HttpServletRequest request) {
    return request.getAttribute(ATTRIBUTE) instanceof ScreenerRequestDetails details
        ? details
        : null;
  }
}
