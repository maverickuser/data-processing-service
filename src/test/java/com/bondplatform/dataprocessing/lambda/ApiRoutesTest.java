package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.bondplatform.dataprocessing.admission.adapter.web.EventIngestionController;
import com.bondplatform.dataprocessing.admission.application.AdmitSubmission;
import com.bondplatform.dataprocessing.admission.domain.SubmissionValidator;
import com.bondplatform.dataprocessing.review.adapter.web.ApiDocumentationController;
import com.bondplatform.dataprocessing.review.adapter.web.DailyMarketSummaryController;
import com.bondplatform.dataprocessing.review.adapter.web.JobStatusController;
import com.bondplatform.dataprocessing.review.adapter.web.MetricsController;
import com.bondplatform.dataprocessing.review.adapter.web.SecurityController;
import com.bondplatform.dataprocessing.review.application.GetJobStatus;
import com.bondplatform.dataprocessing.review.application.GetSecurity;
import com.bondplatform.dataprocessing.review.application.GetSecurityMetrics;
import com.bondplatform.dataprocessing.review.application.ListDailyMarketSummaries;
import com.bondplatform.dataprocessing.review.application.ListJobErrors;
import com.bondplatform.dataprocessing.review.application.ListSecurities;
import com.bondplatform.dataprocessing.screener.adapter.config.ScreenerOriginConfiguration;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerController;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerOriginFilter;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser;
import com.bondplatform.dataprocessing.screener.application.GetScreenerBondDetail;
import com.bondplatform.dataprocessing.screener.application.GetScreenerBondPosition;
import com.bondplatform.dataprocessing.screener.application.GetScreenerFacets;
import com.bondplatform.dataprocessing.screener.application.GetScreenerVolumes;
import com.bondplatform.dataprocessing.screener.application.ListScreenerBonds;
import com.bondplatform.dataprocessing.shared.adapter.web.PublicApiProperties;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * The read API function and the submission function each serve only their own routes (LLD section
 * 23.1): the public, unauthenticated read function has no route that writes.
 */
class ApiRoutesTest {

  /** A test-only origin secret: a context with the read routes on does not start without one. */
  private static final String ORIGIN_SECRET =
      "data-processing.screener.origin-secrets=test-origin-value-not-used-in-any-deployment";

  private final WebApplicationContextRunner runner =
      new WebApplicationContextRunner()
          .withBean(
              "handlerExceptionResolver",
              HandlerExceptionResolver.class,
              () -> mock(HandlerExceptionResolver.class))
          .withBean(SubmissionValidator.class, () -> mock(SubmissionValidator.class))
          .withBean(AdmitSubmission.class, () -> mock(AdmitSubmission.class))
          .withBean(
              PublicApiProperties.class,
              () -> new PublicApiProperties(URI.create("https://processing.example")))
          .withBean(GetSecurity.class, () -> mock(GetSecurity.class))
          .withBean(ListSecurities.class, () -> mock(ListSecurities.class))
          .withBean(GetSecurityMetrics.class, () -> mock(GetSecurityMetrics.class))
          .withBean(GetJobStatus.class, () -> mock(GetJobStatus.class))
          .withBean(ListJobErrors.class, () -> mock(ListJobErrors.class))
          .withBean(ListDailyMarketSummaries.class, () -> mock(ListDailyMarketSummaries.class))
          .withBean(ScreenerQueryParser.class, ScreenerQueryParser::new)
          .withBean(ListScreenerBonds.class, () -> mock(ListScreenerBonds.class))
          .withBean(GetScreenerFacets.class, () -> mock(GetScreenerFacets.class))
          .withBean(GetScreenerBondDetail.class, () -> mock(GetScreenerBondDetail.class))
          .withBean(GetScreenerVolumes.class, () -> mock(GetScreenerVolumes.class))
          .withBean(GetScreenerBondPosition.class, () -> mock(GetScreenerBondPosition.class))
          .withUserConfiguration(
              EventIngestionController.class,
              SecurityController.class,
              MetricsController.class,
              DailyMarketSummaryController.class,
              JobStatusController.class,
              ApiDocumentationController.class,
              ScreenerOriginConfiguration.class,
              ScreenerOriginFilter.class,
              ScreenerController.class);

  @Test
  void readFunctionServesOnlyTheReadRoutes() {
    runner
        .withPropertyValues("data-processing.api.read-routes=true", ORIGIN_SECRET)
        .run(
            context -> {
              assertThat(context).doesNotHaveBean(EventIngestionController.class);
              assertThat(context)
                  .hasSingleBean(ScreenerOriginFilter.class)
                  .hasSingleBean(ScreenerController.class)
                  .hasSingleBean(SecurityController.class)
                  .hasSingleBean(MetricsController.class)
                  .hasSingleBean(DailyMarketSummaryController.class)
                  .hasSingleBean(JobStatusController.class)
                  .hasSingleBean(ApiDocumentationController.class);
            });
  }

  @Test
  void submissionFunctionServesOnlyTheSubmissionRoute() {
    runner
        .withPropertyValues("data-processing.api.submission-routes=true")
        .run(
            context -> {
              assertThat(context).hasSingleBean(EventIngestionController.class);
              assertThat(context)
                  .doesNotHaveBean(ScreenerOriginFilter.class)
                  .doesNotHaveBean(ScreenerController.class)
                  .doesNotHaveBean(SecurityController.class)
                  .doesNotHaveBean(MetricsController.class)
                  .doesNotHaveBean(DailyMarketSummaryController.class)
                  .doesNotHaveBean(JobStatusController.class)
                  .doesNotHaveBean(ApiDocumentationController.class);
            });
  }

  @Test
  void functionWithoutRouteSettingsServesNothing() {
    runner.run(
        context ->
            assertThat(context)
                .doesNotHaveBean(EventIngestionController.class)
                .doesNotHaveBean(ScreenerOriginFilter.class)
                .doesNotHaveBean(ScreenerController.class)
                .doesNotHaveBean(SecurityController.class)
                .doesNotHaveBean(MetricsController.class)
                .doesNotHaveBean(DailyMarketSummaryController.class)
                .doesNotHaveBean(JobStatusController.class)
                .doesNotHaveBean(ApiDocumentationController.class));
  }

  // U-SCR-11
  @Test
  void readFunctionRefusesToStartWithoutAnOriginSecret() {
    runner
        .withPropertyValues("data-processing.api.read-routes=true")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void testsServeEveryRoute() {
    runner
        .withPropertyValues(
            "data-processing.api.read-routes=true",
            "data-processing.api.submission-routes=true",
            ORIGIN_SECRET)
        .run(
            context ->
                assertThat(context)
                    .hasSingleBean(ScreenerOriginFilter.class)
                    .hasSingleBean(ScreenerController.class)
                    .hasSingleBean(EventIngestionController.class)
                    .hasSingleBean(SecurityController.class)
                    .hasSingleBean(MetricsController.class)
                    .hasSingleBean(DailyMarketSummaryController.class)
                    .hasSingleBean(JobStatusController.class));
  }
}
