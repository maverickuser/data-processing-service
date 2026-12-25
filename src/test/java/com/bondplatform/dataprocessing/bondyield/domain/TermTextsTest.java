package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** U-YLD-60: frequency and rate parsing (LLD section 28.1). */
class TermTextsTest {

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "MONTHLY|12",
        "Twelve times a year|12",
        "1st of every month|12",
        "EACH MONTH|12",
        "QUARTERLY|4",
        "ON QUARTER BASIS|4",
        "Four times a year|4",
        "QUARTERLY 16TH NOV AND 16TH FEB EVERY YEAR|4",
        "HALF YEARLY|2",
        "HALF-YEARLY|2",
        "HALFYEARLY|2",
        "SEMI ANNUAL|2",
        "SEMI-ANNUALLY|2",
        "SEMIANNUAL|2",
        "SEMIANNUALLY|2",
        "Twice a year|2",
        "ANNUAL|1",
        "annually|1",
        "Once a year|1",
        "1ST APRIL EVERY YEAR|1",
        "1ST DECEMBER EACH YEAR|1",
        "ANNUAL 15 OCT EVERY YEAR|1",
      })
  void readsEachClass(String text, int perYear) {
    assertThat(TermTexts.frequency(text)).hasValue(perYear);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "Thrice a year",
        "QUARTERLY THRICE",
        "On Maturity",
        "MONTHLY OR QUARTERLY",
        "HALF YEARLY AND ANNUALLY",
        "BIANNUALLY",
        "BI-ANNUAL",
        "Bi - Annually",
        "BI ANNUAL",
        "BI-MONTHLY",
        "BIMONTHLY",
        "BI-QUARTERLY",
        "PAYABLE ANNUALY",
      })
  void leavesAnythingElseIncomplete(String text) {
    assertThat(TermTexts.frequency(text)).isEmpty();
  }

  @Test
  void readsNothingOfTextsOver500Characters() {
    String longest = "MONTHLY" + " ".repeat(493);
    assertThat(TermTexts.frequency(longest)).hasValue(12);
    assertThat(TermTexts.frequency(longest + " ")).isEmpty();
    assertThat(TermTexts.rates("8" + " ".repeat(499))).hasSize(1);
    assertThat(TermTexts.rates("8" + " ".repeat(500))).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "8.88% (REFER REMARKS)|8.88",
        "p.a.8.5|8.5",
        ".5%|0.5",
        "8.0 and 8%|8",
        "(7.04/7.54)%|7.04 7.54",
        "8.1% (cat I & II and 0.2% additn int for cat III)|0.2 8.1",
        "49.99 or 50|49.99",
        "0%|-",
        "NA|-",
      })
  void readsTheDistinctRatesAbove0AndBelow50(String text, String expected) {
    assertThat(spaced(text)).isEqualTo(expected);
  }

  /** Every distinct frequency text of the archived NSDL files. */
  @Test
  void readsEveryArchivedFrequencyText() {
    List<String[]> rows = fixture("frequency-texts.tsv");
    assertThat(rows).hasSize(125);
    for (String[] row : rows) {
      var read = TermTexts.frequency(row[1]);
      assertThat(read.isPresent() ? Integer.toString(read.getAsInt()) : "-")
          .as(row[1])
          .isEqualTo(row[0]);
    }
  }

  /** Every distinct rate text of the archived NSDL files. */
  @Test
  void readsEveryArchivedRateText() {
    List<String[]> rows = fixture("rate-texts.tsv");
    assertThat(rows).hasSize(230);
    for (String[] row : rows) {
      assertThat(spaced(row[1])).as(row[1]).isEqualTo(row[0]);
    }
  }

  /** The rates, ascending, without trailing zeros. */
  private static String spaced(String text) {
    String rates =
        TermTexts.rates(text).stream()
            .map(rate -> rate.stripTrailingZeros().toPlainString())
            .collect(Collectors.joining(" "));
    return rates.isEmpty() ? "-" : rates;
  }

  private static List<String[]> fixture(String name) {
    String path = "/fixtures/schedule-repair/" + name;
    try (InputStream stream =
            Objects.requireNonNull(TermTextsTest.class.getResourceAsStream(path));
        BufferedReader reader =
            new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      return reader.lines().map(line -> line.split("\t", 2)).toList();
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }
}
