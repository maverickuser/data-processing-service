package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.BondListQuery;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.FacetsQuery;
import com.bondplatform.dataprocessing.screener.application.GetScreenerFacets;
import com.bondplatform.dataprocessing.screener.application.InvalidPageTokenException;
import com.bondplatform.dataprocessing.screener.application.ListScreenerBonds;
import com.bondplatform.dataprocessing.screener.application.ScreenerBondList;
import com.bondplatform.dataprocessing.screener.domain.ScreenerListOptions;
import com.bondplatform.dataprocessing.shared.adapter.web.ApiProblemException;
import com.bondplatform.dataprocessing.shared.adapter.web.ProblemType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves the screener list and facets (LLD sections 20.7 and 20.8), only when the read routes are
 * on. {@link ScreenerOriginFilter} has already accepted the request and marked the response {@code
 * Cache-Control: no-store}, which every problem keeps; a {@code 200} replaces it with {@code
 * public, max-age=60} (LLD section 20.10). No CORS header is ever written.
 *
 * <p>Errors: the parser's {@code 400} problems; a page token not issued for the parameters is a
 * {@code 400} naming {@code pageToken} with a fixed detail; a copy that cannot be loaded is {@code
 * 503} with {@code Retry-After}; anything else is {@code 500}, all through the shared exception
 * handler.
 */
@RestController
@ConditionalOnBooleanProperty("data-processing.api.read-routes")
public class ScreenerController {

  /**
   * A {@code 200} may be reused by CloudFront and browsers for 60 seconds, written as documented.
   */
  static final String CACHEABLE = "public, max-age=60";

  private final ScreenerQueryParser parser;
  private final ListScreenerBonds listBonds;
  private final GetScreenerFacets getFacets;

  /** Creates the controller. */
  public ScreenerController(
      ScreenerQueryParser parser, ListScreenerBonds listBonds, GetScreenerFacets getFacets) {
    this.parser = parser;
    this.listBonds = listBonds;
    this.getFacets = getFacets;
  }

  /**
   * Returns one page of bonds, of issuer groups, or of one group's bonds.
   *
   * @param query every query parameter with its values in the order sent
   * @throws ApiProblemException {@code 400} for a refused parameter or page token
   */
  @GetMapping(path = "/v1/screener/bonds", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ScreenerBondPageResponse> bonds(
      @RequestParam MultiValueMap<String, String> query) {
    BondListQuery parsed = parser.parseBondList(query);
    ScreenerListOptions options = parsed.options();
    ScreenerBondList page;
    try {
      page =
          listBonds.list(
              parsed.filters(),
              options.sort(),
              options.order(),
              options.volumePeriod(),
              options.groupByIssuer(),
              options.group(),
              options.pageToken());
    } catch (InvalidPageTokenException e) {
      // The detail is fixed: it names the parameter and never echoes the token
      throw new ApiProblemException(ProblemType.INVALID_REQUEST, InvalidPageTokenException.DETAIL);
    }
    return cacheable(ScreenerBondPageResponse.of(page));
  }

  /**
   * Returns the counts, histograms and totals for the filters.
   *
   * @param query every query parameter with its values in the order sent
   * @throws ApiProblemException {@code 400} for a refused parameter
   */
  @GetMapping(path = "/v1/screener/facets", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ScreenerFacetsResponse> facets(
      @RequestParam MultiValueMap<String, String> query) {
    FacetsQuery parsed = parser.parseFacets(query);
    return cacheable(
        ScreenerFacetsResponse.of(getFacets.facets(parsed.filters(), parsed.issuerSearch())));
  }

  private static <T> ResponseEntity<T> cacheable(T body) {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, CACHEABLE).body(body);
  }
}
