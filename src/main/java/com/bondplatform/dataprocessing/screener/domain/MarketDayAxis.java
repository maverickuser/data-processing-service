package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/**
 * The horizontal axis every pane of a trading chart shares: one equal slot per market day (LLD
 * section 20.13, decision 0045), ascending. Positions are percentages of the plot's width.
 */
record MarketDayAxis(List<LocalDate> marketDays) {

  static final BigDecimal ZERO_PERCENT = BigDecimal.ZERO.setScale(2);

  /** The width of one day's slot; 0 without market days. */
  BigDecimal slotPercent() {
    return marketDays.isEmpty()
        ? ZERO_PERCENT
        : percentOf(BigDecimal.ONE, BigDecimal.valueOf(marketDays.size()));
  }

  /** The middle of a day's slot, by its index from 0: (index + 0.5) / N in whole numbers. */
  BigDecimal horizontalPercent(int index) {
    return percentOf(
        BigDecimal.valueOf(2L * index + 1), BigDecimal.valueOf(2L * marketDays.size()));
  }

  /** A part as a percentage of a whole above 0, half up to the chart's 2 decimal places. */
  static BigDecimal percentOf(BigDecimal part, BigDecimal whole) {
    return part.movePointRight(2).divide(whole, 2, RoundingMode.HALF_UP);
  }
}
