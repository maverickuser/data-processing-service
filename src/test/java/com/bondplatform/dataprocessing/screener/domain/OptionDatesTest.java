package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * U-SCR-33: the first date of an option, read from its deadline text only when the text states
 * exactly one distinct valid calendar date (LLD section 20.12, decision 0024). The texts are the
 * golden cases from the profiled NSDL files.
 */
class OptionDatesTest {

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          16.03.2027 | 2027-03-16
          12/03/2027 | 2027-03-12
          May 18, 2027 | 2027-05-18
          16 September 2028 | 2028-09-16
          March 25, 2027 and quarterly thereafter. | 2027-03-25
          9th September 2027 and any anniversary thereafter, Regulatory call, Tax call as per IM \
          | 2027-09-09
          Holder will have an one time Put option at the end of 2 years and 2 days 10th August \
          2026 from the deemed date | 2026-08-10
          ... i.e. any date on or after September 25, 2031, the Bank shall have the option, \
          | 2031-09-25
          """)
  void givesTheDateOfEveryGoldenTextThatStatesOne(String text, LocalDate expected) {
    assertThat(OptionDates.firstStated(text)).contains(expected);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "23/10/2026  23/11/2026",
        "30/08/2026  30/09/2026",
        "2027",
        "As per term sheet",
        "As set out in the DTD",
        "At the end of 36 Months",
        "Any date after the expiry of the 12  months from the deemed date of allotment",
        "66 months from allotment",
        ""
      })
  void givesNoDateForTheGoldenRefusals(String text) {
    assertThat(OptionDates.firstStated(text)).isEmpty();
  }

  @Test
  void givesNoDateWithoutText() {
    assertThat(OptionDates.firstStated(null)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "16.03.2027 or 16.03.2027",
        "16.03.2027, that is 2027-03-16 or March 16, 2027 or 16th Mar 2027",
        "16-03-2027"
      })
  void givesOneDateWhenTheTextRepeatsTheSameDate(String text) {
    assertThat(OptionDates.firstStated(text)).contains(LocalDate.parse("2027-03-16"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "31/02/2027",
        "29/02/2027",
        "2027-02-30",
        "31 April 2027",
        "April 31, 2027",
        "16.13.2027",
        "16.03.2027 or 31/02/2027"
      })
  void givesNoDateWhenAnyStatedDateIsImpossible(String text) {
    assertThat(OptionDates.firstStated(text)).isEmpty();
  }

  @Test
  void acceptsTheLeapDayOfLeapYears() {
    assertThat(OptionDates.firstStated("2028-02-29")).contains(LocalDate.parse("2028-02-29"));
    assertThat(OptionDates.firstStated("29/02/2028")).contains(LocalDate.parse("2028-02-29"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"07-AUG-24", "16.03.27", "May 18, 27", "Aug 2027", "16.03/2027"})
  void givesNoDateForTwoDigitYearsYearsAloneOrMixedSeparators(String text) {
    assertThat(OptionDates.firstStated(text)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          jan 5, 2027 | 2027-01-05
          5 FEB 2027 | 2027-02-05
          Mar 1st 2027 | 2027-03-01
          2nd apr 2027 | 2027-04-02
          MAY 3rd, 2027 | 2027-05-03
          4 Jun, 2027 | 2027-06-04
          JULY 4 2027 | 2027-07-04
          Aug 7, 2027 | 2027-08-07
          sep 8 2027 | 2027-09-08
          8 OCTOBER 2027 | 2027-10-08
          Nov 30, 2027 | 2027-11-30
          31st dEcEmBeR 2027 | 2027-12-31
          january 1, 2028 | 2028-01-01
          February 2, 2028 | 2028-02-02
          on April 3, 2028 | 2028-04-03
          16 June 2028 | 2028-06-16
          August 16, 2028 | 2028-08-16
          9 Nov 2028 | 2028-11-09
          """)
  void readsEveryMonthNameAndAbbreviationInAnyCase(String text, LocalDate expected) {
    assertThat(OptionDates.firstStated(text)).contains(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"Sept 8 2027", "Mayor 5 2027", "8 Septem 2027", "16 Mo 2027"})
  void readsNoOtherWordAsMonth(String text) {
    assertThat(OptionDates.firstStated(text)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"116.03.2027", "16.03.20271", "12027-03-16", "2027-03-165"})
  void readsNoDateInsideLongerNumbers(String text) {
    assertThat(OptionDates.firstStated(text)).isEmpty();
  }
}
