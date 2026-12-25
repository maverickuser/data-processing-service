package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.application.ScreenerBondList;
import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.IssuerType;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.RepaymentPriority;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.Structure;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

  /** Test case U-SCR-29, task D-4b: percent is the value times 100 rounded half up to 2 places. */
  @Test
  void writesTheYieldWithItsPercentRoundedHalfUp() {
    assertThat(ytm(YieldFigure.shown(new BigDecimal("0.076949999999"))).get("percent").toString())
        .isEqualTo("7.69");
    assertThat(ytm(YieldFigure.shown(new BigDecimal("0.076950000000"))).get("percent").toString())
        .isEqualTo("7.70");
    assertThat(ytm(YieldFigure.shown(new BigDecimal("-0.000050000000"))).get("percent").toString())
        .isEqualTo("-0.01");
    JsonNode shown = ytm(YieldFigure.shown(new BigDecimal("0.076917402113")));
    assertThat(shown.propertyNames()).containsExactly("value", "percent", "reason");
    assertThat(shown.get("value").toString()).isEqualTo("0.076917402113");
    assertThat(shown.get("reason").isNull()).isTrue();
  }

  /** Test case U-SCR-29, task D-4b: a reason sends no value and no percent, never a 0. */
  @Test
  void writesEveryReasonWithoutValueOrZero() {
    for (YieldReason reason : YieldReason.values()) {
      JsonNode ytm = ytm(YieldFigure.absent(reason));
      assertThat(ytm.get("reason").asString()).isEqualTo(reason.name());
      assertThat(ytm.get("value").isNull()).as(reason.name()).isTrue();
      assertThat(ytm.get("percent").isNull()).as(reason.name()).isTrue();
    }
    JsonNode outOfRange = ytm(YieldFigure.outOfRange(new BigDecimal("9.500000000000")));
    assertThat(outOfRange.get("reason").asString()).isEqualTo("OUT_OF_RANGE");
    assertThat(outOfRange.get("value").isNull()).isTrue();
    assertThat(outOfRange.get("percent").isNull()).isTrue();
    // U-SCR-42
    JsonNode tooClose = ytm(YieldFigure.tooCloseToMaturity(new BigDecimal("0.332600000000")));
    assertThat(tooClose.get("reason").asString()).isEqualTo("TOO_CLOSE_TO_MATURITY");
    assertThat(tooClose.get("value").isNull()).isTrue();
    assertThat(tooClose.get("percent").isNull()).isTrue();
  }

  /** The yield of one row with the given figure. */
  private static JsonNode ytm(YieldFigure figure) {
    Map<VolumePeriod, BigInteger> volumes = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      volumes.put(period, BigInteger.ZERO);
    }
    ScreenerBond bond =
        new ScreenerBond(
            Isin.of("INE831R08076"),
            null,
            null,
            null,
            List.of(),
            Set.of(),
            null,
            null,
            InterestFrequency.OTHER,
            Structure.NOT_KNOWN,
            null,
            false,
            new LastTrade(AS_OF.minusDays(1), null, null, null),
            new TradedVolumes(volumes),
            Backing.NOT_KNOWN,
            RepaymentPriority.NOT_KNOWN,
            IssuerType.NOT_KNOWN,
            false,
            false,
            figure,
            null,
            null,
            List.of(),
            null,
            TaxTreatment.NOT_KNOWN,
            SharesListed.NOT_KNOWN,
            null);
    return ResponseJson.tree(
            ScreenerBondPageResponse.of(
                new ScreenerBondList(
                    AS_OF.minusDays(1), AS_OF, VolumePeriod.ONE_MONTH, List.of(bond), null, null)))
        .at("/items/0/ytm");
  }

  private static JsonNode age(LocalDate anchor) {
    return ResponseJson.tree(page(anchor));
  }

  private static ScreenerBondPageResponse page(@Nullable LocalDate anchor) {
    return ScreenerBondPageResponse.of(
        new ScreenerBondList(anchor, AS_OF, VolumePeriod.ONE_MONTH, List.of(), null, null));
  }
}
