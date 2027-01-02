package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.BondDetailQuery;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.BondListQuery;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.BondPositionQuery;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.FacetsQuery;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.VolumesQuery;
import com.bondplatform.dataprocessing.screener.application.GetScreenerBondDetail;
import com.bondplatform.dataprocessing.screener.application.GetScreenerBondPosition;
import com.bondplatform.dataprocessing.screener.application.GetScreenerFacets;
import com.bondplatform.dataprocessing.screener.application.GetScreenerVolumes;
import com.bondplatform.dataprocessing.screener.application.InvalidPageTokenException;
import com.bondplatform.dataprocessing.screener.application.IssuerNotOnRecordException;
import com.bondplatform.dataprocessing.screener.application.ListScreenerBonds;
import com.bondplatform.dataprocessing.screener.application.ScreenerBondList;
import com.bondplatform.dataprocessing.screener.domain.ScreenerListOptions;
import com.bondplatform.dataprocessing.shared.adapter.web.ApiProblemException;
import com.bondplatform.dataprocessing.shared.adapter.web.ProblemType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves the screener list and facets (LLD sections 20.7 and 20.8), one bond's details, volumes and
 * position (sections 20.12 to 20.14), only when the read routes are on. {@link
 * ScreenerOriginFilter} has already accepted the request and marked the response {@code
 * Cache-Control: no-store}, which every problem keeps; a {@code 200} replaces it with {@code
 * public, max-age=60} (LLD section 20.10). No CORS header is ever written.
 *
 * <p>Errors: the parser's {@code 400} problems; a page token not issued for the parameters is a
 * {@code 400} naming {@code pageToken} with a fixed detail; a copy that cannot be loaded is {@code
 * 503} with {@code Retry-After}; anything else is {@code 500}, all through the shared exception
 * handler.
 *
 * <p>For the request log, each answer stores its {@link ScreenerRequestDetails} in the request: the
 * mode, sort and active filter count once the query is parsed, and the page size once the use case
 * has answered.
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
  private final GetScreenerBondDetail getBondDetail;
  private final GetScreenerVolumes getVolumes;
  private final GetScreenerBondPosition getPosition;

  /** Creates the controller. */
  public ScreenerController(
      ScreenerQueryParser parser,
      ListScreenerBonds listBonds,
      GetScreenerFacets getFacets,
      GetScreenerBondDetail getBondDetail,
      GetScreenerVolumes getVolumes,
      GetScreenerBondPosition getPosition) {
    this.parser = parser;
    this.listBonds = listBonds;
    this.getFacets = getFacets;
    this.getBondDetail = getBondDetail;
    this.getVolumes = getVolumes;
    this.getPosition = getPosition;
  }

  /**
   * Returns one page of bonds, of issuer groups, or of one group's bonds.
   *
   * @param query every query parameter with its values in the order sent
   * @param request the request, which keeps the details the request log needs
   * @throws ApiProblemException {@code 400} for a refused parameter or page token
   */
  @GetMapping(path = "/v1/screener/bonds", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ScreenerBondPageResponse> bonds(
      @RequestParam MultiValueMap<String, String> query, HttpServletRequest request) {
    BondListQuery parsed = parser.parseBondList(query);
    ScreenerListOptions options = parsed.options();
    ScreenerRequestDetails details = ScreenerRequestDetails.ofBondList(parsed.filters(), options);
    details.storeIn(request);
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
    details.withPage(page).storeIn(request);
    return cacheable(ScreenerBondPageResponse.of(page));
  }

  /**
   * Returns the counts, histograms and totals for the filters.
   *
   * @param query every query parameter with its values in the order sent
   * @param request the request, which keeps the details the request log needs
   * @throws ApiProblemException {@code 400} for a refused parameter
   */
  @GetMapping(path = "/v1/screener/facets", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ScreenerFacetsResponse> facets(
      @RequestParam MultiValueMap<String, String> query, HttpServletRequest request) {
    FacetsQuery parsed = parser.parseFacets(query);
    ScreenerRequestDetails.ofFacets(parsed.filters()).storeIn(request);
    return cacheable(
        ScreenerFacetsResponse.of(getFacets.facets(parsed.filters(), parsed.issuerSearch())));
  }

  /**
   * Returns one bond's details, with its cash-flow table worked out for a number of bonds (LLD
   * section 20.12, decision 0014).
   *
   * @param isin the path segment
   * @param query the query: {@code quantity} only
   * @param request the request, which keeps the details the request log needs
   * @throws ApiProblemException {@code 400} for a refused ISIN or query, {@code 404} when the bond
   *     is not in the screener's universe
   */
  @GetMapping(path = "/v1/screener/bonds/{isin}", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ScreenerBondDetailResponse> bond(
      @PathVariable("isin") String isin,
      @RequestParam MultiValueMap<String, String> query,
      HttpServletRequest request) {
    BondDetailQuery parsed = parser.parseBondDetail(isin, query);
    ScreenerRequestDetails.ofBond().storeIn(request);
    return cacheable(
        ScreenerBondDetailResponse.of(
            getBondDetail
                .find(parsed.isin(), parsed.quantity())
                .orElseThrow(
                    () ->
                        new ApiProblemException(
                            ProblemType.NOT_FOUND, "No screener bond has this ISIN."))));
  }

  /**
   * Answers the traded volume of a bond or its issuer in day, week or month bars (LLD section
   * 20.13, decision 0015).
   */
  @GetMapping(
      path = "/v1/screener/bonds/{isin}/volumes",
      produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ScreenerVolumesResponse> volumes(
      @PathVariable("isin") String isin,
      @RequestParam MultiValueMap<String, String> query,
      HttpServletRequest request) {
    VolumesQuery parsed = parser.parseVolumes(isin, query);
    ScreenerRequestDetails.ofVolumes().storeIn(request);
    try {
      return cacheable(
          ScreenerVolumesResponse.of(
              getVolumes
                  .find(
                      parsed.isin(),
                      parsed.scope(),
                      parsed.window(),
                      parsed.bucket(),
                      parsed.range())
                  .orElseThrow(
                      () ->
                          new ApiProblemException(
                              ProblemType.NOT_FOUND, "No screener bond has this ISIN.")),
              parsed.range()));
    } catch (IssuerNotOnRecordException e) {
      throw new ApiProblemException(
          ProblemType.NOT_FOUND, "The bond has no issuer name on record.");
    }
  }

  /**
   * Answers where a bond stands in the flat list for the list's filters and sort, with its
   * neighbours (LLD section 20.14, decision 0025).
   *
   * @param isin the path segment
   * @param query the list's filters, {@code sort}, {@code order} and {@code volumePeriod}
   * @param request the request, which keeps the details the request log needs
   * @throws ApiProblemException {@code 400} for a refused ISIN or query, {@code 404} when the bond
   *     is not a row of the serving copy
   */
  @GetMapping(
      path = "/v1/screener/bonds/{isin}/position",
      produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ScreenerBondPositionResponse> position(
      @PathVariable("isin") String isin,
      @RequestParam MultiValueMap<String, String> query,
      HttpServletRequest request) {
    BondPositionQuery parsed = parser.parseBondPosition(isin, query);
    ScreenerRequestDetails.ofPosition(parsed.filters(), parsed.sort()).storeIn(request);
    return cacheable(
        ScreenerBondPositionResponse.of(
            parsed.isin(),
            getPosition
                .find(
                    parsed.isin(),
                    parsed.filters(),
                    parsed.sort(),
                    parsed.order(),
                    parsed.volumePeriod())
                .orElseThrow(
                    () ->
                        new ApiProblemException(
                            ProblemType.NOT_FOUND, "No screener bond has this ISIN."))));
  }

  private static <T> ResponseEntity<T> cacheable(T body) {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, CACHEABLE).body(body);
  }
}
