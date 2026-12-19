package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.application.ScreenerBondList;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Test case U-SCR-26, decision 0016: the bond list writes the data age of its anchor date as {@code
 * latestTradeAgeDays} and {@code stale}, both {@code null} without one (LLD section 20.7).
 */
class ScreenerBondPageResponseTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-28");

  @Test
  void writesTheAnchorDatesAgeOnceAndStaleAboveSevenDays() {
    assertThat(age(AS_OF.minusDays(7)).get("latestTradeAgeDays").isIntegralNumber()).isTrue();
    assertThat(age(AS_OF.minusDays(7)).get("latestTradeAgeDays").asInt()).isEqualTo(7);
    assertThat(age(AS_OF.minusDays(7)).get("stale").isBoolean()).isTrue();
    assertThat(age(AS_OF.minusDays(7)).get("stale").asBoolean()).isFalse();
    assertThat(age(AS_OF.minusDays(8)).get("latestTradeAgeDays").asInt()).isEqualTo(8);
    assertThat(age(AS_OF.minusDays(8)).get("stale").asBoolean()).isTrue();
    String text = ResponseJson.text(page(AS_OF));
    assertThat(text.split("\"latestTradeAgeDays\"", -1)).hasSize(2);
    assertThat(text.split("\"stale\"", -1)).hasSize(2);
  }

  @Test
  void writesNullAgeWithoutAnAnchorDate() {
    JsonNode body = ResponseJson.tree(page(null));

    assertThat(body.has("latestTradeAgeDays")).isTrue();
    assertThat(body.get("latestTradeAgeDays").isNull()).isTrue();
    assertThat(body.has("stale")).isTrue();
    assertThat(body.get("stale").isNull()).isTrue();
  }

  private static JsonNode age(LocalDate anchor) {
    return ResponseJson.tree(page(anchor));
  }

  private static ScreenerBondPageResponse page(@Nullable LocalDate anchor) {
    return ScreenerBondPageResponse.of(
        new ScreenerBondList(anchor, AS_OF, VolumePeriod.ONE_MONTH, List.of(), null, null));
  }
}
