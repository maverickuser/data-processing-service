package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.LocalDate;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-SCR-12: a screener rating's derived notch, grade and agency group. */
class ScreenerRatingTest {

  private static final LocalDate RATING_DATE = LocalDate.parse("2025-02-15");

  @ParameterizedTest(name = "{0} / {1} -> {2} {3} {4}")
  @CsvSource(
      delimiter = '|',
      nullValues = "NULL",
      textBlock =
          """
          CRISIL Ratings Limited              | CRISIL AAA/Stable                | AAA  | AAA       | CRISIL
          ICRA Limited                        | [ICRA]AAA(Stable)                | AAA  | AAA       | ICRA
          INDIA RATING AND RESEARCH PVT. LTD  | IND AA+/Stable                   | AA+  | AA        | INDIA_RATINGS
          CARE Ratings Limited                | Provisional CARE AA+ (CE)        | AA+  | AA        | CARE
          CARE Ratings Limited                | CARE A-; Stable                  | A-   | A         | CARE
          Brickwork Ratings                   | BWR BBB                          | BBB  | BBB       | OTHER
          CARE Ratings Limited                | CARE BB+; ISSUER NOT COOPERATING | BB+  | BELOW_BBB | CARE
          INDIA RATING AND RESEARCH PVT. LTD  | IND C                            | C    | BELOW_BBB | INDIA_RATINGS
          INDIA RATING AND RESEARCH PVT. LTD  | IND D (ISSUER NOT COOPERATING)   | D    | DEFAULT   | INDIA_RATINGS
          NULL                                | AAA                              | AAA  | AAA       | OTHER
          CRISIL Ratings Limited              | CRISIL AA (Suspended)            | NULL | UNRATED   | CRISIL
          CARE Ratings Limited                | CARE A1+                         | NULL | UNRATED   | CARE
          ICRA Limited                        | WITHDRAWN                        | NULL | UNRATED   | ICRA
          ICRA Limited                        | NULL                             | NULL | UNRATED   | ICRA
          NULL                                | NULL                             | NULL | UNRATED   | OTHER
          """)
  void derivesNotchGradeAndAgencyGroupFromStoredValues(
      @Nullable String agencyName,
      @Nullable String text,
      @Nullable String notchLabel,
      RatingGrade grade,
      RatingAgencyGroup agency) {
    ScreenerRating rating = ScreenerRating.of(agencyName, text, RATING_DATE, "Stable");

    assertThat(Optional.ofNullable(rating.notch()).map(Notch::label).orElse(null))
        .isEqualTo(notchLabel);
    assertThat(rating.grade()).isEqualTo(grade);
    assertThat(rating.agency()).isEqualTo(agency);
    assertThat(rating.text()).isEqualTo(text);
    assertThat(rating.agencyName()).isEqualTo(agencyName);
    assertThat(rating.ratingDate()).isEqualTo(RATING_DATE);
    assertThat(rating.outlook()).isEqualTo("Stable");
  }

  @Test
  void keepsMissingDateAndOutlook() {
    ScreenerRating rating = ScreenerRating.of("ICRA Limited", "ICRA A+", null, null);

    assertThat(rating.ratingDate()).isNull();
    assertThat(rating.outlook()).isNull();
    assertThat(rating.notch()).isEqualTo(Notch.A_PLUS);
  }

  @Test
  void acceptsGradeAndGroupThatAgreeWithTheirSources() {
    ScreenerRating rating =
        new ScreenerRating(
            RatingGrade.AA,
            Notch.AA_MINUS,
            "AA-",
            RatingAgencyGroup.CARE,
            "CARE Ratings",
            null,
            null);

    assertThat(rating).isEqualTo(ScreenerRating.of("CARE Ratings", "AA-", null, null));
  }

  @Test
  void rejectsGradeThatIsNotTheNotchsGrade() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new ScreenerRating(
                    RatingGrade.AAA, Notch.AA, "AA", RatingAgencyGroup.OTHER, null, null, null))
        .withMessage("Rating grade must be the grade of its notch");
  }

  @Test
  void rejectsNotchedGradeWithoutNotch() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new ScreenerRating(
                    RatingGrade.A, null, "A1+", RatingAgencyGroup.OTHER, null, null, null));
  }

  @Test
  void rejectsNotchThatIsNotTheTextsNotch() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new ScreenerRating(
                    RatingGrade.AA, Notch.AA, "AA+", RatingAgencyGroup.OTHER, null, null, null))
        .withMessage("Rating notch must be the notch of its text");
  }

  @Test
  void rejectsNotchForTextWithoutOne() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new ScreenerRating(
                    RatingGrade.AAA, Notch.AAA, "N/A", RatingAgencyGroup.OTHER, null, null, null))
        .withMessage("Rating notch must be the notch of its text");
  }

  @Test
  void rejectsAnAgencyGroupThatIsNotTheNamesGroup() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new ScreenerRating(
                    RatingGrade.A,
                    Notch.A,
                    "A",
                    RatingAgencyGroup.CRISIL,
                    "ICRA Limited",
                    null,
                    null))
        .withMessage("Rating agency group must be the group of its agency name");
  }
}
