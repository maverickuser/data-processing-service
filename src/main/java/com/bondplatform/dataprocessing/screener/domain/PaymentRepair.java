package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * What the repair did to one payment row (LLD section 28.4).
 *
 * @param type whether the coupon was added or corrected
 * @param publishedInterest NSDL's published interest on one bond, {@code null} for an added coupon
 * @param text why
 */
public record PaymentRepair(Type type, @Nullable BigDecimal publishedInterest, String text) {

  /** What was done to the coupon. */
  public enum Type {
    ADDED,
    CORRECTED
  }

  static PaymentRepair of(ScheduleRepair.Adjustment adjustment, int frequency, LocalDate asOfDate) {
    boolean corrected = adjustment.code() == ScheduleRepair.AdjustmentCode.FINAL_COUPON_PRORATED;
    return new PaymentRepair(
        corrected ? Type.CORRECTED : Type.ADDED,
        corrected ? adjustment.published() : null,
        ScheduleTexts.of(adjustment, frequency, asOfDate));
  }
}
