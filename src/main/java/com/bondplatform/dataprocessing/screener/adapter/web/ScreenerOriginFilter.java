package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.domain.OriginSecrets;
import com.bondplatform.dataprocessing.shared.adapter.web.ApiProblemException;
import com.bondplatform.dataprocessing.shared.adapter.web.ProblemType;
import com.bondplatform.dataprocessing.shared.adapter.web.RequestWithoutContentType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.util.UriUtils;

/**
 * The origin check of the screener routes (LLD section 20.10): a request under {@code /v1/screener}
 * goes further only when its {@value #HEADER} header is sent once, as one value, and equals an
 * accepted origin secret. Any other request is a {@code 403} {@link ProblemType#FORBIDDEN} problem
 * with a fixed detail, and nothing after this filter runs: no parsing, no use case, no database
 * work. Every screener response, accepted or not, starts with {@code Cache-Control: no-store}, so
 * every problem keeps it; only the controller's {@code 200} replaces it (LLD section 20.10).
 * Requests on other paths pass untouched.
 *
 * <p>The path is matched after decoding, removing {@code ;} parameters and merging repeated
 * slashes, ignoring case, so no spelling that the router would resolve to a screener route slips
 * past. The header's value is never logged or echoed.
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBooleanProperty("data-processing.api.read-routes")
// After SecurityHeadersFilter, so a refusal carries the security headers, and
// ScreenerRequestObserver,
// so a refusal is timed and counted; before every other filter that reads the request
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class ScreenerOriginFilter extends OncePerRequestFilter {

  /** The header CloudFront sends with the origin secret. */
  public static final String HEADER = "X-Screener-Origin-Secret";

  static final String FORBIDDEN_DETAIL =
      "The screener routes are served only through the bond screener site.";

  /** The {@code Cache-Control} of every screener response but a {@code 200}. */
  static final String NO_STORE = "no-store";

  private static final String SCREENER_PATH = "/v1/screener";
  private static final Pattern MATRIX_PARAMETERS = Pattern.compile(";[^/]*");
  private static final Pattern REPEATED_SLASHES = Pattern.compile("/{2,}");

  private final OriginSecrets secrets;
  private final HandlerExceptionResolver problems;

  /**
   * Creates the filter.
   *
   * @param secrets the accepted origin secrets
   * @param problems turns a refusal into the problem response, as for every other error
   */
  public ScreenerOriginFilter(
      OriginSecrets secrets,
      @Qualifier("handlerExceptionResolver") HandlerExceptionResolver problems) {
    this.secrets = secrets;
    this.problems = problems;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    String uri = request.getRequestURI();
    return !isScreenerPath(
        uri.substring(Math.min(request.getContextPath().length(), uri.length())));
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    // Every screener response is uncacheable unless the controller answers 200 and replaces this
    response.setHeader(HttpHeaders.CACHE_CONTROL, NO_STORE);
    if (secrets.accepts(onlyValue(request.getHeaders(HEADER)))) {
      chain.doFilter(request, response);
      return;
    }
    // This runs before the character set is checked, so the problem is written without it
    problems.resolveException(
        new RequestWithoutContentType(request),
        response,
        null,
        new ApiProblemException(ProblemType.FORBIDDEN, FORBIDDEN_DETAIL));
  }

  /**
   * Returns the header's value when it was sent exactly once, otherwise {@code null}. The container
   * splits a header at commas, so {@code <secret>,anything} arrives as two values and is refused
   * here, as is a repeated header: the comparison is with the whole header.
   */
  static @Nullable String onlyValue(@Nullable Enumeration<String> values) {
    if (values == null || !values.hasMoreElements()) {
      return null;
    }
    String first = values.nextElement();
    return values.hasMoreElements() ? null : first;
  }

  /**
   * Tells whether a raw request path is {@code /v1/screener} or below it, in any case.
   *
   * <p>The path is decoded as UTF-8 here, never with the request's declared character set: that
   * name is checked later, by the character-set filter, and must not be resolved first. A path that
   * cannot be decoded is checked as it is; the router cannot resolve it to a screener route either.
   */
  static boolean isScreenerPath(String rawPath) {
    String normalized = normalizedPath(rawPath);
    return normalized.equals(SCREENER_PATH) || normalized.startsWith(SCREENER_PATH + "/");
  }

  /**
   * Returns a raw request path without {@code ;} parameters, decoded as UTF-8 when it can be, with
   * repeated slashes merged and in lower case: the spelling the screener's filters compare.
   */
  static String normalizedPath(String rawPath) {
    String path = MATRIX_PARAMETERS.matcher(rawPath).replaceAll("");
    try {
      path = UriUtils.decode(path, StandardCharsets.UTF_8);
    } catch (IllegalArgumentException malformed) {
      // checked undecoded
    }
    return REPEATED_SLASHES.matcher(path).replaceAll("/").toLowerCase(Locale.ROOT);
  }
}
