package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.screener.domain.TradingChart.LabelRow;
import com.bondplatform.dataprocessing.screener.domain.TradingChart.MonthLabel;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which market days of a trading chart carry a date or month label, on a wide plot and on a phone,
 * chosen so that labels never overlap at the plot widths of LLD section 20.13, rules 7 to 9. A day
 * absent from a map or set has no such label.
 */
record ChartDateLabels(
    Map<LocalDate, LabelRow> rows,
    Set<LocalDate> phoneDays,
    Map<LocalDate, MonthLabel> months,
    Map<LocalDate, MonthLabel> phoneMonths) {

  // Up to this many market days (3 months), every traded day has a label
  private static final int DAYS_PER_STEP = 70;
  private static final int PHONE_GAP_PERCENT = 7;
  // A month label's share of the plot: 61 px of 560 px, and 59 px of a phone's 260 px
  private static final BigDecimal MONTH_WIDTH = BigDecimal.valueOf(11);
  private static final BigDecimal PHONE_MONTH_WIDTH = BigDecimal.valueOf(23);
  private static final BigDecimal PLOT_WIDTH = BigDecimal.valueOf(100);

  /** Chooses the labels of a window; only traded days have any. */
  static ChartDateLabels of(MarketDayAxis axis, Set<LocalDate> tradedDays) {
    int step = Math.max(1, Math.ceilDiv(axis.marketDays().size(), DAYS_PER_STEP));
    Map<LocalDate, LabelRow> rows = rows(axis, tradedDays, step);
    Set<LocalDate> phoneDays = phoneDays(axis, tradedDays, step);
    return new ChartDateLabels(
        rows,
        phoneDays,
        months(axis, rows.keySet(), MONTH_WIDTH),
        months(axis, phoneDays, PHONE_MONTH_WIDTH));
  }

  /** Every step-th traded day, from the first, in alternating rows. */
  private static Map<LocalDate, LabelRow> rows(
      MarketDayAxis axis, Set<LocalDate> tradedDays, int step) {
    Map<LocalDate, LabelRow> rows = new HashMap<>();
    int tradedIndex = 0;
    for (LocalDate day : axis.marketDays()) {
      if (tradedDays.contains(day) && tradedIndex++ % step == 0) {
        rows.put(day, rows.size() % 2 == 0 ? LabelRow.TOP : LabelRow.BOTTOM);
      }
    }
    return Map.copyOf(rows);
  }

  /** The first traded day of every step-th week with a trade, unless too near the one before. */
  private static Set<LocalDate> phoneDays(MarketDayAxis axis, Set<LocalDate> tradedDays, int step) {
    int gap = Math.ceilDiv(PHONE_GAP_PERCENT * axis.marketDays().size(), 100);
    List<Integer> weeks = firstOfEach(VolumeBucket.WEEK, axis, tradedDays);
    Set<LocalDate> kept = new HashSet<>();
    int nextFree = 0;
    for (int week = 0; week < weeks.size(); week += step) {
      int index = weeks.get(week);
      if (index >= nextFree) {
        kept.add(axis.marketDays().get(index));
        nextFree = index + gap;
      }
    }
    return Set.copyOf(kept);
  }

  /** The first labelled day of each month, newest first, where its label fits before the next. */
  private static Map<LocalDate, MonthLabel> months(
      MarketDayAxis axis, Set<LocalDate> labelledDays, BigDecimal width) {
    BigDecimal lastStart = PLOT_WIDTH.subtract(width);
    BigDecimal occupiedFrom = PLOT_WIDTH;
    Map<LocalDate, MonthLabel> labels = new HashMap<>();
    for (int index : firstOfEach(VolumeBucket.MONTH, axis, labelledDays).reversed()) {
      BigDecimal x = axis.horizontalPercent(index);
      BigDecimal start = x.min(lastStart);
      if (start.add(width).compareTo(occupiedFrom) <= 0) {
        MonthLabel label = x.compareTo(lastStart) > 0 ? MonthLabel.END : MonthLabel.START;
        labels.put(axis.marketDays().get(index), label);
        occupiedFrom = start;
      }
    }
    return Map.copyOf(labels);
  }

  /** The index of the first of the chosen days in each week or month, ascending. */
  private static List<Integer> firstOfEach(
      VolumeBucket bucket, MarketDayAxis axis, Set<LocalDate> chosenDays) {
    Set<LocalDate> buckets = new HashSet<>();
    List<Integer> indexes = new ArrayList<>();
    for (int index = 0; index < axis.marketDays().size(); index++) {
      LocalDate day = axis.marketDays().get(index);
      if (chosenDays.contains(day) && buckets.add(bucket.start(day))) {
        indexes.add(index);
      }
    }
    return indexes;
  }
}
