package com.bondplatform.dataprocessing.screener.adapter.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.application.ScreenerSource;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Creating the screener beans loads nothing (LLD sections 20.9 and 23.1, SnapStart). */
class ScreenerConfigurationTest {

  @Test
  void creatingTheLoaderLoadsNothingUntilItIsCalled() {
    AtomicInteger loads = new AtomicInteger();
    ScreenerSource source =
        asOfDate -> {
          loads.incrementAndGet();
          return ScreenerLoad.NO_ANCHOR;
        };
    ScreenerConfiguration configuration = new ScreenerConfiguration();

    var loader =
        configuration.screenerCopyLoader(
            source,
            configuration.screenerRowBuilder(),
            Clock.fixed(Instant.parse("2026-11-28T06:00:00Z"), ZoneOffset.UTC));

    assertThat(loads).hasValue(0);
    assertThat(loader.load().rows()).isEmpty();
    assertThat(loads).hasValue(1);
  }

  @Test
  void creatingTheHolderAndWarmUpLoadsNothingUntilTheWarmUpRuns() {
    AtomicInteger loads = new AtomicInteger();
    ScreenerSource source =
        asOfDate -> {
          loads.incrementAndGet();
          return ScreenerLoad.NO_ANCHOR;
        };
    Clock clock = Clock.fixed(Instant.parse("2026-11-28T06:00:00Z"), ZoneOffset.UTC);
    ScreenerConfiguration configuration = new ScreenerConfiguration();

    var warmUp =
        configuration.screenerWarmUp(
            configuration.screenerCopyHolder(
                configuration.screenerCopyLoader(source, configuration.screenerRowBuilder(), clock),
                clock));

    assertThat(loads).hasValue(0);
    assertThat(warmUp.warmUp()).isTrue();
    assertThat(loads).hasValue(1);
  }
}
