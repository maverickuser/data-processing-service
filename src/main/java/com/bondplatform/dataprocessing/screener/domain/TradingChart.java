package com.bondplatform.dataprocessing.screener.domain;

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
 * @param sizeFilter the count for the reader's size range, or {@code null} without one
 */
public record TradingChart(
    boolean hasTrade,
    BigDecimal slotPercent,
    List<Day> days,
    Tiles tiles,
    Volume volume,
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

  /** The headline figures. */
  public record Tiles(BondsTraded bondsTraded, DaysTraded daysTraded) {}

  /** The window's units, and the traded days' median or {@code null} without a traded day. */
  public record BondsTraded(BigInteger total, @Nullable BigInteger typical) {}

  /** The traded market days of all, and the latest or {@code null} without one. */
  public record DaysTraded(int traded, int marketDays, @Nullable LocalDate lastTradedDay) {}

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
    return new TradingChart(
        !tradedUnits.isEmpty(),
        axis.slotPercent(),
        days(axis, tradedUnits, bondTrades, scale, range),
        new Tiles(
            new BondsTraded(total, scale.typical()),
            new DaysTraded(tradedUnits.size(), axis.marketDays().size(), lastTradedDay)),
        new Volume(scale.cap(), typicalDay(scale)),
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
