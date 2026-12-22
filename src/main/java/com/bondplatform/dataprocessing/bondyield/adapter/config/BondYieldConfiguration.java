package com.bondplatform.dataprocessing.bondyield.adapter.config;

import com.bondplatform.dataprocessing.bondyield.application.BondYieldInputs;
import com.bondplatform.dataprocessing.bondyield.application.BondYieldStore;
import com.bondplatform.dataprocessing.bondyield.application.ContainedCalculation;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeBondYields;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeStoredYields;
import com.bondplatform.dataprocessing.bondyield.application.RecordBondYields;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.publication.application.PriceBasisReviewer;
import com.bondplatform.dataprocessing.publication.application.YieldMetrics;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Creates the yield calculator and the use cases that record and recompute yields (LLD section
 * 24.1). Creating them reads nothing: no bean calls the database or the clock while the application
 * starts, so every function's context may hold them.
 */
@Configuration(proxyBeanMethods = false)
public class BondYieldConfiguration {

  /** Calculates one summary's yields; stateless, so one serves every call. */
  @Bean
  public BondYieldCalculator bondYieldCalculator() {
    return new BondYieldCalculator(new DecimalMath(), new YieldSolver());
  }

  /** Contains a calculation defect to its own bond. */
  @Bean
  public ContainedCalculation containedCalculation(BondYieldCalculator calculator) {
    return new ContainedCalculation(calculator);
  }

  /** Records the yields of a published bhavcopy. */
  @Bean
  public RecordBondYields recordBondYields(
      BondYieldInputs inputs, BondYieldStore store, ContainedCalculation calculation, Clock clock) {
    return new RecordBondYields(inputs, store, calculation, clock);
  }

  /** Recomputes one bond's yields when its NSDL inputs change. */
  @Bean
  public RecomputeBondYields recomputeBondYields(
      BondYieldInputs inputs, BondYieldStore store, ContainedCalculation calculation, Clock clock) {
    return new RecomputeBondYields(inputs, store, calculation, clock);
  }

  /** Recomputes every stored yield in batches, for the {@code yield-recompute} function. */
  @Bean
  public RecomputeStoredYields recomputeStoredYields(
      BondYieldInputs inputs, RecomputeBondYields recomputer, YieldMetrics metrics, Clock clock) {
    return new RecomputeStoredYields(inputs, recomputer, metrics, clock);
  }

  /**
   * Reviews nothing yet: the reported-trades publication's reviewer until the review is wired into
   * the write paths (LLD section 26.6, plan task D-2b2), so a reported-trades job stores its rows
   * and decides no price basis.
   */
  @Bean
  public PriceBasisReviewer priceBasisReviewer() {
    return (isins, now) -> PriceBasisCounts.none();
  }
}
