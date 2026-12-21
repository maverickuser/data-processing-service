package com.bondplatform.dataprocessing.publication.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class YieldWriteTest {

  @Test
  void noneWroteNothing() {
    assertThat(YieldWrite.NONE.counts().total()).isZero();
    assertThat(YieldWrite.NONE.durationMillis()).isZero();
  }

  @Test
  void durationIsNeverNegative() {
    assertThatThrownBy(() -> new YieldWrite(YieldCounts.none(), -1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
