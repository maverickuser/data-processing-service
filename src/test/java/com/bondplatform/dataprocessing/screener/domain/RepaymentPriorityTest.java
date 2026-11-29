package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-SCR-14: the repayment priority of each stored seniority (LLD section 20.6). */
class RepaymentPriorityTest {

  @ParameterizedTest(name = "[{0}] -> {1}")
  @CsvSource(
      nullValues = "-",
      value = {
        "Senior, SENIOR",
        "' senior secured ', SENIOR",
        "SENIOR UNSECURED, SENIOR",
        "Subordinate Tier 1, SUBORDINATED",
        "Subordinated, SUBORDINATED",
        "  subordinate tier 2, SUBORDINATED",
        "Subordinat, SUBORDINATED",
        "Subordinal, NOT_KNOWN",
        "Junior, NOT_KNOWN",
        "Not Senior, NOT_KNOWN",
        "Perpetual, NOT_KNOWN",
        "-, NOT_KNOWN"
      })
  void mapsEachStoredValue(@Nullable String seniorityRepayment, RepaymentPriority priority) {
    assertThat(RepaymentPriority.forSeniorityRepayment(seniorityRepayment)).isEqualTo(priority);
  }
}
