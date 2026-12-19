package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.application.DatedScreenerFacets;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Test case U-SCR-26, decision 0016: the facets write the data age of their anchor date as {@code
 * latestTradeAgeDays} and {@code stale}, both {@code null} without one (LLD section 20.8).
 */
class ScreenerFacetsResponseTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-28");

  @Test
  void writesTheAnchorDatesAgeAndStaleAboveSevenDays() {
    JsonNode fresh = facets(AS_OF.minusDays(1));
    JsonNode old = facets(AS_OF.minusDays(30));

    assertThat(fresh.get("latestTradeAgeDays").isIntegralNumber()).isTrue();
    assertThat(fresh.get("latestTradeAgeDays").asInt()).isEqualTo(1);
    assertThat(fresh.get("stale").isBoolean()).isTrue();
    assertThat(fresh.get("stale").asBoolean()).isFalse();
    assertThat(old.get("latestTradeAgeDays").asInt()).isEqualTo(30);
    assertThat(old.get("stale").asBoolean()).isTrue();
  }

  @Test
  void writesNullAgeWithoutAnAnchorDate() {
    JsonNode body = facets(null);

    assertThat(body.get("latestTradeAgeDays").isNull()).isTrue();
    assertThat(body.get("stale").isNull()).isTrue();
  }

  private static JsonNode facets(@Nullable LocalDate anchor) {
    return ResponseJson.tree(
        ScreenerFacetsResponse.of(
            new DatedScreenerFacets(
                anchor, AS_OF, ScreenerFacets.of(List.of(), ScreenerFilters.NONE, AS_OF, null))));
  }
}
