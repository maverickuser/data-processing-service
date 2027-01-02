package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerRequestObserver.Outcome;
import com.bondplatform.dataprocessing.screener.application.DatedBondPosition;
import com.bondplatform.dataprocessing.screener.application.DatedScreenerFacets;
import com.bondplatform.dataprocessing.screener.application.GetScreenerBondDetail;
import com.bondplatform.dataprocessing.screener.application.GetScreenerBondPosition;
import com.bondplatform.dataprocessing.screener.application.GetScreenerFacets;
import com.bondplatform.dataprocessing.screener.application.GetScreenerVolumes;
import com.bondplatform.dataprocessing.screener.application.ListScreenerBonds;
import com.bondplatform.dataprocessing.screener.application.ScreenerBondList;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyHolder;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyLoader;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyUnavailableException;
import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.BondPosition;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroup;
import com.bondplatform.dataprocessing.screener.domain.IssuerType;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.OriginSecrets;
import com.bondplatform.dataprocessing.screener.domain.RatingAgencyGroup;
import com.bondplatform.dataprocessing.screener.domain.RepaymentPriority;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.CouponHistogram;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRating;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilder;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.Structure;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.adapter.web.GlobalExceptionHandler;
import com.bondplatform.dataprocessing.shared.adapter.web.ProblemDetailFactory;
import com.bondplatform.dataprocessing.shared.adapter.web.SecurityHeadersFilter;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics.Recorded;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import jakarta.servlet.Filter;
import jakarta.servlet.ServletException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.KeyValuePair;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.ModelAndView;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test cases U-SCR-08 and U-SCR-09, request part (LLD sections 20.10 and 23.8): through the
 * security headers, the observer, the origin filter, the controller and the shared exception
 * handler, each screener request writes one {@code Screener request served} line with exactly its
 * fields and the request's {@code correlationId}, and records {@code ScreenerRequest} and {@code
 * ScreenerLatency} once; no line holds a parameter value, an issuer name, an ISIN, a token, the
 * origin header or an unknown parameter name; and nothing the observer does changes a response.
 */
class ScreenerRequestObserverTest {

  private static final String SECRET = "observer-test-origin-value-0123456789";
  private static final UUID CORRELATION_ID =
      UUID.fromString("3df630b2-95d3-4f8f-8288-f7b0a1081b61");
  private static final Instant START = Instant.parse("2026-11-30T03:00:00Z");
  private static final LocalDate AS_OF = LocalDate.parse("2026-11-30");
  private static final Duration WORK = Duration.ofMillis(120);
  private static final String MARKER = "zqxmarker";
  private static final String ISSUER = "ZQXISSUER LIMITED";
  private static final String ISIN = "INE831R08076";
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Set<String> REQUEST_FIELDS =
      Set.of(
          "route",
          "status",
          "outcome",
          "refreshed",
          "durationMs",
          "pageSize",
          "activeFilterGroups",
          "mode",
          "sort");

  private final MovableClock clock = new MovableClock();
  private final RecordedMetrics metrics = new RecordedMetrics();
  private @Nullable RuntimeException loadFailure;
  private final ScreenerCopyHolder holder =
      new ScreenerCopyHolder(
          new ScreenerCopyLoader(
              this::load, new ScreenerRowBuilder(NoYieldFallbacks::explain), clock),
          () -> 0L,
          clock,
          metrics);
  private final ListScreenerBonds listBonds = mock(ListScreenerBonds.class);
  private final GetScreenerFacets getFacets = mock(GetScreenerFacets.class);
  private final GetScreenerBondDetail getBondDetail = mock(GetScreenerBondDetail.class);
  private final GetScreenerVolumes getVolumes = mock(GetScreenerVolumes.class);
  private final GetScreenerBondPosition getPosition = mock(GetScreenerBondPosition.class);
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final List<Logger> loggers =
      List.of(
          (Logger) LoggerFactory.getLogger(ScreenerRequestObserver.class),
          (Logger) LoggerFactory.getLogger(ScreenerCopyHolder.class),
          (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class));

  @BeforeEach
  void captureLog() {
    log.start();
    loggers.forEach(logger -> logger.addAppender(log));
  }

