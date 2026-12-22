package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * U-SCR-35 (domain): a guarantor is named only when its nature is a company's or a government's, an
 * allow-list, so a personal or unknown-nature guarantor yields no name, nature text or details (LLD
 * section 20.12, decision 0024).
 */
class GuarantorTest {

  private static final String NAME = "RAMESH KUMAR SHARMA";
  private static final String DETAILS = "Personal guarantee of the promoter RAMESH KUMAR SHARMA";
  private static final BigDecimal PERCENT = new BigDecimal("100.00");

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          Corporate | CORPORATE
          CORPORATE | CORPORATE
          ' corporate  ' | CORPORATE
          Government | GOVERNMENT
          Goverment | GOVERNMENT
          'GOVERMENT ' | GOVERNMENT
          ' government' | GOVERNMENT
          """)
  void companiesAndGovernmentsKeepTheirNameNatureAndDetails(String nature, GuarantorKind kind) {
    Guarantor guarantor = Guarantor.of("STATE OF X", nature, "Unconditional", PERCENT);

    assertThat(guarantor)
        .isEqualTo(new Guarantor(kind, "STATE OF X", nature, PERCENT, "Unconditional"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"Personal", "PERSONAL", " personal ", "Individual", "Promoter", "", " "})
  void personalOrUnknownNatureWithholdsTheNameNatureAndDetails(String nature) {
    Guarantor guarantor = Guarantor.of(NAME, nature, DETAILS, PERCENT);

    assertThat(guarantor.name()).isNull();
    assertThat(guarantor.nature()).isNull();
    assertThat(guarantor.details()).isNull();
    assertThat(guarantor.percent()).isEqualTo(PERCENT);
    assertThat(guarantor.kind()).isIn(GuarantorKind.PERSONAL, GuarantorKind.OTHER);
  }

  @Test
  void guaranteeWithoutNatureIsAnUnnamedOther() {
    Guarantor guarantor = Guarantor.of("GOVT. OF INDIA", null, "GOVT. OF INDIA GUARANTEED", null);

    assertThat(guarantor).isEqualTo(new Guarantor(GuarantorKind.OTHER, null, null, null, null));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      nullValues = "NULL",
      textBlock =
          """
          Personal | PERSONAL
          Individual | OTHER
          NULL | OTHER
          """)
  void theKindOfAnUnnamedGuarantorStillSaysWhatItIs(@Nullable String nature, GuarantorKind kind) {
    assertThat(Guarantor.of(NAME, nature, DETAILS, PERCENT).kind()).isEqualTo(kind);
  }

  @Test
  void unnamedKindsCannotBeBuiltWithNameNatureOrDetails() {
    assertThatThrownBy(() -> new Guarantor(GuarantorKind.PERSONAL, NAME, null, PERCENT, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining(NAME);
    assertThatThrownBy(() -> new Guarantor(GuarantorKind.OTHER, null, "Personal", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Guarantor(GuarantorKind.OTHER, null, null, null, DETAILS))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theTextFormNeverCarriesNames() {
    String corporate =
        Guarantor.of("ACME LIMITED", "Corporate", "Deed of 2024", PERCENT).toString();
    String personal = Guarantor.of(NAME, "Personal", DETAILS, PERCENT).toString();

    assertThat(corporate)
        .doesNotContain("ACME")
        .doesNotContain("Deed")
        .contains("CORPORATE")
        .contains("100.00");
    assertThat(personal).doesNotContain("RAMESH").doesNotContain("promoter").contains("PERSONAL");
  }

  @Test
  void onlyCompaniesAndGovernmentsMayBeNamed() {
    assertThat(GuarantorKind.CORPORATE.isNamed()).isTrue();
    assertThat(GuarantorKind.GOVERNMENT.isNamed()).isTrue();
    assertThat(GuarantorKind.PERSONAL.isNamed()).isFalse();
    assertThat(GuarantorKind.OTHER.isNamed()).isFalse();
  }
}
