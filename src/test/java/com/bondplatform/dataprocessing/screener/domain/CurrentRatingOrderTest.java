package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Test case U-SCR-13: the listing and lead orders of current ratings (LLD sections 20.6, 20.7). */
class CurrentRatingOrderTest {

  private static final Instant RECORDED = Instant.parse("2026-01-05T10:00:00Z");

  @Test
  void comparesAgencyNamesInCodePointOrderNotUtf16Order() {
    // U+FF21 sorts before U+1D400 by code point, but after its surrogate pair by UTF-16 unit.
    String fullwidth = "Ａ Ratings";
    String supplementary = new String(Character.toChars(0x1D400)) + " Ratings";

    assertThat(sortedNames(CurrentRatingOrder.forListing(), supplementary, fullwidth))
        .containsExactly(fullwidth, supplementary);
  }

  @Test
  void putsPrefixBeforeLongerNameAndMissingNameLast() {
    assertThat(sortedNames(CurrentRatingOrder.forListing(), null, "BWR Ratings", "BWR", "ACUITE"))
        .containsExactly("ACUITE", "BWR", "BWR Ratings", null);
  }

  @Test
  void leadOrderComparesNamesOnlyAfterDateAndRecordingTime() {
    assertThat(sortedNames(CurrentRatingOrder.forLead(), null, "Zeta", "Ａ", "Alpha"))
        .containsExactly("Alpha", "Zeta", "Ａ", null);
  }

  @Test
  void leadOrderPrefersTheLaterRecordingTimeOnTheSameDate() {
    CurrentRatingRow earlier =
        new CurrentRatingRow("ACUITE", "ACUITE A", LocalDate.parse("2025-06-01"), null, RECORDED);
    CurrentRatingRow later =
        new CurrentRatingRow(
            "BWR", "BWR A", LocalDate.parse("2025-06-01"), null, RECORDED.plusSeconds(1));

    assertThat(Stream.of(earlier, later).sorted(CurrentRatingOrder.forLead()).toList())
        .containsExactly(later, earlier);
  }

  private static List<@Nullable String> sortedNames(
      Comparator<CurrentRatingRow> order, @Nullable String... names) {
    return Stream.of(names)
        .map(name -> new CurrentRatingRow(name, "AA", null, null, RECORDED))
        .sorted(order)
        .map(CurrentRatingRow::agencyName)
        .toList();
  }
}
