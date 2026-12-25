package com.bondplatform.dataprocessing.bondyield.adapter.config;

import com.bondplatform.dataprocessing.bondyield.adapter.persistence.JdbcBondPriceBases;
import com.bondplatform.dataprocessing.bondyield.application.BondPriceBases;
import com.bondplatform.dataprocessing.bondyield.application.BondYieldInputs;
import com.bondplatform.dataprocessing.bondyield.application.BondYieldStore;
import com.bondplatform.dataprocessing.bondyield.application.ContainedCalculation;
import com.bondplatform.dataprocessing.bondyield.application.DataGenerationMarker;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeBondYields;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeStoredYields;
import com.bondplatform.dataprocessing.bondyield.application.RecordBondYields;
import com.bondplatform.dataprocessing.bondyield.application.ReviewPriceBases;
import com.bondplatform.dataprocessing.bondyield.application.ReviewReportedTradeBases;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.NoYieldRules;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.publication.application.PriceBasisReviewer;
import com.bondplatform.dataprocessing.publication.application.YieldMetrics;
import com.bondplatform.dataprocessing.screener.domain.NoYieldExplainer;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;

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

  /**
   * Words why a bond has no yield, for the screener's rows and details.
   *
   * @return the rules of LLD section 29
   */
  @Bean
  public NoYieldExplainer noYieldExplainer() {
    return new NoYieldRules();
  }

  /** Contains a calculation defect to its own bond. */
  @Bean
  public ContainedCalculation containedCalculation(BondYieldCalculator calculator) {
    return new ContainedCalculation(calculator);
  }

  /** Decides a bond's price basis; stateless, so one serves every call (LLD section 26.4). */
  @Bean
  public PriceBasisDecider priceBasisDecider(BondYieldCalculator calculator) {
    return new PriceBasisDecider(calculator);
  }

  /** Stores the price basis decisions and relabels records (LLD section 26.6). */
  @Bean
  public BondPriceBases bondPriceBases(NamedParameterJdbcOperations jdbc) {
    return new JdbcBondPriceBases(jdbc);
  }

  /** Reviews the price basis of the bonds every write path changes (LLD section 26.6). */
  @Bean
  public ReviewPriceBases reviewPriceBases(
      BondYieldInputs inputs,
      BondPriceBases bases,
      BondYieldStore store,
      ContainedCalculation calculation,
      PriceBasisDecider decider) {
    return new ReviewPriceBases(inputs, bases, store, calculation, decider);
  }

  /** Records the yields of a published bhavcopy. */
  @Bean
  public RecordBondYields recordBondYields(
      BondYieldInputs inputs,
      BondYieldStore store,
      ContainedCalculation calculation,
      ReviewPriceBases review,
      Clock clock) {
    return new RecordBondYields(inputs, store, calculation, review, clock);
  }

  /** Recomputes one bond's yields when its NSDL inputs change. */
  @Bean
  public RecomputeBondYields recomputeBondYields(
      BondYieldInputs inputs,
      BondYieldStore store,
      ContainedCalculation calculation,
      ReviewPriceBases review,
      Clock clock) {
    return new RecomputeBondYields(inputs, store, calculation, review, clock);
  }

  /** Recomputes every stored yield in batches, for the {@code yield-recompute} function. */
  @Bean
  public RecomputeStoredYields recomputeStoredYields(
      BondYieldInputs inputs,
      RecomputeBondYields recomputer,
      DataGenerationMarker marker,
      YieldMetrics metrics,
      Clock clock) {
    return new RecomputeStoredYields(inputs, recomputer, marker, metrics, clock);
  }

  /** Reviews the price basis of a reported-trades file's bonds (LLD section 26.6). */
  @Bean
  public PriceBasisReviewer priceBasisReviewer(
      BondYieldInputs inputs, ReviewPriceBases review, Clock clock) {
    return new ReviewReportedTradeBases(inputs, review, clock);
  }
}
