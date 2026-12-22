package com.bondplatform.dataprocessing.publication.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts.Decision;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PriceBasisCountsTest {

  @Test
  void logFieldsSumTheDecisionsPerBasisAndPerSource() {
    PriceBasisCounts counts =
        new PriceBasisCounts(
            Map.of(
                new Decision("CLEAN", "SOURCE"), 2,
                new Decision("CLEAN", "DEFAULT"), 3,
                new Decision("DIRTY", "INFERRED"), 1,
                new Decision("ACCRETED", "INFERRED"), 4),
            Map.of("NEW", 5, "UNCHANGED", 2, "SOURCE_CHANGED", 1, "BASIS_CHANGED", 2),
            7);

    assertThat(counts.logFields())
        .isEqualTo(
            "basisClean=5, basisDirty=1, basisAccreted=4, sourceReported=2, sourceInferred=5,"
                + " sourceDefault=3, basisNew=5, basisSourceChanged=1, basisChanged=2,"
                + " basisRecomputedSummaries=7");
  }

  @Test
  void noneLogsZeroes() {
    assertThat(PriceBasisCounts.none().logFields())
        .isEqualTo(
            "basisClean=0, basisDirty=0, basisAccreted=0, sourceReported=0, sourceInferred=0,"
                + " sourceDefault=0, basisNew=0, basisSourceChanged=0, basisChanged=0,"
                + " basisRecomputedSummaries=0");
  }

  @Test
  void onlyThePairsTheDecisionCanGiveAreAllowed() {
    assertThat(new Decision("DIRTY", "SOURCE").basis()).isEqualTo("DIRTY");
    assertThatIllegalArgumentException().isThrownBy(() -> new Decision("DIRTY", "DEFAULT"));
    assertThatIllegalArgumentException().isThrownBy(() -> new Decision("ACCRETED", "SOURCE"));
    assertThatIllegalArgumentException().isThrownBy(() -> new Decision("CLEAN", "GUESSED"));
    assertThatIllegalArgumentException().isThrownBy(() -> new Decision("MIXED", "SOURCE"));
  }

  @Test
  void rejectsUnknownChangesAndCountsOutOfRange() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new PriceBasisCounts(Map.of(), Map.of("DROPPED", 1), 0));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> new PriceBasisCounts(Map.of(new Decision("CLEAN", "SOURCE"), 0), Map.of(), 0));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new PriceBasisCounts(Map.of(), Map.of("NEW", 0), 0));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new PriceBasisCounts(Map.of(), Map.of(), -1));
  }
}