  @AfterEach
  void releaseLog() {
    loggers.forEach(logger -> logger.detachAppender(log));
  }

  @Test
  void listPageLogsItsFieldsWithTheCorrelationIdAndNoParameterValue() throws Exception {
    servesBonds(page(List.of(bond(ISIN), bond("INE000000Z01")), null, MARKER + "token"), true);

    MockHttpServletResponse response =
        send(
            get("/v1/screener/bonds")
                .queryParam("q", MARKER)
                .queryParam("issuer", ISSUER)
                .queryParam("sort", "coupon")
                .queryParam("pageToken", MARKER + "token"));

    assertThat(response.getStatus()).isEqualTo(200);
    ILoggingEvent line = requestLine();
    assertThat(line.getLevel()).isEqualTo(Level.INFO);
    assertThat(fields(line))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "route", "bonds",
                "status", "200",
                "outcome", "SUCCESS",
                "refreshed", "true",
                "durationMs", "120",
                "pageSize", "2",
                "activeFilterGroups", "2",
                "mode", "list",
                "sort", "coupon"));
    assertThat(line.getMDCPropertyMap()).containsEntry("correlationId", CORRELATION_ID.toString());
    ILoggingEvent loaded = line("Screener copy loaded");
    assertThat(loaded.getMDCPropertyMap())
        .containsEntry("correlationId", CORRELATION_ID.toString());
    assertNothingQuoted();
    assertThat(MDC.get("correlationId")).isNull();
  }

  @Test
  void groupPageAndExpansionLogTheirModeAndSize() throws Exception {
    List<ScreenerBond> rows = List.of(bond(ISIN), bond("INE000000Z01"));
    servesBonds(
        page(List.of(), IssuerGroup.groupByIssuer(rows, VolumePeriod.ONE_MONTH), null), false);

    send(get("/v1/screener/bonds").queryParam("groupBy", "issuer"));

    assertThat(fields(requestLine()))
        .containsEntry("mode", "groups")
        .containsEntry("sort", "rating")
        .containsEntry("pageSize", "1")
        .containsEntry("refreshed", "false")
        .containsEntry("activeFilterGroups", "0");

    log.list.clear();
    servesBonds(page(rows, null, null), false);

    send(get("/v1/screener/bonds").queryParam("group", "n").queryParam("sort", "issuer"));

    assertThat(fields(requestLine()))
        .containsEntry("mode", "group")
        .containsEntry("sort", "issuer")
        .containsEntry("pageSize", "2");
  }

  @Test
  void facetsLogNoSortAndNoPageSize() throws Exception {
    when(getFacets.facets(any(), any()))
        .thenReturn(
            facets(
                ScreenerFacets.of(List.of(), ScreenerFilters.NONE, AS_OF, null).couponHistogram()));

    MockHttpServletResponse response =
        send(get("/v1/screener/facets").queryParam("issuerSearch", MARKER));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(fields(requestLine()))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "route", "facets",
                "status", "200",
                "outcome", "SUCCESS",
                "refreshed", "false",
                "durationMs", "0",
                "pageSize", "0",
                "activeFilterGroups", "0",
                "mode", "facets",
                "sort", "null"));
    assertNothingQuoted();
  }

  @Test
  void refusedOriginIsForbiddenWithNoFilterCountAndNoHeaderValue() throws Exception {
    MockHttpServletResponse response =
        send(
            get("/v1/screener/bonds")
                .queryParam("q", MARKER)
                .header(ScreenerOriginFilter.HEADER, MARKER + "-wrong-origin-value"));

    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(fields(requestLine()))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "route", "bonds",
                "status", "403",
                "outcome", "FORBIDDEN",
                "refreshed", "false",
                "durationMs", "0",
                "pageSize", "0",
                "activeFilterGroups", "0",
                "mode", "null",
                "sort", "null"));
    assertThat(metrics.of(Metric.SCREENER_REQUEST))
        .containsExactly(
            new Recorded(
                Metric.SCREENER_REQUEST, 1, Map.of("Route", "bonds", "Outcome", "FORBIDDEN")));
    assertNothingQuoted();
  }

  @Test
  void refusedParameterIsClientErrorWithoutItsName() throws Exception {
    MockHttpServletResponse response =
        send(get("/v1/screener/facets").queryParam(MARKER + "Name", MARKER));

    JsonNode problem = JSON.readTree(response.getContentAsString());
    assertThat(response.getStatus()).isEqualTo(400);
    assertThat(fields(requestLine()))
        .containsEntry("outcome", "CLIENT_ERROR")
        .containsEntry("status", "400")
        .containsEntry("pageSize", "0")
        .containsEntry("mode", "null")
        .doesNotContainKey("exceptionClass");
    assertThat(problem.get("correlationId").asString()).isEqualTo(CORRELATION_ID.toString());
    assertNothingQuoted();
  }

  @Test
  void unavailableCopyIsServerErrorWithItsExceptionClassAndTheProblemsCorrelationId()
      throws Exception {
    loadFailure = new org.springframework.dao.QueryTimeoutException(MARKER);
    when(listBonds.list(any(), any(), any(), any(), anyBoolean(), any(), any()))
        .thenAnswer(invocation -> holder.current());

    MockHttpServletResponse response = send(get("/v1/screener/bonds").queryParam("q", MARKER));

    assertThat(response.getStatus()).isEqualTo(503);
    Map<String, String> fields = fields(requestLine());
    assertThat(fields.keySet()).containsAll(REQUEST_FIELDS).hasSize(REQUEST_FIELDS.size() + 1);
    assertThat(fields)
        .containsEntry("outcome", "SERVER_ERROR")
        .containsEntry("status", "503")
        .containsEntry("pageSize", "0")
        .containsEntry("refreshed", "true")
        .containsEntry("activeFilterGroups", "1")
        .containsEntry("mode", "list")
        .containsEntry("exceptionClass", ScreenerCopyUnavailableException.class.getName());
    assertThat(JSON.readTree(response.getContentAsString()).get("correlationId").asString())
        .isEqualTo(CORRELATION_ID.toString());
    assertThat(line("Storage unavailable").getMDCPropertyMap())
        .containsEntry("correlationId", CORRELATION_ID.toString());
    assertThat(metrics.of(Metric.SCREENER_REQUEST))
        .containsExactly(
            new Recorded(
                Metric.SCREENER_REQUEST, 1, Map.of("Route", "bonds", "Outcome", "SERVER_ERROR")));
    // A request that attempted a load is not served from the copy, whether or not the load worked
    assertThat(metrics.of(Metric.SCREENER_LATENCY))
        .extracting(recorded -> recorded.dimensions().get("Refreshed"))
        .containsExactly("true");
    assertThat(metrics.of(Metric.SCREENER_COPY_LOAD)).isEmpty();
  }

  /**
   * A bonds page the controller answered with a {@code 200} of one row, whose body then fails while
   * it is written, is logged as a {@code 500} with no rows served.
   */
  @Test
  void bondPageThatFailsWhileWrittenLogsNoRows() throws Exception {
    servesBonds(page(List.of(bond(ISIN, new UnwritableDecimal())), null, null), false);

    MockHttpServletResponse response = send(get("/v1/screener/bonds"));

    assertThat(response.getStatus()).isEqualTo(500);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
    assertThat(fields(requestLine()))
        .containsEntry("status", "500")
        .containsEntry("outcome", "SERVER_ERROR")
        .containsEntry("pageSize", "0")
        .containsEntry("mode", "list");
    assertNothingQuoted();
  }

  /** D12b review R6: a page whose tokens cannot fit is told apart by its exception class. */
  @Test
  void pageWhoseTokenCannotFitLogsItsExceptionClass() throws Exception {
    when(listBonds.list(any(), any(), any(), any(), anyBoolean(), any(), any()))
        .thenThrow(new IllegalStateException(MARKER + " no item fits a page token"));

    MockHttpServletResponse response = send(get("/v1/screener/bonds").queryParam("sort", "issuer"));

    assertThat(response.getStatus()).isEqualTo(500);
    assertThat(fields(requestLine()))
        .containsEntry("outcome", "SERVER_ERROR")
        .containsEntry("status", "500")
        .containsEntry("exceptionClass", IllegalStateException.class.getName());
    assertNothingQuoted();
  }

  /** A 500 written after the controller asked for a 200 is logged and counted as a server error. */
  @Test
  void bodyThatFailsWhileWrittenIsLoggedAsTheFinalServerError() throws Exception {
    CouponHistogram failing = mock(CouponHistogram.class);
    when(failing.bins()).thenThrow(new IllegalStateException(MARKER + " while writing"));
    when(getFacets.facets(any(), any())).thenReturn(facets(failing));

    MockHttpServletResponse response = send(get("/v1/screener/facets"));

    assertThat(response.getStatus()).isEqualTo(500);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
    Map<String, String> fields = fields(requestLine());
    assertThat(fields)
        .containsEntry("status", "500")
        .containsEntry("outcome", "SERVER_ERROR")
        .containsEntry("pageSize", "0")
        .containsKey("exceptionClass");
    assertThat(metrics.of(Metric.SCREENER_REQUEST))
        .extracting(recorded -> recorded.dimensions().get("Outcome"))
        .containsExactly("SERVER_ERROR");
  }

  @ParameterizedTest(name = "{0} gives {1}")
  @CsvSource({
    "200, SUCCESS",
    "204, SUCCESS",
    "400, CLIENT_ERROR",
    "403, FORBIDDEN",
    "404, CLIENT_ERROR",
    "429, CLIENT_ERROR",
    "500, SERVER_ERROR",
    "503, SERVER_ERROR"
  })
  void outcomeFollowsTheFinalStatus(int status, Outcome outcome) {
    assertThat(Outcome.of(status)).isEqualTo(outcome);
  }

  @Test
  void eachRequestRecordsOneCountAndOneLatencyWithTheirDimensions() throws Exception {
    servesBonds(page(List.of(bond(ISIN)), null, null), true);

    send(get("/v1/screener/bonds"));

    assertThat(metrics.all())
        .containsExactly(
            new Recorded(Metric.SCREENER_COPY_LOAD, 0, Map.of("Trigger", "request")),
            new Recorded(
                Metric.SCREENER_REQUEST, 1, Map.of("Route", "bonds", "Outcome", "SUCCESS")),
            new Recorded(
                Metric.SCREENER_LATENCY, 120, Map.of("Route", "bonds", "Refreshed", "true")));
    assertThat(Metric.SCREENER_REQUEST.dimensionSets())
        .containsExactly(List.of("Route", "Outcome"), List.of("Route"));
    assertThat(Metric.SCREENER_REQUEST.unit()).isEqualTo("Count");
    assertThat(Metric.SCREENER_LATENCY.dimensionSets())
        .containsExactly(List.of("Route", "Refreshed"));
    assertThat(Metric.SCREENER_LATENCY.unit()).isEqualTo("Milliseconds");
    assertThat(Metric.SCREENER_COPY_LOAD.dimensionSets()).containsExactly(List.of("Trigger"));
    assertThat(Metric.SCREENER_COPY_LOAD.unit()).isEqualTo("Milliseconds");
  }

  @Test
  void failingMetricWritesAreLoggedAndTheResponseIsUnchanged() throws Exception {
    servesBonds(page(List.of(bond(ISIN)), null, null), false);
    final String expected = send(get("/v1/screener/bonds")).getContentAsString();
    log.list.clear();
    metrics.failEveryWrite();

    MockHttpServletResponse response = send(get("/v1/screener/bonds"));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getContentAsString()).isEqualTo(expected);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("public, max-age=60");
    assertThat(requestLine()).isNotNull();
    List<ILoggingEvent> warnings =
        log.list.stream()
            .filter(event -> event.getFormattedMessage().equals("Metric not recorded"))
            .toList();
    assertThat(warnings)
        .extracting(event -> fields(event).get("metric"))
        .containsExactly("ScreenerRequest", "ScreenerLatency");
    assertThat(warnings).allSatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
  }

  @Test
  void observerThatFailsAfterTheResponseLeavesItUnchanged() throws Exception {
    servesBonds(page(List.of(bond(ISIN)), null, null), false);
    clock.failAfter(1);

    MockHttpServletResponse response = send(get("/v1/screener/bonds"));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("public, max-age=60");
    assertThat(JSON.readTree(response.getContentAsString()).get("items")).hasSize(1);
    ILoggingEvent warning = line("Screener request not observed");
    assertThat(warning.getLevel()).isEqualTo(Level.WARN);
    assertThat(fields(warning))
        .containsExactly(Map.entry("exceptionClass", IllegalStateException.class.getName()));
    assertThat(log.list)
        .noneMatch(event -> event.getFormattedMessage().startsWith("Screener request served"));
  }

  @Test
  void observerThatCannotStartStillServesTheRequest() throws Exception {
    servesBonds(page(List.of(bond(ISIN)), null, null), false);
    clock.failAfter(0);

    MockHttpServletResponse response = send(get("/v1/screener/bonds"));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(line("Screener request not observed").getLevel()).isEqualTo(Level.WARN);
    assertThat(metrics.all()).isEmpty();
  }

  static Stream<Throwable> escaping() {
    return Stream.of(new IllegalStateException(MARKER), new StackOverflowError(MARKER));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("escaping")
  void exceptionThatEscapesTheChainIsLoggedAsServerErrorAndRethrown(Throwable escaping)
      throws Exception {
    Filter failing =
        (request, response, chain) -> {
          if (escaping instanceof Error error) {
            throw error;
          }
          throw (RuntimeException) escaping;
        };
    MockMvc http =
        MockMvcBuilders.standaloneSetup(
                new ScreenerController(
                    new ScreenerQueryParser(),
                    listBonds,
                    getFacets,
                    getBondDetail,
                    getVolumes,
                    getPosition))
            .addFilters(observer(), failing)
            .build();

    assertThatThrownBy(() -> http.perform(get("/v1/screener/facets")))
        .isInstanceOfAny(escaping.getClass(), ServletException.class);

    assertThat(fields(requestLine()))
        .containsEntry("status", "500")
        .containsEntry("outcome", "SERVER_ERROR")
        .containsEntry("exceptionClass", escaping.getClass().getName());
    assertThat(MDC.get("correlationId")).isNull();
  }

  /**
   * U-SCR-08, decision 0014: a bond outside the universe logs its route and mode, never the ISIN.
   */
  @Test
  void bondOutsideTheUniverseLogsRouteBondAndModeBond() throws Exception {
    when(getBondDetail.find(any(), anyInt())).thenReturn(Optional.empty());

    MockHttpServletResponse response = send(get("/v1/screener/bonds/" + ISIN));

    assertThat(response.getStatus()).isEqualTo(404);
    assertThat(fields(requestLine()))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "route", "bond",
                "status", "404",
                "outcome", "CLIENT_ERROR",
                "refreshed", "false",
                "durationMs", "0",
                "pageSize", "0",
                "activeFilterGroups", "0",
                "mode", "bond",
                "sort", "null"));
    assertThat(metrics.of(Metric.SCREENER_REQUEST))
        .contains(
            new Recorded(
                Metric.SCREENER_REQUEST, 1, Map.of("Route", "bond", "Outcome", "CLIENT_ERROR")));
    assertNothingQuoted();
  }

  /** U-SCR-08, decision 0014: a refused quantity, or an encoded slash in the ISIN, has no mode. */
  @Test
  void refusedBondRequestsLogRouteBondWithoutMode() throws Exception {
    for (String path :
        List.of(
            "/v1/screener/bonds/" + ISIN + "?quantity=0", "/v1/screener/bonds/AB%2FCDEFGHIJK")) {
      log.list.clear();

      MockHttpServletResponse response = send(get(java.net.URI.create(path)));

      assertThat(response.getStatus()).as(path).isEqualTo(400);
      assertThat(fields(requestLine()))
          .as(path)
          .containsEntry("route", "bond")
          .containsEntry("outcome", "CLIENT_ERROR")
          .containsEntry("mode", "null");
    }
    verifyNoInteractions(getBondDetail);
  }

  /** U-SCR-08, decision 0015: a volume series is logged as route and mode volumes. */
  @Test
  void bondOutsideTheUniverseLogsRouteVolumesAndModeVolumes() throws Exception {
    when(getVolumes.find(any(), any(), any(), any(), any())).thenReturn(Optional.empty());

    MockHttpServletResponse response =
        send(get("/v1/screener/bonds/" + ISIN + "/volumes?scope=ISSUER"));

    assertThat(response.getStatus()).isEqualTo(404);
    assertThat(fields(requestLine()))
        .containsEntry("route", "volumes")
        .containsEntry("status", "404")
        .containsEntry("mode", "volumes");
    assertThat(metrics.of(Metric.SCREENER_REQUEST))
        .contains(
            new Recorded(
                Metric.SCREENER_REQUEST, 1, Map.of("Route", "volumes", "Outcome", "CLIENT_ERROR")));
    assertNothingQuoted();
  }

  /**
   * U-SCR-08 and I-OPS-05 (decision 0025): a position is logged as route and mode position with its
   * sort and filter count and page size 0, and recorded with {@code Route=position}; the line holds
   * neither the ISIN nor a neighbour's.
   */
  @Test
  void positionLogsRoutePositionWithSortAndFilterCountButNoIsin() throws Exception {
    String neighbour = "INE020B08BU9";
    when(getPosition.find(any(), any(), any(), any(), any()))
        .thenReturn(
            Optional.of(
                new DatedBondPosition(
                    null,
                    LocalDate.parse("2026-11-28"),
                    new BondPosition(1, 2, null, bond(neighbour)))));

    MockHttpServletResponse response =
        send(
            get(
                "/v1/screener/bonds/"
                    + ISIN
                    + "/position?sort=volume&industry="
                    + MARKER
                    + "&taxTreatment=TAX_FREE"));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(fields(requestLine()))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "route", "position",
                "status", "200",
                "outcome", "SUCCESS",
                "refreshed", "false",
                "durationMs", "0",
                "pageSize", "0",
                "activeFilterGroups", "2",
                "mode", "position",
                "sort", "volume"));
    assertThat(metrics.of(Metric.SCREENER_REQUEST))
        .containsExactly(
            new Recorded(
                Metric.SCREENER_REQUEST, 1, Map.of("Route", "position", "Outcome", "SUCCESS")));
    assertThat(metrics.of(Metric.SCREENER_LATENCY))
        .containsExactly(
            new Recorded(
                Metric.SCREENER_LATENCY, 0, Map.of("Route", "position", "Refreshed", "false")));
    assertNothingQuoted();
    assertThat(log.list).noneMatch(event -> fields(event).toString().contains(neighbour));
  }

  /** U-SCR-08 (decision 0025): a refused position query has the route and no mode. */
  @Test
  void refusedPositionLogsRoutePositionWithoutMode() throws Exception {
    MockHttpServletResponse response =
        send(get("/v1/screener/bonds/" + ISIN + "/position?groupBy=issuer"));

    assertThat(response.getStatus()).isEqualTo(400);
    assertThat(fields(requestLine()))
        .containsEntry("route", "position")
        .containsEntry("outcome", "CLIENT_ERROR")
        .containsEntry("mode", "null")
        .containsEntry("activeFilterGroups", "0");
    verifyNoInteractions(getPosition);
  }

  @Test
  void onlyTheTwoScreenerRoutesAreObserved() throws Exception {
    send(get("/v1/screener/other"));
    send(get("/v1/securities"));

    assertThat(log.list)
        .noneMatch(event -> event.getFormattedMessage().equals("Screener request served"))
        .noneMatch(event -> event.getFormattedMessage().equals("Screener request not observed"));
    assertThat(metrics.all()).isEmpty();
  }

  @Test
  void routeIsFoundInAnySpellingTheOriginCheckMatches() {
    assertThat(routeOf("/v1/screener//bonds")).isEqualTo("bonds");
    assertThat(routeOf("/v1/Screener/FACETS;x=1")).isEqualTo("facets");
    assertThat(routeOf("/v1/screener/%62onds")).isEqualTo("bonds");
    assertThat(routeOf("/v1/screener")).isNull();
    // Decision 0014: one bond's details are the route "bond"; a deeper path is no route
    assertThat(routeOf("/v1/screener/bonds/x")).isEqualTo("bond");
    assertThat(routeOf("/v1/screener/bonds/INE831R08076")).isEqualTo("bond");
    assertThat(routeOf("/v1/screener//Bonds//INE831R08076;x=1")).isEqualTo("bond");
    assertThat(routeOf("/v1/screener/bonds/")).isNull();
    assertThat(routeOf("/v1/screener/bonds/x/y")).isNull();
    // Decision 0015: a bond's volume series is the route "volumes"
    assertThat(routeOf("/v1/screener/bonds/INE831R08076/volumes")).isEqualTo("volumes");
    assertThat(routeOf("/v1/screener//bonds/INE831R08076;x=1/Volumes")).isEqualTo("volumes");
    assertThat(routeOf("/v1/screener/bonds/AB%2FCDEFGHIJK/volumes")).isEqualTo("volumes");
    assertThat(routeOf("/v1/screener/bonds/volumes")).isEqualTo("bond");
    assertThat(routeOf("/v1/screener/bonds//volumes")).isEqualTo("bond");
    assertThat(routeOf("/v1/screener/bonds/x/volumes/")).isNull();
    assertThat(routeOf("/v1/screener/bonds/x/other")).isNull();
    assertThat(routeOf("/v1/screener/bonds/x/y/volumes")).isNull();
    // Decision 0025: a bond's position is the route "position"
    assertThat(routeOf("/v1/screener/bonds/INE831R08076/position")).isEqualTo("position");
    assertThat(routeOf("/v1/screener//bonds/INE831R08076;x=1/Position")).isEqualTo("position");
    assertThat(routeOf("/v1/screener/bonds/AB%2FCDEFGHIJK/position")).isEqualTo("position");
    assertThat(routeOf("/v1/screener/bonds/position")).isEqualTo("bond");
    assertThat(routeOf("/v1/screener/bonds/x/position/")).isNull();
    assertThat(routeOf("/v1/screener/bonds/x/y/position")).isNull();
    assertThat(routeOf("/v1/screener/bonds/x/positions")).isNull();
  }

  private static @Nullable String routeOf(String path) {
    var request = new org.springframework.mock.web.MockHttpServletRequest("GET", path);
    return ScreenerRequestObserver.routeOf(request);
  }

  /** The use case answers with the page, loading the copy first when {@code loads}. */
  private void servesBonds(ScreenerBondList page, boolean loads) {
    when(listBonds.list(any(), any(), any(), any(), anyBoolean(), any(), any()))
        .thenAnswer(
            invocation -> {
              if (loads) {
                holder.current();
              }
              clock.advance(WORK);
              return page;
            });
  }

  private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
    MockMvc http =
        MockMvcBuilders.standaloneSetup(
                new ScreenerController(
                    new ScreenerQueryParser(),
                    listBonds,
                    getFacets,
                    getBondDetail,
                    getVolumes,
                    getPosition))
            .setControllerAdvice(
                new GlobalExceptionHandler(new ProblemDetailFactory(UUID::randomUUID)))
            .addFilters(new SecurityHeadersFilter(), observer(), originFilter())
            .build();
    boolean named =
        request
                .buildRequest(new org.springframework.mock.web.MockServletContext())
                .getHeader(ScreenerOriginFilter.HEADER)
            != null;
    return http.perform(named ? request : request.header(ScreenerOriginFilter.HEADER, SECRET))
        .andReturn()
        .getResponse();
  }

  private ScreenerRequestObserver observer() {
    return new ScreenerRequestObserver(holder, metrics, clock, () -> CORRELATION_ID);
  }

  private static ScreenerOriginFilter originFilter() {
    return new ScreenerOriginFilter(
        OriginSecrets.parse(SECRET),
        (request, response, handler, exception) -> {
          response.setStatus(403);
          return new ModelAndView();
        });
  }

  private ILoggingEvent requestLine() {
    List<ILoggingEvent> lines =
        log.list.stream()
            .filter(event -> event.getFormattedMessage().equals("Screener request served"))
            .toList();
    assertThat(lines).as("one request line").hasSize(1);
    return lines.get(0);
  }

  private ILoggingEvent line(String message) {
    return log.list.stream()
        .filter(event -> event.getFormattedMessage().startsWith(message))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No line: " + message));
  }

  /** No line's message or field quotes a value sent, an issuer name, an ISIN or the secret. */
  private void assertNothingQuoted() {
    for (ILoggingEvent event : log.list) {
      String text = event.getFormattedMessage() + " " + fields(event);
      assertThat(text)
          .doesNotContain(MARKER)
          .doesNotContain("ZQXISSUER")
          .doesNotContain(ISIN)
          .doesNotContain(SECRET)
          .doesNotContain("127.0.0.1");
    }
  }

  private static Map<String, String> fields(ILoggingEvent event) {
    List<KeyValuePair> pairs = Objects.requireNonNullElse(event.getKeyValuePairs(), List.of());
    return pairs.stream()
        .collect(Collectors.toMap(pair -> pair.key, pair -> String.valueOf(pair.value)));
  }

  private static ScreenerBondList page(
      List<ScreenerBond> items, @Nullable List<IssuerGroup> groups, @Nullable String nextToken) {
    return new ScreenerBondList(AS_OF, AS_OF, VolumePeriod.ONE_MONTH, items, groups, nextToken);
  }

  private static DatedScreenerFacets facets(CouponHistogram couponHistogram) {
    ScreenerFacets counted = ScreenerFacets.of(List.of(), ScreenerFilters.NONE, AS_OF, null);
    return new DatedScreenerFacets(
        AS_OF,
        AS_OF,
        new ScreenerFacets(
            counted.totals(),
            counted.ratingGrade(),
            counted.ratingAgency(),
            counted.issuerType(),
            counted.security(),
            counted.seniority(),
            counted.interestFrequency(),
            counted.structure(),
            counted.taxTreatment(),
            counted.sharesListed(),
            counted.issuers(),
            counted.industries(),
            counted.industryNotKnownCount(),
            couponHistogram,
            counted.maturityHistogram(),
            counted.priceHistogram(),
            counted.creditEnhancedCount()));
  }

  private static ScreenerBond bond(String isin) {
    return bond(isin, null);
  }

  private static ScreenerBond bond(String isin, @Nullable BigDecimal income) {
    ScreenerRating rating = ScreenerRating.of("ACUITE", "ACUITE BBB-", null, null);
    Map<VolumePeriod, BigInteger> volumes = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      volumes.put(period, BigInteger.ZERO);
    }
    return new ScreenerBond(
        Isin.of(isin),
        ISSUER,
        null,
        rating,
        List.of(rating),
        Set.of(RatingAgencyGroup.OTHER),
        new BigDecimal("7.5"),
        income,
        InterestFrequency.OTHER,
        Structure.NOT_KNOWN,
        LocalDate.parse("2027-01-01"),
        false,
        new LastTrade(AS_OF, null, null, null),
        new TradedVolumes(volumes),
        Backing.NOT_KNOWN,
        RepaymentPriority.NOT_KNOWN,
        IssuerType.GOVERNMENT_PSU,
        false,
        false,
        YieldFigure.absent(YieldReason.NOT_YET_COMPUTED),
        null,
        null,
        List.of(),
        null,
        TaxTreatment.NOT_KNOWN,
        SharesListed.NOT_KNOWN,
        null);
  }

  private ScreenerLoad load(LocalDate asOfDate) {
    RuntimeException failure = loadFailure;
    if (failure != null) {
      throw failure;
    }
    return ScreenerLoad.NO_ANCHOR;
  }

  /** A decimal that fails when it is written, as a body that breaks during serialisation. */
  @SuppressWarnings("serial")
  private static final class UnwritableDecimal extends BigDecimal {

    UnwritableDecimal() {
      super("8940.00");
    }

    @Override
    public String toString() {
      throw new IllegalStateException(MARKER + " while writing");
    }

    @Override
    public String toPlainString() {
      throw new IllegalStateException(MARKER + " while writing");
    }
  }

  /** A clock a test moves by hand, which can be told to fail after some reads. */
  private static final class MovableClock extends Clock {

    private Instant now = START;
    private int readsLeft = Integer.MAX_VALUE;

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    void failAfter(int reads) {
      readsLeft = reads;
    }

    @Override
    public Instant instant() {
      if (readsLeft-- <= 0) {
        throw new IllegalStateException("clock unavailable");
      }
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      throw new UnsupportedOperationException("The test clock has one zone");
    }
  }
}
