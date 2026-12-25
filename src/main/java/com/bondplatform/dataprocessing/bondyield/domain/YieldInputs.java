package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One bond's stored inputs to its yield (LLD section 24.1). {@code original_face_value} (NSDL's
 * issue price) is read only as part of the coupon terms of section 28. No figure is computed from
 * the coupon rate: it is read by the range step of {@link PriceBasisDecider} (LLD section 26.4 step
 * 5, the owner's D-2a5 decision of 2026-12-24) and, since calculation version 3, by {@link
 * BondYieldCalculator} for the coupon cross-check of the issue-level scaling (section 24.3, step
 * 5.0; decision 0031). The coupon terms are read but no figure uses them yet (decision 0038; the
 * schedule check is not yet called).
 *
 * @param cashFlows the bond's {@code SCHEDULE} cash flows as stored, in any order
 * @param allotmentDate the {@code allotment_date}, the start of the first accrual period, or {@code
 *     null}
 * @param redemptionDate the {@code redemption_date}, or {@code null}
 * @param couponRate the stored {@code coupon_rate_value} as a decimal ({@code 9.45} percent is
 *     {@code 0.0945}), whatever its {@code coupon_rate_source}, or {@code null}
 * @param couponTerms the parsed coupon terms of LLD section 28.1, or {@code null} when the stored
 *     ones are incomplete or absent
 */
public record YieldInputs(
    List<StoredCashFlow> cashFlows,
    @Nullable LocalDate allotmentDate,
    @Nullable LocalDate redemptionDate,
    @Nullable BigDecimal couponRate,
    @Nullable CouponTerms couponTerms) {

  /** Keeps an unmodifiable copy of the cash flows. */
  public YieldInputs {
    cashFlows = List.copyOf(cashFlows);
  }

  /**
   * Inputs without coupon terms.
   *
   * @param cashFlows the bond's {@code SCHEDULE} cash flows as stored, in any order
   * @param allotmentDate the {@code allotment_date}, or {@code null}
   * @param redemptionDate the {@code redemption_date}, or {@code null}
   * @param couponRate the stored coupon rate as a decimal, or {@code null}
   */
  public YieldInputs(
      List<StoredCashFlow> cashFlows,
      @Nullable LocalDate allotmentDate,
      @Nullable LocalDate redemptionDate,
      @Nullable BigDecimal couponRate) {
    this(cashFlows, allotmentDate, redemptionDate, couponRate, null);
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
