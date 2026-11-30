package com.bondplatform.dataprocessing.screener.adapter.config;

import com.bondplatform.dataprocessing.screener.domain.OriginSecrets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Reads the accepted screener origin secrets when the read routes are on (LLD sections 20.10 and
 * 20.11). A missing, over-long or too-short setting fails startup, so the read function never
 * serves the screener routes without its origin check.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("data-processing.api.read-routes")
public class ScreenerOriginConfiguration {

  /**
   * The accepted values of {@code data-processing.screener.origin-secrets}.
   *
   * @throws IllegalArgumentException if the setting breaks a rule of {@link OriginSecrets#parse}
   */
  @Bean
  public OriginSecrets originSecrets(
      @Value("${data-processing.screener.origin-secrets:}") String commaSeparated) {
    return OriginSecrets.parse(commaSeparated);
  }
}
