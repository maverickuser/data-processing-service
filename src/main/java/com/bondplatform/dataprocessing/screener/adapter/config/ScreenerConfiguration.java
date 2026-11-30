package com.bondplatform.dataprocessing.screener.adapter.config;

import com.bondplatform.dataprocessing.screener.application.ScreenerCopyLoader;
import com.bondplatform.dataprocessing.screener.application.ScreenerSource;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilder;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Creates the screener copy loader. Creating it reads nothing: no copy is loaded while the
 * application starts (LLD sections 20.9 and 23.1), and no route calls it yet.
 */
@Configuration(proxyBeanMethods = false)
public class ScreenerConfiguration {

  /** Builds screener rows; stateless, so one serves every load. */
  @Bean
  public ScreenerRowBuilder screenerRowBuilder() {
    return new ScreenerRowBuilder();
  }

  /** Loads a screener copy when called. */
  @Bean
  public ScreenerCopyLoader screenerCopyLoader(
      ScreenerSource source, ScreenerRowBuilder rowBuilder, Clock clock) {
    return new ScreenerCopyLoader(source, rowBuilder, clock);
  }
}
