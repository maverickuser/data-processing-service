package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test case U-YLD-19, the decision part (LLD sections 26.4 and 26.5): only the basis and source
 * pairs of section 26.4 and the values migration V17 stores are accepted, the provisional default
 * is {@code CLEAN}, {@code DEFAULT}, and the three comparisons compare what they name.
 */
class PriceBasisDecisionTest {

  private static PriceBasisDecision decision(
      PriceBasis basis,
      PriceBasisSource source,
      int clean,
      int points,
      @Nullable String slope,
      @Nullable String error) {
    return new PriceBasisDecision(
        basis,
        source,
        LocalDate.parse("2026-12-17"),
        clean,
        0,
        points,
        slope == null ? null : new BigDecimal(slope),
        error == null ? null : new BigDecimal(error));
  }

  @ParameterizedTest
  @CsvSource({
    "CLEAN, SOURCE, true",
    "CLEAN, INFERRED, true",
    "CLEAN, DEFAULT, true",
    "DIRTY, SOURCE, true",
    "DIRTY, INFERRED, true",
    "DIRTY, DEFAULT, false",
    "ACCRETED, INFERRED, true",
    "ACCRETED, SOURCE, false",
    "ACCRETED, DEFAULT, false"
  })
  void onlyThePairsOfTheRuleAreAccepted(
      PriceBasis basis, PriceBasisSource source, boolean accepted) {
    if (accepted) {
      assertThat(decision(basis, source, 0, 0, null, null).basis()).isEqualTo(basis);
    } else {
      assertThatThrownBy(() -> decision(basis, source, 0, 0, null, null))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void countsSlopeAndErrorFollowTheStoredColumns() {
    assertThat(decision(PriceBasis.DIRTY, PriceBasisSource.INFERRED, 0, 12, "1.0123", "0.0500"))
        .isNotNull();
    assertThatThrownBy(() -> decision(PriceBasis.CLEAN, PriceBasisSource.SOURCE, -1, 0, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> decision(PriceBasis.CLEAN, PriceBasisSource.INFERRED, 0, -1, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> decision(PriceBasis.CLEAN, PriceBasisSource.INFERRED, 0, 8, "0.12345", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> decision(PriceBasis.CLEAN, PriceBasisSource.INFERRED, 0, 8, "0.1", "-0.1"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> decision(PriceBasis.CLEAN, PriceBasisSource.INFERRED, 0, 8, "0.1", "0.12345"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new PriceBasisDecision(
                    PriceBasis.CLEAN, PriceBasisSource.SOURCE, null, 0, -1, 0, null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theProvisionalDefaultIsCleanWithoutEvidence() {
    PriceBasisDecision fallback = PriceBasisDecision.cleanDefault();

    assertThat(fallback.basis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(fallback.source()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(fallback.evidenceThrough()).isNull();
    assertThat(fallback.inferredPoints()).isZero();
  }

  @Test
  void comparisonsCompareBasisSourceAndEvidenceSeparately() {
    PriceBasisDecision one =
        decision(PriceBasis.CLEAN, PriceBasisSource.INFERRED, 0, 8, "0.0700", "0.1100");
    PriceBasisDecision sameByValue =
        decision(PriceBasis.CLEAN, PriceBasisSource.INFERRED, 0, 8, "0.07", "0.11");
    PriceBasisDecision otherSource =
        decision(PriceBasis.CLEAN, PriceBasisSource.SOURCE, 3, 8, "0.0700", "0.1100");
    PriceBasisDecision otherBasis =
        decision(PriceBasis.DIRTY, PriceBasisSource.INFERRED, 0, 8, "1.0100", "0.0500");

    assertThat(one.evidenceEquals(sameByValue)).isTrue();
    assertThat(one.basisEquals(otherSource)).isTrue();
    assertThat(one.sourceEquals(otherSource)).isFalse();
    assertThat(one.evidenceEquals(otherSource)).isFalse();
    assertThat(one.basisEquals(otherBasis)).isFalse();
    assertThat(one.sourceEquals(otherBasis)).isTrue();
    assertThat(one.evidenceEquals(otherBasis)).isFalse();
    assertThat(one.evidenceEquals(PriceBasisDecision.cleanDefault())).isFalse();
    assertThat(
            one.evidenceEquals(
                decision(PriceBasis.CLEAN, PriceBasisSource.INFERRED, 0, 8, null, "0.1100")))
        .isFalse();
    assertThat(
            decision(PriceBasis.CLEAN, PriceBasisSource.INFERRED, 0, 8, null, null)
                .evidenceEquals(
                    decision(PriceBasis.CLEAN, PriceBasisSource.INFERRED, 0, 8, null, null)))
        .isTrue();
    PriceBasisDecision dirtyDays =
        new PriceBasisDecision(
            PriceBasis.CLEAN,
            PriceBasisSource.INFERRED,
            LocalDate.parse("2026-12-17"),
            0,
            1,
            8,
            new BigDecimal("0.0700"),
            new BigDecimal("0.1100"));
    assertThat(one.evidenceEquals(dirtyDays)).isFalse();
  }
}
