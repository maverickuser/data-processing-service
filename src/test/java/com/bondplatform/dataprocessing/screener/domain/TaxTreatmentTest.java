package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Test case U-SCR-36: the tax treatment of a stored {@code tax_free} text (LLD section 20.6). */
class TaxTreatmentTest {

  @ParameterizedTest
  @CsvSource({
    "Yes,TAX_FREE",
    "' yes ',TAX_FREE",
    "YES,TAX_FREE",
    "No,TAXABLE",
    "' no',TAXABLE",
    "nO,TAXABLE",
    "Y,NOT_KNOWN",
    "True,NOT_KNOWN",
    "Not Applicable,NOT_KNOWN"
  })
  void readsYesAndNoIgnoringCaseAndSurroundingSpace(String text, TaxTreatment expected) {
    assertThat(TaxTreatment.ofTaxFree(text)).isEqualTo(expected);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "   ", "-", "N.A."})
  void anyOtherTextOrNoneIsNotKnown(@Nullable String text) {
    assertThat(TaxTreatment.ofTaxFree(text)).isEqualTo(TaxTreatment.NOT_KNOWN);
  }

  @org.junit.jupiter.api.Test
  void constantsFollowTheWireAllowList() {
    assertThat(TaxTreatment.values())
        .containsExactly(TaxTreatment.TAX_FREE, TaxTreatment.TAXABLE, TaxTreatment.NOT_KNOWN);
  }
}
