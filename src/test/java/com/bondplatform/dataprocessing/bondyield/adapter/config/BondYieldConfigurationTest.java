package com.bondplatform.dataprocessing.bondyield.adapter.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bondplatform.dataprocessing.bondyield.adapter.persistence.JdbcBondPriceBases;
import com.bondplatform.dataprocessing.bondyield.application.BondPriceBases;
import com.bondplatform.dataprocessing.bondyield.application.BondYieldInputs;
import com.bondplatform.dataprocessing.bondyield.application.BondYieldStore;
import com.bondplatform.dataprocessing.bondyield.application.ContainedCalculation;
import com.bondplatform.dataprocessing.bondyield.application.DataGenerationMarker;
import com.bondplatform.dataprocessing.bondyield.application.ReviewPriceBases;
import com.bondplatform.dataprocessing.bondyield.application.ReviewReportedTradeBases;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.publication.application.YieldMetrics;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;

class BondYieldConfigurationTest {

  private final BondYieldConfiguration configuration = new BondYieldConfiguration();

  // U-YLD-24: the review is a bean and every write path, the reported trades' included, uses it
  @Test
  void createsEveryBeanWithoutReadingAnything() {
    BondYieldInputs inputs = mock(BondYieldInputs.class);
    BondYieldStore store = mock(BondYieldStore.class);
    NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
    Clock clock = mock(Clock.class);
    BondYieldCalculator calculator = configuration.bondYieldCalculator();
    ContainedCalculation contained = configuration.containedCalculation(calculator);
    BondPriceBases bases = configuration.bondPriceBases(jdbc);
    ReviewPriceBases review =
        configuration.reviewPriceBases(
            inputs, bases, store, contained, configuration.priceBasisDecider(calculator));

    assertThat(bases).isInstanceOf(JdbcBondPriceBases.class);
    assertThat(configuration.recordBondYields(inputs, store, contained, review, clock)).isNotNull();
    assertThat(
            configuration.recomputeStoredYields(
                inputs,
                configuration.recomputeBondYields(inputs, store, contained, review, clock),
                mock(DataGenerationMarker.class),
                mock(YieldMetrics.class),
                clock))
        .isNotNull();
    assertThat(configuration.priceBasisReviewer(inputs, review, clock))
        .isInstanceOf(ReviewReportedTradeBases.class);
    verifyNoInteractions(inputs, store, jdbc, clock);
  }
}
