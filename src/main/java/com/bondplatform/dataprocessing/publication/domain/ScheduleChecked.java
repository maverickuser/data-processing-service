package com.bondplatform.dataprocessing.publication.domain;

import java.time.LocalDate;

/**
 * What the schedule check did on a bond's latest written record (LLD section 28.6), for the {@code
 * Schedule checked} log line. It holds no amount, date of a payment or term text.
 *
 * @param isin the bond
 * @param status {@code REPAIRED} or {@code MISMATCH}
 * @param code the adjustment or mismatch code
 * @param tradeDate the record's trade date, by which the latest is chosen; not logged
 */
public record ScheduleChecked(String isin, String status, String code, LocalDate tradeDate) {

  /** Returns whichever of two checks of one bond is of the later record. */
  static ScheduleChecked later(ScheduleChecked first, ScheduleChecked second) {
    return second.tradeDate().isAfter(first.tradeDate()) ? second : first;
  }
}
