package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.CashFlowScheduler;
import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Which bonds are checked (LLD section 28.2). Condition 2, complete terms, is {@link
 * CouponTerms#parse}; the reading of an excess redemption as a coupon, the rest of condition 5,
 * needs the terms' coupon and is part of {@link ScheduleCheck}. Pure.
 */
final class ScheduleEligibility {

  private static final BigDecimal ONE_PAISA = new BigDecimal("0.01");

  private static final int LAST_DATED_YEAR = 2100;

  private ScheduleEligibility() {}

  /**
   * Returns whether the schedule check applies to a bond on a settlement date.
   *
   * @param inputs the bond's stored inputs
   * @param resolved {@code ResolvedPayments.of(inputs.cashFlows())}
   * @param built the cash flows the existing checks built from them
   * @param terms the bond's complete terms
   * @param faceValue the summary's face value, or {@code null}
   * @param settlement the settlement date
   * @return true when every condition holds
   */
  static boolean covers(
      YieldInputs inputs,
      ResolvedPayments resolved,
      YieldCashFlows built,
      CouponTerms terms,
      @Nullable BigDecimal faceValue,
      LocalDate settlement) {
    if (built.reason() != null
        || built.cumulative()
        || built.scaled()
        || built.partialAsFinal()
        || terms.perpetualOrStripped()
        || terms.premiumStored()) {
      return false;
    }
    BigDecimal original = terms.originalFaceValue();
    if (faceValue == null
        || faceValue.signum() <= 0
        || original == null
        || faceValue.compareTo(original) != 0) {
      return false;
    }
    List<StoredCashFlow> kept = resolved.keptAfter(settlement);
    List<StoredCashFlow> redemptions = ofKind(kept, PaymentKind.FULL_REDEMPTION);
    if (!ofKind(inputs.cashFlows(), PaymentKind.PARTIAL_REDEMPTION).isEmpty()
        || !ofKind(kept, PaymentKind.OTHER).isEmpty()
        || redemptions.size() != 1) {
      return false;
    }
    StoredCashFlow redemption = redemptions.getFirst();
    return !isPerpetualDate(Objects.requireNonNull(redemption.dueDate()))
        && !isPerpetualDate(inputs.redemptionDate())
        && Objects.requireNonNull(redemption.amount()).compareTo(faceValue.subtract(ONE_PAISA)) >= 0
        && !movedAfter(inputs, resolved, settlement);
  }

  private static boolean isPerpetualDate(@Nullable LocalDate date) {
    return date != null && date.getYear() > LAST_DATED_YEAR;
  }

  /** Whether resolving moved payments dropped one due after settlement (step 2). */
  private static boolean movedAfter(
      YieldInputs inputs, ResolvedPayments resolved, LocalDate settlement) {
    long stored =
        CashFlowScheduler.latestPerEvent(inputs.cashFlows()).stream()
            .filter(flow -> Objects.requireNonNull(flow.dueDate()).isAfter(settlement))
            .count();
    return stored != resolved.dueAfter(settlement).size();
  }

  private static List<StoredCashFlow> ofKind(List<StoredCashFlow> flows, PaymentKind kind) {
    return flows.stream().filter(flow -> PaymentKind.of(flow.eventType()) == kind).toList();
  }
}
