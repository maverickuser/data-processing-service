package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.OriginSecrets;
import com.bondplatform.dataprocessing.shared.adapter.web.ApiProblemException;
import com.bondplatform.dataprocessing.shared.adapter.web.ProblemType;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * Test case U-SCR-11: the screener origin check refuses every request without an accepted secret
 * before anything else runs, and leaves other routes alone.
 */
@ExtendWith(OutputCaptureExtension.class)
class ScreenerOriginFilterTest {

  private static final String CURRENT = "current-origin-value-0123456789abcdef";
  private static final String NEXT = "next-origin-value-0123456789abcdef0123";
  private static final String BONDS = "/v1/screener/bonds";

  private final List<Exception> resolved = new ArrayList<>();
  private final List<HttpServletRequest> resolvedRequests = new ArrayList<>();
  private final HandlerExceptionResolver resolver =
      (request, response, handler, exception) -> {
        resolved.add(exception);
        resolvedRequests.add(request);
        return new ModelAndView();
      };
  private final ScreenerOriginFilter filter =
      new ScreenerOriginFilter(OriginSecrets.parse(CURRENT + "," + NEXT), resolver);

  @Test
  void missingHeaderIsForbiddenAndGoesNoFurther() throws Exception {
    assertRefused(request(BONDS, null));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "wrong", CURRENT + " ", "x" + NEXT})
  void emptyOrWrongHeaderIsForbiddenAndGoesNoFurther(String header) throws Exception {
    assertRefused(request(BONDS, header));
  }

  @Test
  void headerSentTwiceIsForbiddenEvenWhenOneValueIsAccepted() throws Exception {
    MockHttpServletRequest request = request(BONDS, CURRENT);
    request.addHeader(ScreenerOriginFilter.HEADER, "anything");

    assertRefused(request);
    MockHttpServletRequest twiceAccepted = request(BONDS, CURRENT);
    twiceAccepted.addHeader(ScreenerOriginFilter.HEADER, CURRENT);
    assertRefused(twiceAccepted);
  }

  @Test
  void acceptedValueFollowedByCommaIsForbidden() throws Exception {
    assertRefused(request(BONDS, CURRENT + ",x"));
  }

  @Test
  void onlySingleHeaderValueIsCompared() {
    assertThat(ScreenerOriginFilter.onlyValue(null)).isNull();
    assertThat(ScreenerOriginFilter.onlyValue(Collections.emptyEnumeration())).isNull();
    assertThat(ScreenerOriginFilter.onlyValue(Collections.enumeration(List.of(CURRENT))))
        .isEqualTo(CURRENT);
    assertThat(ScreenerOriginFilter.onlyValue(Collections.enumeration(List.of(CURRENT, "x"))))
        .isNull();
  }

  @Test
  void headerDifferingOnlyInCaseIsForbidden() throws Exception {
    assertRefused(request("/v1/screener/facets", CURRENT.toUpperCase(Locale.ROOT)));
  }

  @ParameterizedTest
  @ValueSource(strings = {CURRENT, NEXT})
  void eachConfiguredValueIsAccepted(String header) throws Exception {
    MockHttpServletRequest request = request(BONDS, header);
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertThat(chain.getRequest()).isSameAs(request);
    assertThat(resolved).isEmpty();
    // U-SCR-07: every screener response starts uncacheable; only the controller's 200 replaces it
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/v1/screener",
        "/v1/screener/",
        "/v1/%73creener/bonds",
        "/v1/screener;x=1/bonds",
        "//v1//screener/bonds",
        "/V1/Screener/Facets"
      })
  void everySpellingOfScreenerPathsIsChecked(String path) throws Exception {
    assertRefused(request(path, null));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/v1/securities",
        "/v1/screenerx",
        "/v1/metrics",
        "/docs",
        "/v2/screener/bonds",
        "/screener/bonds"
      })
  void otherRoutesPassWithoutTheHeader(String path) throws Exception {
    MockHttpServletRequest request = request(path, null);
    MockFilterChain chain = new MockFilterChain();

    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(request, response, chain);

    assertThat(chain.getRequest()).as(path).isSameAs(request);
    assertThat(resolved).isEmpty();
    assertThat(response.getHeader("Cache-Control")).as(path).isNull();
  }

  @Test
  void malformedCharacterSetIsNotResolvedBeforeTheCheck() throws Exception {
    MockHttpServletRequest request = request("/v1/%73creener/bonds", null);
    request.addHeader("Content-Type", "application/json; charset=\"x y\"");

    assertRefused(request);
    HttpServletRequest seen = resolvedRequests.get(resolvedRequests.size() - 1);
    assertThat(seen.getContentType()).isNull();
    assertThat(seen.getCharacterEncoding()).isNull();
    assertThat(seen.getHeader("Content-Type")).isNull();
  }

  @Test
  void undecodablePathIsCheckedAsItIs() {
    assertThat(ScreenerOriginFilter.isScreenerPath("/v1/screener/%zz")).isTrue();
    assertThat(ScreenerOriginFilter.isScreenerPath("/v1/securities/%zz")).isFalse();
  }

  @Test
  void headerValueIsNeverLogged(CapturedOutput output) throws Exception {
    String sent = "attempted-origin-value-should-not-appear";

    assertRefused(request(BONDS, sent));
    filter.doFilter(request(BONDS, CURRENT), new MockHttpServletResponse(), new MockFilterChain());

    assertThat(output.getAll()).doesNotContain(sent).doesNotContain(CURRENT);
  }

  private void assertRefused(MockHttpServletRequest request) throws Exception {
    resolved.clear();
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertThat(chain.getRequest()).as("the rest of the chain never runs").isNull();
    assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
    assertThat(resolved)
        .singleElement()
        .isInstanceOfSatisfying(
            ApiProblemException.class,
            problem -> {
              assertThat(problem.type()).isEqualTo(ProblemType.FORBIDDEN);
              assertThat(problem.detail()).isEqualTo(ScreenerOriginFilter.FORBIDDEN_DETAIL);
              assertThat(problem.errors()).isEmpty();
            });
  }

  private static MockHttpServletRequest request(String path, @Nullable String header) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
    if (header != null) {
      request.addHeader(ScreenerOriginFilter.HEADER, header);
    }
    return request;
  }
}
