package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The BSE market days of a window and the units some bonds traded on each.
 *
 * @param marketDays every BSE trade date of the window, any bond, ascending
 * @param unitsByDay the bonds' summed traded units per trade date; a day without trades is absent
 */
public record DailyVolumes(List<LocalDate> marketDays, Map<LocalDate, BigInteger> unitsByDay) {

  /** Keeps unmodifiable copies. */
  public DailyVolumes {
    marketDays = List.copyOf(marketDays);
    unitsByDay = Map.copyOf(unitsByDay);
  }
}
