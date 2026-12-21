package com.bondplatform.dataprocessing.publication.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class YieldCountsTest {

  @Test
  void countsEachOutcomeAndTheTotal() {
    YieldCounts counts = YieldCounts.of(List.of("AVAILABLE", "NO_PRICE", "AVAILABLE"));

    assertThat(counts.count("AVAILABLE")).isEqualTo(2);
    assertThat(counts.count("MATURED")).isZero();
    assertThat(counts.total()).isEqualTo(3);
  }

  @Test
  void noneIsEmpty() {
    assertThat(YieldCounts.none().total()).isZero();
  }

  @Test
  void logFieldsNameEveryOutcomeInCamelCase() {
    assertThat(YieldCounts.of(List.of("MISSING_FUTURE_AMOUNTS")).logFields())
        .isEqualTo(
            "available=0, outOfRange=0, noPrice=0, matured=0, noCashFlows=0,"
                + " missingFutureAmounts=1, inconsistentSchedule=0, notConverged=0,"
                + " calculationError=0");
  }

  @Test
  void countBelowOneIsRefused() {
    assertThatThrownBy(() -> new YieldCounts(Map.of("AVAILABLE", 0)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
