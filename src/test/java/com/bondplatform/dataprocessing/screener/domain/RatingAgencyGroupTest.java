package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Test case U-SCR-12: the agency group of an agency name and its preference (LLD section 20.6). */
class RatingAgencyGroupTest {

  @ParameterizedTest(name = "{0} -> {1}")
  @CsvSource(
      delimiter = '|',
      ignoreLeadingAndTrailingWhitespace = false,
      textBlock =
          """
          CRISIL Ratings Limited|CRISIL
          crisil|CRISIL
            CRISIL  |CRISIL
          ICRA Limited|ICRA
          icra|ICRA
          INDIA RATING AND RESEARCH PVT. LTD|INDIA_RATINGS
          India Ratings and Research Private Limited|INDIA_RATINGS
           india rating|INDIA_RATINGS
          CARE Ratings Limited|CARE
          CareEdge Ratings|CARE
          Brickwork Ratings India Pvt. Ltd.|OTHER
          ACUITE Ratings & Research Limited|OTHER
          IND|OTHER
          INDIA|OTHER
          The CRISIL|OTHER
          """)
  void groupsAnAgencyByTheStartOfItsTrimmedUppercasedName(
      String agencyName, RatingAgencyGroup group) {
    assertThat(RatingAgencyGroup.forAgencyName(agencyName)).isEqualTo(group);
  }

  static Stream<Arguments> namesWithOtherSeparators() {
    return Stream.of(
        Arguments.of("\u00A0CRISIL", RatingAgencyGroup.CRISIL),
        Arguments.of("\u3000ICRA Limited\u00A0", RatingAgencyGroup.ICRA),
        Arguments.of("India  Ratings", RatingAgencyGroup.INDIA_RATINGS),
        Arguments.of("INDIA-RATINGS", RatingAgencyGroup.INDIA_RATINGS),
        Arguments.of("India_Rating", RatingAgencyGroup.INDIA_RATINGS),
        Arguments.of("India\u00A0Ratings", RatingAgencyGroup.INDIA_RATINGS),
        Arguments.of("India\u2003\tRatings", RatingAgencyGroup.INDIA_RATINGS),
        Arguments.of("India - Ratings", RatingAgencyGroup.INDIA_RATINGS),
        Arguments.of("_CARE_", RatingAgencyGroup.CARE),
        Arguments.of("I-CRA", RatingAgencyGroup.OTHER),
        Arguments.of("IndiaRatings", RatingAgencyGroup.OTHER));
  }

  @ParameterizedTest(name = "{0} -> {1}")
  @MethodSource("namesWithOtherSeparators")
  void readsWhitespaceRunsHyphensAndUnderscoresAsOneSpace(
      String agencyName, RatingAgencyGroup group) {
    assertThat(RatingAgencyGroup.forAgencyName(agencyName)).isEqualTo(group);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"   ", "\u00A0", "-_ -"})
  void groupsMissingOrBlankNamesAsOther(@Nullable String agencyName) {
    assertThat(RatingAgencyGroup.forAgencyName(agencyName)).isEqualTo(RatingAgencyGroup.OTHER);
  }

  @Test
  void prefersCrisilThenIcraThenCareThenIndiaRatingsThenOther() {
    assertThat(Arrays.stream(RatingAgencyGroup.values()).sorted(RatingAgencyGroup.byPreference()))
        .containsExactly(
            RatingAgencyGroup.CRISIL,
            RatingAgencyGroup.ICRA,
            RatingAgencyGroup.CARE,
            RatingAgencyGroup.INDIA_RATINGS,
            RatingAgencyGroup.OTHER);
  }

  @Test
  void ranksPreferenceFromOneToFive() {
    assertThat(RatingAgencyGroup.CRISIL.preferenceRank()).isEqualTo(1);
    assertThat(RatingAgencyGroup.ICRA.preferenceRank()).isEqualTo(2);
    assertThat(RatingAgencyGroup.CARE.preferenceRank()).isEqualTo(3);
    assertThat(RatingAgencyGroup.INDIA_RATINGS.preferenceRank()).isEqualTo(4);
    assertThat(RatingAgencyGroup.OTHER.preferenceRank()).isEqualTo(5);
  }

  @Test
  void declaresGroupsInTheOrderOfTheFilterAllowList() {
    assertThat(RatingAgencyGroup.values())
        .containsExactly(
            RatingAgencyGroup.CRISIL,
            RatingAgencyGroup.ICRA,
            RatingAgencyGroup.INDIA_RATINGS,
            RatingAgencyGroup.CARE,
            RatingAgencyGroup.OTHER);
  }
}
