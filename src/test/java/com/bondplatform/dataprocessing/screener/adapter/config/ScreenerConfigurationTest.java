package com.bondplatform.dataprocessing.screener.adapter.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.application.ScreenerSource;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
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
            configuration.screenerRowBuilder(NoYieldFallbacks::explain),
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
                configuration.screenerCopyLoader(
                    source, configuration.screenerRowBuilder(NoYieldFallbacks::explain), clock),
                () -> 0L,
                clock,
                new RecordedMetrics()));

    assertThat(loads).hasValue(0);
    assertThat(warmUp.warmUp()).isTrue();
    assertThat(loads).hasValue(1);
  }

  @Test
  void creatingTheRouteBeansLoadsNothingUntilRequestIsServed() {
    AtomicInteger loads = new AtomicInteger();
    ScreenerSource source =
        asOfDate -> {
          loads.incrementAndGet();
          return ScreenerLoad.NO_ANCHOR;
        };
    Clock clock = Clock.fixed(Instant.parse("2026-11-28T06:00:00Z"), ZoneOffset.UTC);
    ScreenerConfiguration configuration = new ScreenerConfiguration();
    var holder =
        configuration.screenerCopyHolder(
            configuration.screenerCopyLoader(
                source, configuration.screenerRowBuilder(NoYieldFallbacks::explain), clock),
            () -> 0L,
            clock,
            new RecordedMetrics());

    var list = configuration.listScreenerBonds(holder);
    var facets = configuration.getScreenerFacets(holder);
    var parser = configuration.screenerQueryParser();

    assertThat(loads).hasValue(0);
    var query = parser.parseFacets(Map.of());
    assertThat(facets.facets(query.filters(), query.issuerSearch()).facets().totals().matching())
        .isZero();
    var options = parser.parseBondList(Map.of()).options();
    assertThat(
            list.list(
                    query.filters(),
                    options.sort(),
                    options.order(),
                    options.volumePeriod(),
                    options.groupByIssuer(),
                    options.group(),
                    options.pageToken())
                .items())
        .isEmpty();
    assertThat(loads).as("one copy serves both").hasValue(1);
  }
}
