package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.screener.domain.ChartLine.DayValue;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * The daily trading chart of a volume window, worked out so the site draws it without arithmetic
 * (LLD section 20.13 "Trading chart", decision 0045). A market day is traded when the chosen bonds'
 * units on it are above 0. Units are exact; every percentage has 2 decimal places, rounded half up.
 *
 * @param hasTrade whether any market day is traded
 * @param slotPercent the width of one day's slot in percent of the plot; 0 without market days
 * @param days one per market day, oldest first
 * @param tiles the window's headline figures
 * @param volume the scale of the volume bars
 * @param price the pane of the bond's close prices, or {@code null} when no day has one
 * @param yield the pane of the bond's shown yields in percent, or {@code null} when no day has one
 * @param priceBasis how the close is quoted on the latest traded day with a yield record, or {@code
 *     null} without such a day or when its record holds none
 * @param priceBasisSource how that basis was decided, or {@code null} without it
 * @param sizeFilter the count for the reader's size range, or {@code null} without one
 */
public record TradingChart(
    boolean hasTrade,
    BigDecimal slotPercent,
    List<Day> days,
    Tiles tiles,
    Volume volume,
    @Nullable Pane price,
    @Nullable Pane yield,
    @Nullable PriceBasis priceBasis,
    @Nullable PriceBasisSource priceBasisSource,
    @Nullable SizeFilter sizeFilter) {

  private static final BigDecimal TOOLTIP_START_BELOW = BigDecimal.valueOf(20);
  private static final BigDecimal TOOLTIP_END_ABOVE = BigDecimal.valueOf(80);

  /** Keeps an unmodifiable copy of the days. */
  public TradingChart {
    days = List.copyOf(days);
  }

  /** Whether a tooltip starts at its day, is centred on it or ends at it, to stay in the plot. */
  public enum TooltipAlign {
    START,
    MIDDLE,
    END
  }

  /** The row of a wide plot's day label. */
  public enum LabelRow {
    TOP,
    BOTTOM
  }

  /** Whether a month label starts at its day or ends at the plot's right edge. */
  public enum MonthLabel {
    START,
    END
  }

  /**
   * One market day.
   *
   * @param date the day
   * @param horizontalPercent the middle of its slot (the contract's {@code xPercent})
   * @param tooltipAlign how its tooltip is placed
   * @param labelRow the row of its date label on a wide plot, or {@code null} without one
   * @param phoneLabel whether it has a date label on a phone
   * @param monthLabel its month label on a wide plot, or {@code null} without one
   * @param phoneMonthLabel its month label on a phone, or {@code null} without one
   * @param traded whether the bonds traded on it
   * @param units the units traded; 0 on a day not traded
   * @param barHeightPercent its bar's height, at most 100; 0 on a day not traded
   * @param aboveCap whether its units are above the volume cap
   * @param topRank 1 to 3 for the above-cap days with the most units, otherwise {@code null}
   * @param outsideRange whether its units are outside the reader's size range, or {@code null}
   *     without a range or on a day not traded
   * @param closePrice the bond's close price as traded, or {@code null} without one
   * @param ytm the bond's yield to maturity, or {@code null} on a day not traded and for an issuer
   * @param numberOfTrades the bond's trades, or {@code null} when not recorded
   * @param turnover the bond's turnover in rupees, or {@code null} when not recorded
   */
  public record Day(
      LocalDate date,
      BigDecimal horizontalPercent,
      TooltipAlign tooltipAlign,
      @Nullable LabelRow labelRow,
      boolean phoneLabel,
      @Nullable MonthLabel monthLabel,
      @Nullable MonthLabel phoneMonthLabel,
      boolean traded,
      BigInteger units,
      BigDecimal barHeightPercent,
      boolean aboveCap,
      @Nullable Integer topRank,
      @Nullable Boolean outsideRange,
      @Nullable BigDecimal closePrice,
      @Nullable DayYield ytm,
      @Nullable BigInteger numberOfTrades,
      @Nullable BigDecimal turnover) {}

  /** A traded day's yield in percent, or {@code null} with the reason it is not shown. */
  public record DayYield(@Nullable BigDecimal percent, @Nullable YieldReason reason) {

    private static DayYield of(YieldFigure figure) {
      return new DayYield(figure.shownPercent(), figure.reason());
    }
  }

  /** The headline figures; the last two are {@code null} for an issuer or without a value. */
  public record Tiles(
      BondsTraded bondsTraded,
      DaysTraded daysTraded,
      @Nullable LastPrice lastPrice,
      @Nullable LatestYield ytm) {}

  /** The window's units, and the traded days' median or {@code null} without a traded day. */
  public record BondsTraded(BigInteger total, @Nullable BigInteger typical) {}

  /** The traded market days of all, and the latest or {@code null} without one. */
  public record DaysTraded(int traded, int marketDays, @Nullable LocalDate lastTradedDay) {}

  /**
   * The last close price of the window.
   *
   * @param value the price as traded
   * @param date its day, which may be before the latest traded day
   * @param changePercent the change from the window's first price, or {@code null} when this is the
   *     only price or the first is 0
   * @param since the day of the first price, or {@code null} without a change
   */
  public record LastPrice(
      BigDecimal value,
      LocalDate date,
      @Nullable BigDecimal changePercent,
      @Nullable LocalDate since) {

    private static @Nullable LastPrice of(List<DayValue> prices) {
      if (prices.isEmpty()) {
        return null;
      }
      DayValue first = prices.getFirst();
      DayValue last = prices.getLast();
      if (prices.size() == 1 || first.value().signum() == 0) {
        return new LastPrice(last.value(), last.date(), null, null);
      }
      BigDecimal change = last.value().subtract(first.value());
      return new LastPrice(
          last.value(), last.date(), MarketDayAxis.percentOf(change, first.value()), first.date());
    }
  }

  /**
   * The yield of the latest traded day.
   *
   * @param percent the yield, or {@code null} when it is not shown
   * @param reason why it is not shown, or {@code null}
   * @param date the latest traded day
   * @param changeBps the change in basis points from the window's first shown yield, or {@code
   *     null} when this one is not shown or is the only one
   * @param since the day of the first shown yield, or {@code null} without a change
   */
  public record LatestYield(
      @Nullable BigDecimal percent,
      @Nullable YieldReason reason,
      LocalDate date,
      @Nullable BigInteger changeBps,
      @Nullable LocalDate since) {

    private static LatestYield of(LocalDate date, DayYield latest, List<DayValue> shownYields) {
      BigDecimal percent = latest.percent();
      if (percent == null || shownYields.size() == 1) {
        return new LatestYield(percent, latest.reason(), date, null, null);
      }
      DayValue first = shownYields.getFirst();
      // Both have 2 decimal places, so the difference is a whole number of basis points
      BigInteger change = percent.subtract(first.value()).unscaledValue();
      return new LatestYield(percent, null, date, change, first.date());
    }
  }

  /**
   * A line over the market days.
   *
   * @param ticks its three axis marks, lowest first
   * @param segments its runs of consecutive market days with a value, oldest first
   * @param end the last point of the last run
   */
  public record Pane(List<Tick> ticks, List<Segment> segments, Point end) {

    /** Keeps unmodifiable copies. */
    public Pane {
      ticks = List.copyOf(ticks);
      segments = List.copyOf(segments);
    }
  }

  /** An axis mark: its value with 2 decimal places, and its distance from the pane's top. */
  public record Tick(BigDecimal value, BigDecimal verticalPercent) {}

  /** A run of points joined by a line, or a dot when it has only one. */
  public record Segment(boolean dot, List<Point> points) {

    /** Keeps an unmodifiable copy. */
    public Segment {
      points = List.copyOf(points);
    }
  }

  /**
   * A day's value in a pane (the contract's {@code xPercent} and {@code yPercent}, from the top).
   */
  public record Point(BigDecimal horizontalPercent, BigDecimal verticalPercent) {}

  /** The units a full bar stands for and the median line, {@code null} without a traded day. */
  public record Volume(@Nullable BigInteger cap, @Nullable TypicalDay typical) {}

  /** The traded days' median units, and those units as a bar height. */
  public record TypicalDay(BigInteger units, BigDecimal heightPercent) {}

  /** The traded days whose units are within the reader's size range, of all the traded days. */
  public record SizeFilter(int inRange, int tradedDays) {}

  /**
   * Builds the chart of a window.
   *
   * @param volumes the window's market days, ascending, and the chosen bonds' units on each
   * @param trades the bond's stored trading by trade date; a traded day it lacks has no price and a
   *     yield not yet computed, and a day not traded is ignored
   * @param scope whose units they are; for {@link VolumeScope#ISSUER} the trades are ignored and
   *     the chart has no price or yield
   * @param range the reader's size range, or {@code null} without one; it marks and counts days and
   *     changes no other value
   * @return the chart; without a traded day it has no cap, typical day or label
   */
  public static TradingChart of(
      DailyVolumes volumes,
      Map<LocalDate, DailyTrade> trades,
      VolumeScope scope,
      @Nullable VolumeRange range) {
    MarketDayAxis axis = new MarketDayAxis(volumes.marketDays());
    SortedMap<LocalDate, BigInteger> tradedUnits = tradedUnits(volumes);
    SortedMap<LocalDate, DailyTrade> bondTrades = bondTrades(tradedUnits.keySet(), trades, scope);
    ChartVolumeScale scale = ChartVolumeScale.of(tradedUnits);
    BigInteger total = tradedUnits.values().stream().reduce(BigInteger.ZERO, BigInteger::add);
    LocalDate lastTradedDay = tradedUnits.isEmpty() ? null : tradedUnits.lastKey();
    List<Day> days = days(axis, tradedUnits, bondTrades, scale, range);
    ChartLine prices = ChartLine.of(days, Day::closePrice);
    ChartLine yields = ChartLine.of(days, TradingChart::shownYield);
    DailyTrade latestRecord = latestYieldRecord(bondTrades.values());
    return new TradingChart(
        !tradedUnits.isEmpty(),
        axis.slotPercent(),
        days,
        new Tiles(
            new BondsTraded(total, scale.typical()),
            new DaysTraded(tradedUnits.size(), axis.marketDays().size(), lastTradedDay),
            LastPrice.of(prices.values()),
            latestYield(bondTrades, yields.values())),
        new Volume(scale.cap(), typicalDay(scale)),
        prices.pane(),
        yields.pane(),
        latestRecord == null ? null : latestRecord.priceBasis(),
        latestRecord == null ? null : latestRecord.priceBasisSource(),
        range == null ? null : sizeFilter(tradedUnits.values(), range));
  }

  private static SortedMap<LocalDate, BigInteger> tradedUnits(DailyVolumes volumes) {
    SortedMap<LocalDate, BigInteger> tradedUnits = new TreeMap<>();
    for (LocalDate day : volumes.marketDays()) {
      BigInteger units = volumes.unitsByDay().getOrDefault(day, BigInteger.ZERO);
      if (units.signum() > 0) {
        tradedUnits.put(day, units);
      }
    }
    return tradedUnits;
  }

  /**
   * One entry per traded day of a bond; none for an issuer, whose bonds share no price or yield.
   */
  private static SortedMap<LocalDate, DailyTrade> bondTrades(
      Set<LocalDate> tradedDays, Map<LocalDate, DailyTrade> trades, VolumeScope scope) {
    SortedMap<LocalDate, DailyTrade> bondTrades = new TreeMap<>();
    if (scope == VolumeScope.BOND) {
      for (LocalDate day : tradedDays) {
        bondTrades.put(day, trades.getOrDefault(day, DailyTrade.notRecorded()));
      }
    }
    return bondTrades;
  }

  private static List<Day> days(
      MarketDayAxis axis,
      SortedMap<LocalDate, BigInteger> tradedUnits,
      SortedMap<LocalDate, DailyTrade> bondTrades,
      ChartVolumeScale scale,
      @Nullable VolumeRange range) {
    ChartDateLabels labels = ChartDateLabels.of(axis, tradedUnits.keySet());
    List<Day> days = new ArrayList<>();
    for (LocalDate date : axis.marketDays()) {
      BigDecimal x = axis.horizontalPercent(days.size());
      BigInteger units = tradedUnits.getOrDefault(date, BigInteger.ZERO);
      DailyTrade trade = bondTrades.get(date);
      days.add(
          new Day(
              date,
              x,
              tooltipAlign(x),
              labels.rows().get(date),
              labels.phoneDays().contains(date),
              labels.months().get(date),
              labels.phoneMonths().get(date),
              units.signum() > 0,
              units,
              scale.barHeightPercent(units),
              scale.isAboveCap(units),
              scale.topRanks().get(date),
              outsideRange(units, range),
              trade == null ? null : trade.closePrice(),
              trade == null ? null : DayYield.of(trade.xirr()),
              trade == null ? null : trade.numberOfTrades(),
              trade == null ? null : trade.turnover()));
    }
    return days;
  }

  private static @Nullable BigDecimal shownYield(Day day) {
    DayYield ytm = day.ytm();
    return ytm == null ? null : ytm.percent();
  }

  private static @Nullable LatestYield latestYield(
      SortedMap<LocalDate, DailyTrade> bondTrades, List<DayValue> shownYields) {
    if (bondTrades.isEmpty()) {
      return null;
    }
    Map.Entry<LocalDate, DailyTrade> latest = bondTrades.lastEntry();
    return LatestYield.of(latest.getKey(), DayYield.of(latest.getValue().xirr()), shownYields);
  }

  /** The last trade that has a yield record, or {@code null} without one. */
  private static @Nullable DailyTrade latestYieldRecord(Collection<DailyTrade> ascending) {
    return ascending.stream()
        .filter(DailyTrade::hasYieldRecord)
        .reduce((earlier, later) -> later)
        .orElse(null);
  }

  private static @Nullable Boolean outsideRange(BigInteger units, @Nullable VolumeRange range) {
    return (range == null || units.signum() == 0) ? null : !range.contains(units);
  }

  private static TooltipAlign tooltipAlign(BigDecimal x) {
    if (x.compareTo(TOOLTIP_START_BELOW) < 0) {
      return TooltipAlign.START;
    }
    return x.compareTo(TOOLTIP_END_ABOVE) > 0 ? TooltipAlign.END : TooltipAlign.MIDDLE;
  }

  private static @Nullable TypicalDay typicalDay(ChartVolumeScale scale) {
    BigInteger typical = scale.typical();
    return typical == null ? null : new TypicalDay(typical, scale.barHeightPercent(typical));
  }

  private static SizeFilter sizeFilter(Collection<BigInteger> tradedUnits, VolumeRange range) {
    int inRange = (int) tradedUnits.stream().filter(range::contains).count();
    return new SizeFilter(inRange, tradedUnits.size());
  }
}
