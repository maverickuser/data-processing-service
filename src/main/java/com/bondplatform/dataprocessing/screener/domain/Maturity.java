package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/** The matured rule of LLD section 20.6, kept in one place for every rule that depends on it. */
public final class Maturity {

  private Maturity() {}

  /**
   * Returns whether a row is matured: its redemption date is before the as-of date. A row without a
   * redemption date is never matured.
   *
   * @param redemptionDate the row's redemption date, or {@code null} when not known
   * @param asOfDate the copy's as-of date
   * @return whether the row is matured
   */
  public static boolean isMatured(@Nullable LocalDate redemptionDate, LocalDate asOfDate) {
    return redemptionDate != null && redemptionDate.isBefore(asOfDate);
  }
}
