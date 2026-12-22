package com.bondplatform.dataprocessing.bondyield.adapter.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bondplatform.dataprocessing.bondyield.application.BondYieldInputs;
import com.bondplatform.dataprocessing.bondyield.application.BondYieldStore;
import com.bondplatform.dataprocessing.bondyield.application.ContainedCalculation;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class BondYieldConfigurationTest {

  private final BondYieldConfiguration configuration = new BondYieldConfiguration();

  @Test
  void createsEveryBeanWithoutReadingAnything() {
    BondYieldInputs inputs = mock(BondYieldInputs.class);
    BondYieldStore store = mock(BondYieldStore.class);
    Clock clock = mock(Clock.class);
    BondYieldCalculator calculator = configuration.bondYieldCalculator();
    ContainedCalculation contained = configuration.containedCalculation(calculator);

    assertThat(configuration.recordBondYields(inputs, store, contained, clock)).isNotNull();
    assertThat(configuration.recomputeBondYields(inputs, store, contained, clock)).isNotNull();
    assertThat(
            configuration.recomputeStoredYields(
                inputs,
                configuration.recomputeBondYields(inputs, store, contained, clock),
                mock(com.bondplatform.dataprocessing.publication.application.YieldMetrics.class),
                clock))
        .isNotNull();
    verifyNoInteractions(inputs, store, clock);
  }

  // U-YLD-24 (publication part): until the review is wired, the reviewer decides nothing
  @Test
  void priceBasisReviewerReviewsNothingUntilTheReviewIsWired() {
    assertThat(
            configuration
                .priceBasisReviewer()
                .reviewFor(List.of(Isin.of("INE090A08UF5")), Instant.EPOCH))
        .isEqualTo(PriceBasisCounts.none());
  }
}
