package com.bondplatform.dataprocessing.screener.adapter.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.OriginSecrets;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Test case U-SCR-11: the read function refuses to start without valid screener origin secrets, and
 * a function without the read routes never asks for them.
 */
class ScreenerOriginConfigurationTest {

  private static final String VALID = "valid-origin-value-0123456789abcdef";

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(ScreenerOriginConfiguration.class);

  @Test
  void readFunctionStartsWithOneOrTwoValidValues() {
    for (String setting : new String[] {VALID, VALID + "," + VALID.toUpperCase(Locale.ROOT)}) {
      runner
          .withPropertyValues(
              "data-processing.api.read-routes=true",
              "data-processing.screener.origin-secrets=" + setting)
          .run(
              context -> {
                assertThat(context).hasNotFailed().hasSingleBean(OriginSecrets.class);
                assertThat(context.getBean(OriginSecrets.class).accepts(VALID)).isTrue();
              });
    }
  }

  @Test
  void readFunctionRefusesToStartWithoutTheSetting() {
    runner
        .withPropertyValues("data-processing.api.read-routes=true")
        .run(
            context ->
                assertThat(context)
                    .getFailure()
                    .rootCause()
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("SCREENER_ORIGIN_SECRETS is required"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        VALID + "," + VALID + "," + VALID,
        "too-short-origin-value",
        VALID + ",too-short-origin-value"
      })
  void readFunctionRefusesToStartWithAnInvalidSetting(String setting) {
    runner
        .withPropertyValues(
            "data-processing.api.read-routes=true",
            "data-processing.screener.origin-secrets=" + setting)
        .run(
            context ->
                assertThat(context)
                    .getFailure()
                    .rootCause()
                    .isInstanceOf(IllegalArgumentException.class)
                    .message()
                    .doesNotContain(VALID)
                    .doesNotContain("too-short"));
  }

  @Test
  void functionWithoutReadRoutesNeedsNoSecret() {
    runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(OriginSecrets.class));
  }
}
