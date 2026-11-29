package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Test case U-SCR-12: the notch, grade and rank of a rating's text (LLD section 20.6). */
class NotchTest {

  @ParameterizedTest(name = "{0} -> {1}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          # Single-rating rows of the LLD 20.6 table
          AAA                               | AAA
          CRISIL AAA/Stable                 | AAA
          [ICRA]AAA(Stable)                 | AAA
          IND AA+                           | AA+
          AA+(CE)                           | AA+
          Provisional CARE AA+ (CE)         | AA+
          CARE A-; Stable                   | A-
          BWR BBB                           | BBB
          CARE BB+; ISSUER NOT COOPERATING  | BB+
          IND C                             | C
          CARE D                            | D
          IND D (ISSUER NOT COOPERATING)    | D
          # Ratings of the multi-agency rows of the same table
          ICRA A                            | A
          ICRA D                            | D
          ICRA A+                           | A+
          India Ratings AA                  | AA
          ACUITE BBB+                       | BBB+
          # Lower case, structured obligations, provisional ratings
          crisil aa-/stable                 | AA-
          care a+ (cwd)                     | A+
          CARE A+(SO)                       | A+
          ICRA BBB- (SO)                    | BBB-
          Provisional ICRA BB               | BB
          # Every remaining notch, and token boundaries
          BB-                               | BB-
          IND B+                            | B+
          CARE B                            | B
          B-/Negative                       | B-
          AA BBB                            | AA
          A1+ AA                            | AA
          AAAA AA                           | AA
          [ICRA (old)]A                     | A
          (outer (inner) text) BBB          | BBB
          AA (CE                            | AA
          A,B                               | A
          # A removed segment leaves a space (review finding R3)
          A(CE)A                            | A
          AA()+                             | AA
          AA(CE)+                           | AA
          NA AA                             | AA
          # A split N/A or N.A. token reads as NA (review round 2)
          n/a; AA-                          | AA-
          N/A AA                            | AA
          N. A. AA                          | AA
          IN/A                              | A
          # A closing bracket matching no open one stays, and no segment spans it
          [X) AA(CE)                        | AA
          ( [ ) ] AA                        | AA
          (A]B) BBB                         | A
          [(AA]                             | AA
          """)
  void readsTheNotchOfEachRatingText(String text, String label) {
    assertThat(Notch.read(text)).map(Notch::label).contains(label);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "WITHDRAWN",
        "Withdrawn",
        "CARE AA (Withdrawn)",
        "CRISIL AA (Suspended)",
        "suspended A",
        "CARE A1+",
        "ICRA A1",
        "AAAA",
        "A++",
        "BBB+-",
        "1AA",
        "AA1",
        "ÉAA",
        "[AA+]",
        "(CE) [ICRA]",
        "Not rated",
        "   ",
        "N/A",
        "n/a",
        "N.A",
        "N. A.",
        "NA",
        "NR",
        "Not Rated",
        "NOT  RATED.",
        "N/A (Stable)",
        "[ICRA] N.A.",
        "NR (AA)",
        "CRISIL N/A",
        "IND N.A.",
        "N / A",
        "ICRA N . A",
        "N/A+",
        "CRISIL N/A+",
        "N.A.-"
      })
  void readsNoNotchFromWithdrawnSuspendedShortTermOrUnrecognisedText(String text) {
    assertThat(Notch.read(text)).isEmpty();
  }

  static Stream<Arguments> textsWithDashPlusOrMarkVariants() {
    return Stream.of(
        Arguments.of("A\u2013", "A-"), // en dash
        Arguments.of("A\u2010", "A-"), // hyphen
        Arguments.of("A\u2011", "A-"), // non-breaking hyphen
        Arguments.of("A\u2012", "A-"), // figure dash
        Arguments.of("A\u2015", "A"), // horizontal bar bounds a token
        Arguments.of("A\u2014", "A"), // em dash bounds a token
        Arguments.of("AA\u2014Stable", "AA"), // em dash bounds a token
        Arguments.of("AA\u2212", "AA-"), // minus sign
        Arguments.of("BBB\uFF0D", "BBB-"), // fullwidth hyphen-minus
        Arguments.of("BB\uFE63", "BB-"), // small hyphen-minus
        Arguments.of("AA\uFF0B", "AA+"), // fullwidth plus
        Arguments.of("CRISIL\u00A0AA+", "AA+"), // no-break space
        Arguments.of("Cre\u0301dit AA", "AA"), // decomposed e-acute
        Arguments.of("A\uFE62 (CE)", "A+"), // small plus
        Arguments.of("A\u0301 BBB", "BBB"), // A and combining acute: NFC makes one letter
        Arguments.of("AA\u0332 BB", "BB")); // combining low line stays in its token
  }

  @ParameterizedTest
  @MethodSource("textsWithDashPlusOrMarkVariants")
  void readsDashAndPlusVariantsAsPlainSignsAndKeepsMarksInTheirToken(String text, String label) {
    assertThat(Notch.read(text)).map(Notch::label).contains(label);
  }

  @ParameterizedTest
  @ValueSource(strings = {"A\u0301", "AA\u0332", "A\u0301A"}) // combining acute and low line
  void readsNoNotchFromTokenCarryingCombiningMark(String text) {
    assertThat(Notch.read(text)).isEmpty();
  }

  @Test
  void readsDeeplyNestedSegmentsInLinearTime() {
    String nested = "(".repeat(100_000) + "AA" + ")".repeat(100_000) + " BBB";
    String mixed = "([".repeat(50_000) + "AA" + "])".repeat(50_000) + " BB+";
    String unclosed = "(".repeat(100_000) + "AA";

    assertTimeout(
        Duration.ofSeconds(1),
        () -> {
          assertThat(Notch.read(nested)).contains(Notch.BBB);
          assertThat(Notch.read(mixed)).contains(Notch.BB_PLUS);
          assertThat(Notch.read(unclosed)).contains(Notch.AA);
        });
  }

  @ParameterizedTest
  @NullAndEmptySource
  void readsNoNotchFromMissingOrEmptyText(@Nullable String text) {
    assertThat(Notch.read(text)).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "AAA, AAA, AAA, 1",
    "AA_PLUS, AA+, AA, 2",
    "AA, AA, AA, 3",
    "AA_MINUS, AA-, AA, 4",
    "A_PLUS, A+, A, 5",
    "A, A, A, 6",
    "A_MINUS, A-, A, 7",
    "BBB_PLUS, BBB+, BBB, 8",
    "BBB, BBB, BBB, 9",
    "BBB_MINUS, BBB-, BBB, 10",
    "BB_PLUS, BB+, BELOW_BBB, 11",
    "BB, BB, BELOW_BBB, 12",
    "BB_MINUS, BB-, BELOW_BBB, 13",
    "B_PLUS, B+, BELOW_BBB, 14",
    "B, B, BELOW_BBB, 15",
    "B_MINUS, B-, BELOW_BBB, 16",
    "C, C, BELOW_BBB, 17",
    "D, D, DEFAULT, 18"
  })
  void mapsEachNotchToItsLabelGradeAndRank(Notch notch, String label, RatingGrade grade, int rank) {
    assertThat(notch.label()).isEqualTo(label);
    assertThat(notch.grade()).isEqualTo(grade);
    assertThat(notch.rank()).isEqualTo(rank);
  }

  @ParameterizedTest
  @EnumSource(Notch.class)
  void readsEachNotchFromItsOwnLabel(Notch notch) {
    assertThat(Notch.read(notch.label())).contains(notch);
  }

  @Test
  void ranksNotchesInDeclarationOrderWithoutGaps() {
    assertThat(Arrays.stream(Notch.values()).map(Notch::rank))
        .containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18);
  }

  @Test
  void neverGivesAnyNotchTheUnratedGrade() {
    assertThat(Arrays.stream(Notch.values()).map(Notch::grade))
        .doesNotContain(RatingGrade.UNRATED)
        .containsAll(
            Arrays.stream(RatingGrade.values())
                .filter(grade -> grade != RatingGrade.UNRATED)
                .toList());
  }
}
