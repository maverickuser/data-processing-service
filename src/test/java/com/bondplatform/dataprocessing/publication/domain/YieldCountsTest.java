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
                + " calculationError=0, tooCloseToMaturity=0, priceBasisUnknown=0,"
                + " partialAsFinal=0, scaledAmounts=0,"
                + " lowRedemptionTotal=0, scheduleRepaired=0, scheduleMismatch=0, "
                + "unitRedemptions=0, principalDerived=0");
  }

  // U-YLD-13 (decision 0032)
  @Test
  void tooCloseToMaturityIsCountedAfterCalculationError() {
    assertThat(YieldCounts.of(List.of("TOO_CLOSE_TO_MATURITY")).logFields())
        .contains("available=0, outOfRange=0,")
        .contains(
            "calculationError=0, tooCloseToMaturity=1, priceBasisUnknown=0, partialAsFinal=0");
  }

  @Test
  void countBelowOneIsRefused() {
    assertThatThrownBy(() -> new YieldCounts(Map.of("AVAILABLE", 0)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  // U-YLD-31 and U-YLD-34 (decision 0031): the three rule counts

  @Test
  void theRuleCountsAreAddedAndLoggedAfterCalculationErrorButNeverAsOutcomes() {
    YieldCounts one =
        YieldCounts.of(List.of("AVAILABLE", "MISSING_FUTURE_AMOUNTS")).withRules(1, 0, 1);
    YieldCounts other = YieldCounts.of(List.of("AVAILABLE")).withRules(0, 1, 0);
    YieldCounts sum = one.plus(other);

    assertThat(sum.partialAsFinal()).isEqualTo(1);
    assertThat(sum.scaledAmounts()).isEqualTo(1);
    assertThat(sum.lowRedemptionTotal()).isEqualTo(1);
    assertThat(sum.total()).isEqualTo(3);
    assertThat(sum.byOutcome()).containsOnlyKeys("AVAILABLE", "MISSING_FUTURE_AMOUNTS");
    assertThat(sum.withBasis(PriceBasisCounts.none()).partialAsFinal()).isEqualTo(1);
    assertThat(sum.logFields())
        .endsWith(
            "calculationError=0, tooCloseToMaturity=0, priceBasisUnknown=0,"
                + " partialAsFinal=1, scaledAmounts=1,"
                + " lowRedemptionTotal=1, scheduleRepaired=0, scheduleMismatch=0, "
                + "unitRedemptions=0, principalDerived=0");
    assertThat(YieldCounts.none().partialAsFinal()).isZero();
    assertThat(YieldCounts.none().scaledAmounts()).isZero();
    assertThat(YieldCounts.none().lowRedemptionTotal()).isZero();
    assertThatThrownBy(() -> YieldCounts.none().withRules(-1, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
