package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One bond's stored inputs to its yield (LLD section 24.1). Neither {@code original_face_value}
 * (NSDL's issue price) nor the coupon rate is an input.
 *
 * @param cashFlows the bond's {@code SCHEDULE} cash flows as stored, in any order
 * @param allotmentDate the {@code allotment_date}, the start of the first accrual period, or {@code
 *     null}
 * @param redemptionDate the {@code redemption_date}, or {@code null}
 */
public record YieldInputs(
    List<StoredCashFlow> cashFlows,
    @Nullable LocalDate allotmentDate,
    @Nullable LocalDate redemptionDate) {

  /** Keeps an unmodifiable copy of the cash flows. */
  public YieldInputs {
    cashFlows = List.copyOf(cashFlows);
  }
}
