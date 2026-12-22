package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Test case U-ARCH-02 (LLD section 26.5): the price basis enums and their values. */
class PriceBasisTest {

  @Test
  void theBasesAreCleanDirtyAndAccreted() {
    assertThat(PriceBasis.values())
        .containsExactly(PriceBasis.CLEAN, PriceBasis.DIRTY, PriceBasis.ACCRETED);
  }

  @Test
  void theSourcesAreSourceInferredAndDefault() {
    assertThat(PriceBasisSource.values())
        .containsExactly(
            PriceBasisSource.SOURCE, PriceBasisSource.INFERRED, PriceBasisSource.DEFAULT);
  }
}
