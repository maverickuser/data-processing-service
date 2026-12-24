package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One bond's stored inputs to its yield (LLD section 24.1). {@code original_face_value} (NSDL's
 * issue price) is not an input. No figure is computed from the coupon rate: it is read by the range
 * step of {@link PriceBasisDecider} (LLD section 26.4 step 5, the owner's D-2a5 decision of
 * 2026-12-24) and, since calculation version 3, by {@link BondYieldCalculator} for the coupon
 * cross-check of the issue-level scaling (section 24.3, step 5.0; decision 0031).
 *
 * @param cashFlows the bond's {@code SCHEDULE} cash flows as stored, in any order
 * @param allotmentDate the {@code allotment_date}, the start of the first accrual period, or {@code
 *     null}
 * @param redemptionDate the {@code redemption_date}, or {@code null}
 * @param couponRate the stored {@code coupon_rate_value} as a decimal ({@code 9.45} percent is
 *     {@code 0.0945}), whatever its {@code coupon_rate_source}, or {@code null}
 */
public record YieldInputs(
    List<StoredCashFlow> cashFlows,
    @Nullable LocalDate allotmentDate,
    @Nullable LocalDate redemptionDate,
    @Nullable BigDecimal couponRate) {

  /** Keeps an unmodifiable copy of the cash flows. */
  public YieldInputs {
    cashFlows = List.copyOf(cashFlows);
  }

  /**
   * Inputs without a coupon rate; the range step does not decide such a bond.
   *
   * @param cashFlows the bond's {@code SCHEDULE} cash flows as stored, in any order
   * @param allotmentDate the {@code allotment_date}, or {@code null}
   * @param redemptionDate the {@code redemption_date}, or {@code null}
   */
  public YieldInputs(
      List<StoredCashFlow> cashFlows,
      @Nullable LocalDate allotmentDate,
      @Nullable LocalDate redemptionDate) {
    this(cashFlows, allotmentDate, redemptionDate, null);
  }
}
