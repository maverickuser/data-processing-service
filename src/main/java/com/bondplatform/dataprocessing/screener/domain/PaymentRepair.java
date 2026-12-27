package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * What the repair did to one payment row (LLD sections 28.4 and 30.4).
 *
 * @param type whether the figure was added or corrected
 * @param publishedInterest NSDL's published interest on one bond where the correction changed it,
 *     else {@code null}
 * @param text why
 */
public record PaymentRepair(Type type, @Nullable BigDecimal publishedInterest, String text) {

  /** What was done to the row. */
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

  /** The mark of a row shown for one bond; no interest of NSDL's is named. */
  static PaymentRepair of(ScheduleRepair.PerBond perBond, @Nullable BigDecimal listed) {
    return new PaymentRepair(Type.CORRECTED, null, ScheduleTexts.rowOf(perBond, listed));
  }

  /**
   * The mark of a derived repayment's row. An interest payment that held the principal is corrected
   * and keeps NSDL's amount; otherwise the principal is added, or corrected where NSDL published
   * one, and no interest of NSDL's is named.
   */
  static PaymentRepair of(ScheduleRepair.Repayment repayment, boolean principalPublished) {
    boolean inInterest = repayment.code() == ScheduleRepair.RepaymentCode.PRINCIPAL_IN_INTEREST;
    return new PaymentRepair(
        inInterest || principalPublished ? Type.CORRECTED : Type.ADDED,
        inInterest ? repayment.published() : null,
        ScheduleTexts.rowOf(repayment));
  }
}
