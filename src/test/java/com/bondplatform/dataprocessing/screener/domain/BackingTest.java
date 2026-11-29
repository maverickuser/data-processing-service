package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-SCR-14: the backing of each stored collateral status (LLD section 20.6). */
class BackingTest {

  @ParameterizedTest(name = "[{0}] -> {1}")
  @CsvSource(
      nullValues = "-",
      value = {
        "Secured, SECURED",
        "SECURED, SECURED",
        "' secured ', SECURED",
        "Unsecured, UNSECURED",
        "uNsEcUrEd, UNSECURED",
        "Partly Secured, NOT_KNOWN",
        "Secured by property, NOT_KNOWN",
        "Yes, NOT_KNOWN",
        "-, NOT_KNOWN"
      })
  void mapsEachStoredValue(@Nullable String collateralStatus, Backing backing) {
    assertThat(Backing.forCollateralStatus(collateralStatus)).isEqualTo(backing);
  }
}
