package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * U-SCR-34: whether an option is on record, and whether its first date has passed (LLD section
 * 20.12, decision 0024, owner answers of 2026-12-21).
 */
class OptionTermsTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-12-21");

  @Test
  void anOptionWhoseOnlyDatesAreNotApplicableIsNotOnRecord() {
    // The eight profiled put options of one issuer (INE658F...)
    assertThat(OptionTerms.of("NA;NA;NA;As per Term Sheet", "NA", "NA", null, AS_OF)).isNull();
  }

  @Test
  void meaningfulDeadlineAlonePutsTheOptionOnRecord() {
    OptionTerms terms = OptionTerms.of(null, "As per term sheet", "NA", null, AS_OF);

    assertThat(terms).isEqualTo(new OptionTerms(null, null, null, "As per term sheet", "NA", null));
  }

  @Test
  void meaningfulNoticeAlonePutsTheOptionOnRecord() {
    OptionTerms terms = OptionTerms.of("NA", "NA", "30 days", null, AS_OF);

    assertThat(terms).isEqualTo(new OptionTerms(null, null, "NA", "NA", "30 days", null));
  }

  @Test
  void dateInTheFirstThreePiecesOfTheDatesTextPutsTheOptionOnRecord() {
    assertThat(OptionTerms.of("NA;NA;16.03.2027", "NA", "NA", null, AS_OF)).isNotNull();
    assertThat(OptionTerms.of("16.03.2027", "NA", "NA", null, AS_OF)).isNotNull();
  }

  @Test
  void remarkAfterTheThirdPieceDoesNotPutTheOptionOnRecord() {
    assertThat(OptionTerms.of("NA;NA;NA;Call on 16.03.2027", "NA", "NA", null, AS_OF)).isNull();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "NA;NA",
        "NA;NA;NA",
        ";;",
        " n.a. ; N.A ; nil ",
        "NOT APPLICABLE;-;na",
        "na;NA;;Premium"
      })
  void notApplicableDatePiecesAloneAreNotOnRecord(String dates) {
    assertThat(OptionTerms.of(dates, "NA", "NA", null, AS_OF)).isNull();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "NA",
        "na",
        "N.A.",
        "n.a",
        "-",
        " - ",
        "Nil",
        "NIL",
        "Not Applicable",
        "not applicable",
        "  ",
        ""
      })
  void notApplicableTextIsNotMeaningfulAnywhere(String text) {
    assertThat(OptionTerms.of(text, text, text, null, AS_OF)).isNull();
    assertThat(OptionTerms.of(null, null, null, null, AS_OF)).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"NA;NA", "N/A", "Not applicable as per IM", "0"})
  void anyOtherDeadlineTextIsMeaningful(String deadline) {
    assertThat(OptionTerms.of(null, deadline, null, null, AS_OF)).isNotNull();
  }

  @Test
  void priceBasisAloneIsNotOnRecord() {
    assertThat(OptionTerms.of(null, null, null, "Premium", AS_OF)).isNull();
    assertThat(OptionTerms.of("NA", "NA", "NA", "Premium", AS_OF)).isNull();
  }

  @Test
  void anOptionOnRecordKeepsItsFourTextsAsStored() {
    OptionTerms terms = OptionTerms.of(" 16.03.2027;NA ", " 16.03.2027 ", "Nil", "Par", AS_OF);

    assertThat(terms)
        .isEqualTo(
            new OptionTerms(
                LocalDate.parse("2027-03-16"),
                false,
                " 16.03.2027;NA ",
                " 16.03.2027 ",
                "Nil",
                "Par"));
  }

  @Test
  void theFirstDateIsReadFromTheDeadlineOnlyNeverFromTheDatesOrNotice() {
    OptionTerms terms =
        OptionTerms.of(
            "66 MONTHS FROM DATE OF ALLOTMENT. EX AUG 07, 2024",
            "66 months from allotment",
            "Notice by 16.03.2027",
            null,
            AS_OF);

    assertThat(terms)
        .isEqualTo(
            new OptionTerms(
                null,
                null,
                "66 MONTHS FROM DATE OF ALLOTMENT. EX AUG 07, 2024",
                "66 months from allotment",
                "Notice by 16.03.2027",
                null));
  }

  @Test
  void firstDateBeforeTheAsOfDateHasPassed() {
    // INE918K07PJ0's put, as of 2026-12-21
    OptionTerms put =
        OptionTerms.of(
            "NA",
            "Holder will have an one time Put option at the end of 2 years and 2 days 10th August"
                + " 2026",
            "NA",
            null,
            AS_OF);

    assertThat(put)
        .extracting(OptionTerms::firstDate, OptionTerms::firstDatePassed)
        .containsExactly(LocalDate.parse("2026-08-10"), true);
  }

  @Test
  void firstDateTheDayBeforeTheAsOfDateHasPassed() {
    assertThat(passed("20/12/2026")).isTrue();
  }

  @Test
  void firstDateOnOrAfterTheAsOfDateHasNotPassed() {
    assertThat(passed("21/12/2026")).isFalse();
    assertThat(passed("22/12/2026")).isFalse();
  }

  @Test
  void theFirstDateAndItsFlagAreKnownTogetherOrNotAtAll() {
    LocalDate date = LocalDate.parse("2027-03-16");
    assertThatThrownBy(() -> new OptionTerms(date, null, null, null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new OptionTerms(null, true, null, null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static @Nullable Boolean passed(String deadline) {
    OptionTerms terms = OptionTerms.of(null, deadline, null, null, AS_OF);
    assertThat(terms).isNotNull();
    return terms == null ? null : terms.firstDatePassed();
  }
}
