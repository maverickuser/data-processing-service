package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.screener.domain.DatedVolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.LiquidityStatistics;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.TradingChart;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.VolumeRange;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.screener.domain.VolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Test case U-SCR-26, decision 0016: the volume series writes its liquidity statistics once, with
 * {@code firstTradedDay}, each count an integer and each day a date or {@code null} (LLD section
 * 20.13). U-SCR-85, decision 0045: it writes every property of the trading chart.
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

  /** U-SCR-85: every value is written once, in contract order, under its contract name. */
  @Test
  void writesEveryPropertyOfTheChart() {
    TradingChart.Day day =
        new TradingChart.Day(
            ANCHOR,
            new BigDecimal("50.00"),
            TradingChart.TooltipAlign.MIDDLE,
            TradingChart.LabelRow.BOTTOM,
            true,
            TradingChart.MonthLabel.START,
            TradingChart.MonthLabel.END,
            true,
            BigInteger.valueOf(900),
            new BigDecimal("100.00"),
            true,
            2,
            false,
            new BigDecimal("101.2500"),
            new TradingChart.DayYield(new BigDecimal("8.10"), null),
            BigInteger.valueOf(7),
            new BigDecimal("91125.50"));
    TradingChart chart =
        new TradingChart(
            true,
            new BigDecimal("100.00"),
            List.of(day),
            new TradingChart.Tiles(
                new TradingChart.BondsTraded(BigInteger.valueOf(901), BigInteger.valueOf(400)),
                new TradingChart.DaysTraded(3, 4, ANCHOR),
                new TradingChart.LastPrice(
                    new BigDecimal("101.2500"),
                    ANCHOR,
                    new BigDecimal("-1.25"),
                    ANCHOR.minusDays(1)),
                new TradingChart.LatestYield(
                    new BigDecimal("8.10"),
                    null,
                    ANCHOR,
                    BigInteger.valueOf(-15),
                    ANCHOR.minusDays(2))),
            new TradingChart.Volume(
                BigInteger.valueOf(800),
                new TradingChart.TypicalDay(BigInteger.valueOf(400), new BigDecimal("50.00"))),
            pane("101.25", "11.11", "22.22"),
            pane("8.10", "33.33", "44.44"),
            PriceBasis.DIRTY,
            PriceBasisSource.INFERRED,
            new TradingChart.SizeFilter(1, 3));

    assertThat(ResponseJson.text(TradingChartResponse.of(chart)))
        .isEqualTo(
            compact(
                """
                {"hasTrade": true, "slotPercent": 100.00,
                 "days": [
                   {"date": "2026-11-27", "xPercent": 50.00, "tooltipAlign": "MIDDLE",
                    "labelRow": "BOTTOM", "phoneLabel": true, "monthLabel": "START",
                    "phoneMonthLabel": "END", "traded": true, "units": 900,
                    "barHeightPercent": 100.00, "aboveCap": true, "topRank": 2,
                    "outsideRange": false, "closePrice": 101.2500,
                    "ytm": {"percent": 8.10, "reason": null},
                    "numberOfTrades": 7, "turnover": 91125.50}],
                 "tiles": {
                   "bondsTraded": {"total": 901, "typical": 400},
                   "daysTraded": {"traded": 3, "marketDays": 4, "lastTradedDay": "2026-11-27"},
                   "lastPrice": {"value": 101.2500, "date": "2026-11-27",
                     "changePercent": -1.25, "since": "2026-11-26"},
                   "ytm": {"percent": 8.10, "reason": null, "date": "2026-11-27",
                     "changeBps": -15, "since": "2026-11-25"}},
                 "volume": {"cap": 800, "typical": {"units": 400, "heightPercent": 50.00}},
                 "price": {"ticks": [{"value": 101.25, "yPercent": 11.11}],
                   "segments": [{"dot": true, "points": [{"xPercent": 50.00, "yPercent": 22.22}]}],
                   "end": {"xPercent": 50.00, "yPercent": 22.22}},
                 "yield": {"ticks": [{"value": 8.10, "yPercent": 33.33}],
                   "segments": [{"dot": true, "points": [{"xPercent": 50.00, "yPercent": 44.44}]}],
                   "end": {"xPercent": 50.00, "yPercent": 44.44}},
                 "priceBasis": "DIRTY", "priceBasisSource": "INFERRED",
                 "sizeFilter": {"inRange": 1, "tradedDays": 3}}
                """));
  }

  /** U-SCR-85: what has no source is {@code null}, never left out; a hidden yield is its reason. */
  @Test
  void writesNullForEveryChartValueWithoutSource() {
    TradingChart.Day day =
        new TradingChart.Day(
            ANCHOR,
            new BigDecimal("50.00"),
            TradingChart.TooltipAlign.MIDDLE,
            null,
            false,
            null,
            null,
            true,
            BigInteger.ONE,
            new BigDecimal("100.00"),
            false,
            null,
            null,
            null,
            new TradingChart.DayYield(null, YieldReason.OUT_OF_RANGE),
            null,
            null);
    TradingChart chart =
        new TradingChart(
            true,
            new BigDecimal("100.00"),
            List.of(day),
            new TradingChart.Tiles(
                new TradingChart.BondsTraded(BigInteger.ZERO, null),
                new TradingChart.DaysTraded(0, 1, null),
                null,
                new TradingChart.LatestYield(null, YieldReason.OUT_OF_RANGE, ANCHOR, null, null)),
            new TradingChart.Volume(null, null),
            null,
            null,
            null,
            null,
            null);

    assertThat(ResponseJson.text(TradingChartResponse.of(chart)))
        .isEqualTo(
            compact(
                """
                {"hasTrade": true, "slotPercent": 100.00,
                 "days": [
                   {"date": "2026-11-27", "xPercent": 50.00, "tooltipAlign": "MIDDLE",
                    "labelRow": null, "phoneLabel": false, "monthLabel": null,
                    "phoneMonthLabel": null, "traded": true, "units": 1,
                    "barHeightPercent": 100.00, "aboveCap": false, "topRank": null,
                    "outsideRange": null, "closePrice": null,
                    "ytm": {"percent": null, "reason": "OUT_OF_RANGE"},
                    "numberOfTrades": null, "turnover": null}],
                 "tiles": {
                   "bondsTraded": {"total": 0, "typical": null},
                   "daysTraded": {"traded": 0, "marketDays": 1, "lastTradedDay": null},
                   "lastPrice": null,
                   "ytm": {"percent": null, "reason": "OUT_OF_RANGE", "date": "2026-11-27",
                     "changeBps": null, "since": null}},
                 "volume": {"cap": null, "typical": null},
                 "price": null, "yield": null, "priceBasis": null, "priceBasisSource": null,
                 "sizeFilter": null}
                """));
  }

  /**
   * U-SCR-85: the chart is added last and the properties the site already reads stay as they are.
   */
  @Test
  void writesTheEarlierPropertiesAsBefore() {
    assertThat(ResponseJson.text(week()))
        .isEqualTo(
            compact(
                """
                {"latestTradeDate": "2026-11-27", "asOfDate": "2026-11-28", "scope": "BOND",
                 "period": "1W", "bucket": "DAY", "firstDay": "2026-11-21",
                 "lastDay": "2026-11-27", "bondCount": 1, "totalUnits": 10,
                 "bars": [{"firstDay": "2026-11-27", "lastDay": "2026-11-27", "units": 10,
                   "heightPercent": 100, "inRange": null}],
                 "band": {"low": 10, "high": 10, "lowPercent": 100, "highPercent": 100},
                 "range": null,
                 "statistics": {"firstTradedDay": "2026-11-27", "marketDays": 1, "daysTraded": 1,
                   "longestNoTradeDays": 0, "lastTradedDay": "2026-11-27"},
                 "chart": null}
                """));
  }

  private static TradingChart.Pane pane(String value, String tickPercent, String pointPercent) {
    TradingChart.Point point =
        new TradingChart.Point(new BigDecimal("50.00"), new BigDecimal(pointPercent));
    return new TradingChart.Pane(
        List.of(new TradingChart.Tick(new BigDecimal(value), new BigDecimal(tickPercent))),
        List.of(new TradingChart.Segment(true, List.of(point))),
        point);
  }

  /** The body of a week whose only market day traded 10 units, without a chart. */
  private static ScreenerVolumesResponse week() {
    DailyVolumes volumes = new DailyVolumes(List.of(ANCHOR), Map.of(ANCHOR, BigInteger.TEN));
    return ScreenerVolumesResponse.of(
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
        null);
  }

  /** The JSON as the application writes it; no text in it holds a space. */
  private static String compact(String json) {
    return json.replaceAll("\\s", "");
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
    assertThat(body.propertyNames()).endsWith("statistics", "chart");
    return body.get("statistics");
  }
}
