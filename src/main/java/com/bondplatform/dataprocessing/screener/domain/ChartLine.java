package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.screener.domain.TradingChart.Day;
import com.bondplatform.dataprocessing.screener.domain.TradingChart.Pane;
import com.bondplatform.dataprocessing.screener.domain.TradingChart.Point;
import com.bondplatform.dataprocessing.screener.domain.TradingChart.Segment;
import com.bondplatform.dataprocessing.screener.domain.TradingChart.Tick;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/**
 * The values one pane of a trading chart draws as a line (LLD section 20.13, rules 4 and 5): the
 * runs of consecutive market days with a value, oldest first, each with at least one.
 */
record ChartLine(List<List<DayValue>> runs) {

  private static final BigDecimal PADDING_SHARE = new BigDecimal("0.15");
  // One rupee or percentage point, so a flat line is drawn in the middle
  private static final BigDecimal FLAT_PADDING = BigDecimal.ONE;
  // Three ticks a third of this apart still differ at 2 decimal places
  private static final BigDecimal LEAST_SPAN = new BigDecimal("0.06");
  private static final BigDecimal TWO = BigDecimal.valueOf(2);
  private static final int TICKS = 3;

  /** A market day's shown value. */
  record DayValue(LocalDate date, BigDecimal horizontalPercent, BigDecimal value) {}

  /** Collects the values of a chart's days; a day whose value is {@code null} ends a run. */
  static ChartLine of(List<Day> days, Function<Day, @Nullable BigDecimal> valueOf) {
    List<List<DayValue>> runs = new ArrayList<>();
    boolean continues = false;
    for (Day day : days) {
      BigDecimal value = valueOf.apply(day);
      if (value != null) {
        if (!continues) {
          runs.add(new ArrayList<>());
        }
        runs.getLast().add(new DayValue(day.date(), day.horizontalPercent(), value));
      }
      continues = value != null;
    }
    return new ChartLine(runs);
  }

  /** Every value, oldest first. */
  List<DayValue> values() {
    return runs.stream().flatMap(Collection::stream).toList();
  }

  /** The pane that draws the line, or {@code null} without a value. */
  @Nullable Pane pane() {
    if (runs.isEmpty()) {
      return null;
    }
    List<BigDecimal> ascending = values().stream().map(DayValue::value).sorted().toList();
    BigDecimal spread = ascending.getLast().subtract(ascending.getFirst());
    BigDecimal padding = padding(spread);
    BigDecimal top = ascending.getLast().add(padding);
    BigDecimal span = spread.add(padding.multiply(TWO));
    List<Segment> segments = runs.stream().map(run -> segment(run, top, span)).toList();
    return new Pane(
        ticks(top.subtract(span), span), segments, segments.getLast().points().getLast());
  }

  /** The room above and below the values, so that the whole span is at least the least one. */
  private static BigDecimal padding(BigDecimal spread) {
    BigDecimal padding = spread.signum() == 0 ? FLAT_PADDING : spread.multiply(PADDING_SHARE);
    return padding.max(LEAST_SPAN.subtract(spread).divide(TWO));
  }

  private static Segment segment(List<DayValue> run, BigDecimal top, BigDecimal span) {
    List<Point> points =
        run.stream()
            .map(
                day ->
                    new Point(
                        day.horizontalPercent(),
                        MarketDayAxis.percentOf(top.subtract(day.value()), span)))
            .toList();
    return new Segment(points.size() == 1, points);
  }

  /** The middle of each third of the span, lowest first; in sixths, to divide only once. */
  private static List<Tick> ticks(BigDecimal low, BigDecimal span) {
    BigDecimal sixths = BigDecimal.valueOf(2L * TICKS);
    return IntStream.range(0, TICKS)
        .mapToObj(
            index -> {
              BigDecimal above = BigDecimal.valueOf(2L * index + 1);
              BigDecimal value =
                  low.multiply(sixths)
                      .add(span.multiply(above))
                      .divide(sixths, 2, RoundingMode.HALF_UP);
              return new Tick(value, MarketDayAxis.percentOf(sixths.subtract(above), sixths));
            })
        .toList();
  }
}
