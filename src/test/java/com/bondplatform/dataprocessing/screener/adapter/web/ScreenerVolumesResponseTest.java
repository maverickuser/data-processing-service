package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.screener.domain.DatedVolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.LiquidityStatistics;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.VolumeRange;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.screener.domain.VolumeSeries;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Test case U-SCR-26, decision 0016: the volume series writes its liquidity statistics once, with
 * {@code firstTradedDay}, each count an integer and each day a date or {@code null} (LLD section
 * 20.13).
 */
class ScreenerVolumesResponseTest {

  private static final LocalDate ANCHOR = LocalDate.parse("2026-11-27");

  @Test
  void writesTheStatisticsOfTheSeriesDays() {
    LocalDate traded = ANCHOR.minusDays(2);
    JsonNode body =
        statistics(
            new DailyVolumes(
                List.of(ANCHOR.minusDays(3), traded, ANCHOR.minusDays(1), ANCHOR),
                Map.of(traded, BigInteger.TEN)));

    assertThat(body.propertyNames())
        .containsExactly(
            "firstTradedDay", "marketDays", "daysTraded", "longestNoTradeDays", "lastTradedDay");
    assertThat(body.get("firstTradedDay").asString()).isEqualTo(traded.toString());
    assertThat(body.get("marketDays").isIntegralNumber()).isTrue();
    assertThat(body.get("marketDays").asInt()).isEqualTo(3);
    assertThat(body.get("daysTraded").asInt()).isEqualTo(1);
    assertThat(body.get("longestNoTradeDays").asInt()).isEqualTo(2);
    assertThat(body.get("lastTradedDay").asString()).isEqualTo(traded.toString());
  }

  @Test
  void writesNullDaysWhenNothingTraded() {
    JsonNode body = statistics(new DailyVolumes(List.of(ANCHOR), Map.of()));

    assertThat(body.get("firstTradedDay").isNull()).isTrue();
    assertThat(body.get("lastTradedDay").isNull()).isTrue();
    assertThat(body.get("marketDays").asInt()).isEqualTo(1);
    assertThat(body.get("longestNoTradeDays").asInt()).isEqualTo(1);
  }

  /** U-SCR-28, decision 0018: the reader's range marks each bar and counts those within it. */
  @Test
  void marksTheBarsWithinTheReadersRange() {
    DailyVolumes volumes =
        new DailyVolumes(
            List.of(ANCHOR.minusDays(2), ANCHOR.minusDays(1), ANCHOR),
            Map.of(ANCHOR.minusDays(2), BigInteger.TEN, ANCHOR, BigInteger.valueOf(50)));
    DatedVolumeSeries series =
        new DatedVolumeSeries(
            ANCHOR,
            ANCHOR.plusDays(1),
            VolumeScope.BOND,
            null,
            VolumeBucket.DAY,
            ANCHOR.minusDays(2),
            ANCHOR,
            1,
            VolumeSeries.of(volumes, VolumeBucket.DAY),
            LiquidityStatistics.of(volumes),
            null);

    JsonNode body =
        ResponseJson.tree(
            ScreenerVolumesResponse.of(series, new VolumeRange(BigInteger.ZERO, BigInteger.TEN)));

    assertThat(body.get("period").isNull()).isTrue();
    assertThat(body.get("lastDay").asString()).isEqualTo(ANCHOR.toString());
    assertThat(body.get("bars").valueStream().map(bar -> bar.get("inRange").asBoolean()))
        .containsExactly(true, false, false);
    assertThat(body.get("range").get("min").asInt()).isZero();
    assertThat(body.get("range").get("max").asInt()).isEqualTo(10);
    assertThat(body.get("range").get("barsInRange").asInt()).isEqualTo(1);
    assertThat(body.get("range").get("barCount").asInt()).isEqualTo(3);
    JsonNode plain = ResponseJson.tree(ScreenerVolumesResponse.of(series, null));
    assertThat(plain.get("range").isNull()).isTrue();
    assertThat(plain.get("bars").get(0).get("inRange").isNull()).isTrue();
  }

  private static JsonNode statistics(DailyVolumes volumes) {
    JsonNode body =
        ResponseJson.tree(
            ScreenerVolumesResponse.of(
                new DatedVolumeSeries(
                    ANCHOR,
                    ANCHOR.plusDays(1),
                    VolumeScope.BOND,
                    VolumePeriod.ONE_WEEK,
                    VolumeBucket.DAY,
                    ANCHOR.minusDays(6),
                    ANCHOR,
                    1,
                    VolumeSeries.of(volumes, VolumeBucket.DAY),
                    LiquidityStatistics.of(volumes),
                    null),
                null));
    assertThat(body.propertyNames()).last().isEqualTo("statistics");
    return body.get("statistics");
  }
}
