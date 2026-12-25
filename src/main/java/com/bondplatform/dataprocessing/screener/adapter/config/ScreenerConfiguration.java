package com.bondplatform.dataprocessing.screener.adapter.config;

import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser;
import com.bondplatform.dataprocessing.screener.application.BondDetailSource;
import com.bondplatform.dataprocessing.screener.application.DataGenerationSource;
import com.bondplatform.dataprocessing.screener.application.GetScreenerBondDetail;
import com.bondplatform.dataprocessing.screener.application.GetScreenerBondPosition;
import com.bondplatform.dataprocessing.screener.application.GetScreenerFacets;
import com.bondplatform.dataprocessing.screener.application.GetScreenerVolumes;
import com.bondplatform.dataprocessing.screener.application.ListScreenerBonds;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyHolder;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyLoader;
import com.bondplatform.dataprocessing.screener.application.ScreenerSource;
import com.bondplatform.dataprocessing.screener.application.ScreenerWarmUp;
import com.bondplatform.dataprocessing.screener.application.VolumeSource;
import com.bondplatform.dataprocessing.screener.domain.NoYieldExplainer;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilder;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Creates the screener copy loader, the environment's copy holder, the warm-up, the two use cases
 * of the screener routes and their query parser. Creating them reads nothing: no copy is loaded
 * while the application starts (LLD sections 20.9 and 23.1); the warm-up event of {@code
 * ReadApiHandler} and the screener routes load it on first use.
 */
@Configuration(proxyBeanMethods = false)
public class ScreenerConfiguration {

  /** Builds screener rows; stateless, so one serves every load. */
  @Bean
  public ScreenerRowBuilder screenerRowBuilder(NoYieldExplainer explainer) {
    return new ScreenerRowBuilder(explainer);
  }

  /** Loads a screener copy when called. */
  @Bean
  public ScreenerCopyLoader screenerCopyLoader(
      ScreenerSource source, ScreenerRowBuilder rowBuilder, Clock clock) {
    return new ScreenerCopyLoader(source, rowBuilder, clock);
  }

  /** Holds the execution environment's one copy; starts empty. */
  @Bean
  public ScreenerCopyHolder screenerCopyHolder(
      ScreenerCopyLoader loader, DataGenerationSource generations, Clock clock, Metrics metrics) {
    return new ScreenerCopyHolder(loader, generations, clock, metrics);
  }

  /** Reloads the copy for the scheduled warm-up event. */
  @Bean
  public ScreenerWarmUp screenerWarmUp(ScreenerCopyHolder holder) {
    return new ScreenerWarmUp(holder);
  }

  /** Lists the screener's bonds over the environment's copy. */
  @Bean
  public ListScreenerBonds listScreenerBonds(ScreenerCopyHolder holder) {
    return new ListScreenerBonds(holder);
  }

  /** Counts the screener's facets over the environment's copy. */
  @Bean
  public GetScreenerFacets getScreenerFacets(ScreenerCopyHolder holder) {
    return new GetScreenerFacets(holder);
  }

  /** Answers one bond's details over the environment's copy and a per-ISIN read. */
  @Bean
  public GetScreenerBondDetail getScreenerBondDetail(
      ScreenerCopyHolder holder, BondDetailSource source, NoYieldExplainer explainer, Clock clock) {
    return new GetScreenerBondDetail(holder, source, explainer, clock);
  }

  /** Answers a bond's position in the list over the environment's copy (decision 0025). */
  @Bean
  public GetScreenerBondPosition getScreenerBondPosition(ScreenerCopyHolder holder) {
    return new GetScreenerBondPosition(holder);
  }

  /** Answers volume series from the serving copy and a per-window read (decision 0015). */
  @Bean
  public GetScreenerVolumes getScreenerVolumes(ScreenerCopyHolder holder, VolumeSource source) {
    return new GetScreenerVolumes(holder, source);
  }

  /** Reads the screener routes' query; stateless, so one serves every request. */
  @Bean
  public ScreenerQueryParser screenerQueryParser() {
    return new ScreenerQueryParser();
  }
}
