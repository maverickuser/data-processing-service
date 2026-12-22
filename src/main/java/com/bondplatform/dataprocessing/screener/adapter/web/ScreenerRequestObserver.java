package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.application.ScreenerCopyHolder;
import com.bondplatform.dataprocessing.shared.adapter.web.ProblemDetailFactory;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import com.bondplatform.dataprocessing.shared.supplier.IdSupplier;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Writes the request log line {@code Screener request served} and records {@code ScreenerRequest}
 * and {@code ScreenerLatency} for each request of the five screener routes ({@code
 * /v1/screener/bonds}, {@code /v1/screener/facets}, a bond, its volumes and its position), once its
 * response is complete (LLD sections 20.10 and 23.8).
 *
 * <p>It runs before the origin check, so a refused request is timed and counted too. It gives the
 * request a {@code correlationId} in the logging context, so every line the request logs carries
 * it, and a problem answered to it shows the same identifier. The status logged is the final one: a
 * {@code 500} written after the controller asked for a {@code 200} is a server error.
 *
 * <p>Observing never changes a response: a failure to log or to record a metric is logged and
 * ignored. The line holds only fixed names and counts, never a parameter value, the query, the
 * origin header or the caller's address.
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBooleanProperty("data-processing.api.read-routes")
// After SecurityHeadersFilter and before ScreenerOriginFilter
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class ScreenerRequestObserver extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(ScreenerRequestObserver.class);
  private static final String BONDS = "/v1/screener/bonds";
  private static final String FACETS = "/v1/screener/facets";
  private static final Pattern RAW_MATRIX_PARAMETERS = Pattern.compile(";[^/]*");
  private static final Pattern RAW_REPEATED_SLASHES = Pattern.compile("/{2,}");

  /** The slashes of {@code /v1/screener/bonds/{isin}}. */
  private static final long BOND_PATH_SLASHES = 4;

  /** The last segment of {@code /v1/screener/bonds/{isin}/volumes} (decision 0015). */
  private static final String VOLUMES = "/volumes";

  /** The last segment of {@code /v1/screener/bonds/{isin}/position} (decision 0025). */
  private static final String POSITION = "/position";

  private final ScreenerCopyHolder holder;
  private final Metrics metrics;
  private final Clock clock;
  private final IdSupplier ids;

  /**
   * Creates the observer.
   *
   * @param holder tells whether a request attempted to load the copy
   * @param metrics records the request's metrics
   * @param clock times the request
   * @param ids gives each request its correlation identifier
   */
  public ScreenerRequestObserver(
      ScreenerCopyHolder holder, Metrics metrics, Clock clock, IdSupplier ids) {
    this.holder = holder;
    this.metrics = metrics;
    this.clock = clock;
    this.ids = ids;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return routeOf(request) == null;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Start start;
    try {
      start = new Start(clock.instant(), holder.loadAttempts(), ids.nextId().toString());
    } catch (RuntimeException e) {
      // Without a start the request cannot be observed, but it is still served
      LOG.atWarn()
          .addKeyValue("exceptionClass", e.getClass().getName())
          .log("Screener request not observed");
      chain.doFilter(request, response);
      return;
    }
    try (MDC.MDCCloseable correlation =
        MDC.putCloseable(ProblemDetailFactory.CORRELATION_ID, start.correlationId())) {
      Throwable thrown = null;
      try {
        chain.doFilter(request, response);
      } catch (ServletException | IOException | RuntimeException | Error e) {
        thrown = e;
        throw e;
      } finally {
        observe(request, response, start, thrown);
      }
    }
  }

  private void observe(
      HttpServletRequest request,
      HttpServletResponse response,
      Start start,
      @Nullable Throwable thrown) {
    try {
      String route = requireRoute(request);
      int status =
          thrown == null ? response.getStatus() : HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
      Outcome outcome = Outcome.of(status);
      boolean refreshed = holder.loadAttempts() != start.loadAttempts();
      long durationMs = Duration.between(start.at(), clock.instant()).toMillis();
      ScreenerRequestDetails details = ScreenerRequestDetails.of(request);
      var line =
          LOG.atInfo()
              .addKeyValue("route", route)
              .addKeyValue("status", status)
              .addKeyValue("outcome", outcome.name())
              .addKeyValue("refreshed", refreshed)
              .addKeyValue("durationMs", durationMs)
              .addKeyValue(
                  "pageSize",
                  details == null || outcome != Outcome.SUCCESS ? 0 : details.pageSize())
              .addKeyValue("activeFilterGroups", details == null ? 0 : details.activeFilterGroups())
              .addKeyValue("mode", details == null ? null : details.mode())
              .addKeyValue("sort", details == null ? null : details.sort());
      Throwable cause = thrown == null ? handledException(request) : thrown;
      if (outcome == Outcome.SERVER_ERROR && cause != null) {
        // The class only: an exception's message can quote a value
        line = line.addKeyValue("exceptionClass", cause.getClass().getName());
      }
      line.log("Screener request served");
      record(Metric.SCREENER_REQUEST, 1, Map.of("Route", route, "Outcome", outcome.name()));
      record(
          Metric.SCREENER_LATENCY,
          durationMs,
          Map.of("Route", route, "Refreshed", String.valueOf(refreshed)));
    } catch (RuntimeException e) {
      LOG.atWarn()
          .addKeyValue("exceptionClass", e.getClass().getName())
          .log("Screener request not observed");
    }
  }

  private void record(Metric metric, long value, Map<String, String> dimensions) {
    try {
      metrics.record(metric, value, dimensions);
    } catch (RuntimeException e) {
      LOG.atWarn()
          .addKeyValue("metric", metric.metricName())
          .addKeyValue("exceptionClass", e.getClass().getName())
          .log("Metric not recorded");
    }
  }

  /** The exception the shared handler answered, which the dispatcher keeps in the request. */
  private static @Nullable Throwable handledException(HttpServletRequest request) {
    return request.getAttribute(DispatcherServlet.EXCEPTION_ATTRIBUTE) instanceof Throwable handled
        ? handled
        : null;
  }

  private static String requireRoute(HttpServletRequest request) {
    String route = routeOf(request);
    if (route == null) {
      throw new IllegalStateException("Not a screener route");
    }
    return route;
  }

  /**
   * Returns {@code bonds}, {@code facets}, for {@code /v1/screener/bonds/{isin}} (decision 0014)
   * {@code bond}, for {@code /v1/screener/bonds/{isin}/volumes} (decision 0015) {@code volumes}, or
   * for {@code /v1/screener/bonds/{isin}/position} (decision 0025) {@code position} for a screener
   * route, otherwise {@code null}.
   */
  static @Nullable String routeOf(HttpServletRequest request) {
    String uri = request.getRequestURI();
    String path =
        ScreenerOriginFilter.normalizedPath(
            uri.substring(Math.min(request.getContextPath().length(), uri.length())));
    return switch (path) {
      case BONDS -> "bonds";
      case FACETS -> "facets";
      default -> bondRoute(path, uri);
    };
  }

  private static @Nullable String bondRoute(String path, String uri) {
    if (!isBondPath(path)) {
      return null;
    }
    long slashes = rawSlashes(uri);
    if (slashes == BOND_PATH_SLASHES) {
      return "bond";
    }
    if (slashes != BOND_PATH_SLASHES + 1) {
      return null;
    }
    if (endsWithSegment(path, VOLUMES)) {
      return "volumes";
    }
    return endsWithSegment(path, POSITION) ? "position" : null;
  }

  /** Whether a bond path ends with a segment after a non-empty ISIN segment. */
  private static boolean endsWithSegment(String path, String segment) {
    return path.endsWith(segment) && path.length() > BONDS.length() + 1 + segment.length();
  }

  /**
   * The slashes of the raw path, before decoding, or -1 with a trailing slash: an encoded slash
   * inside the ISIN, which the controller still answers, keeps the request on its route.
   */
  private static long rawSlashes(String rawUri) {
    String raw = RAW_MATRIX_PARAMETERS.matcher(rawUri).replaceAll("");
    raw = RAW_REPEATED_SLASHES.matcher(raw).replaceAll("/");
    return raw.endsWith("/") ? -1 : raw.chars().filter(c -> c == '/').count();
  }

  /**
   * Whether a normalized path starts as one bond's: {@code /v1/screener/bonds/} and more; {@link
   * #rawSlashes} counts, before decoding, the segments of the rest.
   */
  private static boolean isBondPath(String path) {
    return path.startsWith(BONDS + "/") && path.length() > BONDS.length() + 1;
  }

  /** When a request arrived, the holder's load attempts then, and the request's identifier. */
  private record Start(Instant at, long loadAttempts, String correlationId) {}

  /** A request's outcome, the {@code Outcome} dimension of {@code ScreenerRequest}. */
  enum Outcome {
    SUCCESS,
    FORBIDDEN,
    CLIENT_ERROR,
    SERVER_ERROR;

    /** Returns the outcome of a final status; the origin check is the only source of 403. */
    static Outcome of(int status) {
      if (status >= 500) {
        return SERVER_ERROR;
      }
      if (status == HttpServletResponse.SC_FORBIDDEN) {
        return FORBIDDEN;
      }
      return status >= 400 ? CLIENT_ERROR : SUCCESS;
    }
  }
}
