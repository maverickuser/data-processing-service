package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.TradingChart;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code chart} of a daily volume series (LLD section 20.13 "Trading chart", decision 0045),
 * value for value as the domain worked it out. Tiles, volume scale, size filter and a day's yield
 * are written as the domain holds them; days and panes only rename their positions to {@code
 * xPercent} and {@code yPercent}. A value that is missing is {@code null}, never left out.
 */
record TradingChartResponse(
    boolean hasTrade,
    BigDecimal slotPercent,
    List<Day> days,
    TradingChart.Tiles tiles,
    TradingChart.Volume volume,
    @Nullable Pane price,
    @Nullable Pane yield,
    @Nullable PriceBasis priceBasis,
    @Nullable PriceBasisSource priceBasisSource,
    TradingChart.@Nullable SizeFilter sizeFilter) {

  /** Maps a chart. */
  static TradingChartResponse of(TradingChart chart) {
    return new TradingChartResponse(
        chart.hasTrade(),
        chart.slotPercent(),
        chart.days().stream().map(Day::of).toList(),
        chart.tiles(),
        chart.volume(),
        Pane.of(chart.price()),
        Pane.of(chart.yield()),
        chart.priceBasis(),
        chart.priceBasisSource(),
        chart.sizeFilter());
  }

  /** One market day: its position, labels, bar and, for a bond that traded, its stored values. */
  record Day(
      LocalDate date,
      @JsonProperty("xPercent") BigDecimal horizontalPercent,
      TradingChart.TooltipAlign tooltipAlign,
      TradingChart.@Nullable LabelRow labelRow,
      boolean phoneLabel,
      TradingChart.@Nullable MonthLabel monthLabel,
      TradingChart.@Nullable MonthLabel phoneMonthLabel,
      boolean traded,
      BigInteger units,
      BigDecimal barHeightPercent,
      boolean aboveCap,
      @Nullable Integer topRank,
      @Nullable Boolean outsideRange,
      @Nullable BigDecimal closePrice,
      TradingChart.@Nullable DayYield ytm,
      @Nullable BigInteger numberOfTrades,
      @Nullable BigDecimal turnover) {

    private static Day of(TradingChart.Day day) {
      return new Day(
          day.date(),
          day.horizontalPercent(),
          day.tooltipAlign(),
          day.labelRow(),
          day.phoneLabel(),
          day.monthLabel(),
          day.phoneMonthLabel(),
          day.traded(),
          day.units(),
          day.barHeightPercent(),
          day.aboveCap(),
          day.topRank(),
          day.outsideRange(),
          day.closePrice(),
          day.ytm(),
          day.numberOfTrades(),
          day.turnover());
    }
  }

  /** A line over the market days with its axis marks and last point. */
  record Pane(List<Tick> ticks, List<Segment> segments, Point end) {

    private static @Nullable Pane of(TradingChart.@Nullable Pane pane) {
      return pane == null
          ? null
          : new Pane(
              pane.ticks().stream()
                  .map(tick -> new Tick(tick.value(), tick.verticalPercent()))
                  .toList(),
              pane.segments().stream().map(Segment::of).toList(),
              Point.of(pane.end()));
    }
  }

  /** An axis mark: its value and its distance from the pane's top. */
  record Tick(BigDecimal value, @JsonProperty("yPercent") BigDecimal verticalPercent) {}

  /** A run of consecutive market days with a value; a dot when it has one point. */
  record Segment(boolean dot, List<Point> points) {

    private static Segment of(TradingChart.Segment segment) {
      return new Segment(segment.dot(), segment.points().stream().map(Point::of).toList());
    }
  }

  /** A position in percent from the pane's left and top. */
  record Point(
      @JsonProperty("xPercent") BigDecimal horizontalPercent,
      @JsonProperty("yPercent") BigDecimal verticalPercent) {

    private static Point of(TradingChart.Point point) {
      return new Point(point.horizontalPercent(), point.verticalPercent());
    }
  }
}
