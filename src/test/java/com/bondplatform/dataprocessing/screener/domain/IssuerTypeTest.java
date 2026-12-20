package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-SCR-14: the issuer type of each stored ownership type (LLD section 20.6). */
class IssuerTypeTest {

  @ParameterizedTest(name = "[{0}] -> {1}")
  @CsvSource({
    "PSU, GOVERNMENT_PSU",
    "psu, GOVERNMENT_PSU",
    "'  Psu ', GOVERNMENT_PSU",
    "Public Sector Undertaking (PSU), GOVERNMENT_PSU",
    "'  public  sector undertaking (psu) ', GOVERNMENT_PSU",
    "Public Sector Undertaking, NON_PSU",
    "Non Public Sector Undertaking (PSU), NON_PSU",
    "Non PSU, NON_PSU",
    "Private, NON_PSU",
    "PSU Bank, NON_PSU",
    "P S U, NON_PSU"
  })
  void mapsEachStoredValue(String ownershipType, IssuerType issuerType) {
    assertThat(IssuerType.forOwnershipType(ownershipType)).isEqualTo(issuerType);
  }

  @Test
  void isNotKnownWithoutStoredValue() {
    @Nullable String none = null;

    assertThat(IssuerType.forOwnershipType(none)).isEqualTo(IssuerType.NOT_KNOWN);
  }
}
