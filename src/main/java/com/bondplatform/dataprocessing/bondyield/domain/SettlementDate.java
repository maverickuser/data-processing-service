package com.bondplatform.dataprocessing.bondyield.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;

/**
 * The settlement date of a trade for yield purposes (LLD section 24.2): the next weekday after the
 * trade date. No exchange holiday calendar is held.
 */
public final class SettlementDate {
  private SettlementDate() {}

  /**
   * Returns the settlement date of a trade.
   *
   * @param tradeDate the day of the trade
   * @return the next day for Monday to Thursday, and the next Monday for Friday to Sunday
   */
  public static LocalDate of(LocalDate tradeDate) {
    DayOfWeek day = tradeDate.getDayOfWeek();
    int daysAhead =
        switch (day) {
          case FRIDAY -> 3;
          case SATURDAY -> 2;
          default -> 1;
        };
    return tradeDate.plusDays(daysAhead);
  }
}
