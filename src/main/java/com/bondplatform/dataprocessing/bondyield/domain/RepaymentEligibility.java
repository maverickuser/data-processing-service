package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Which bonds a repayment may be derived for (LLD section 30.1, decision 0040): the exclusions of
 * sections 28.1 and 28.2, read for a schedule whose repayment is what is missing. Whether the bond
 * was refused for such a reason is the caller's to check. Pure.
 */
final class RepaymentEligibility {

  private static final int LAST_DATED_YEAR = 2100;

  private RepaymentEligibility() {}

  /**
   * Returns whether every condition of section 30.1 holds.
   *
   * @param inputs the bond's stored inputs
   * @param resolved {@code ResolvedPayments.of(inputs.cashFlows())}
   * @param faceValue the summary's face value, or {@code null}
   * @param settlement the settlement date
   * @return true when {@link DerivedRepayment} may be asked
   */
  static boolean covers(
      YieldInputs inputs,
      ResolvedPayments resolved,
      @Nullable BigDecimal faceValue,
      LocalDate settlement) {
    return termsAllow(inputs.couponTerms(), faceValue)
        && datedRedemption(inputs.redemptionDate())
        && paymentsAllow(inputs, resolved, settlement);
  }

  /** Complete single-rate terms, no premium, the redemptions file read, nothing repaid yet. */
  private static boolean termsAllow(@Nullable CouponTerms terms, @Nullable BigDecimal faceValue) {
    if (terms == null || faceValue == null || faceValue.signum() <= 0) {
      return false;
    }
    BigDecimal original = terms.originalFaceValue();
    return terms.singleRate()
        && terms.couponRateStored()
        && !terms.perpetualOrStripped()
        && terms.redemptionTypeStored()
        && !terms.premiumStored()
        && original != null
        && faceValue.compareTo(original) == 0;
  }

  private static boolean datedRedemption(@Nullable LocalDate redemptionDate) {
    return redemptionDate != null && redemptionDate.getYear() <= LAST_DATED_YEAR;
  }

  private static boolean paymentsAllow(
      YieldInputs inputs, ResolvedPayments resolved, LocalDate settlement) {
    if (inputs.cashFlows().stream().anyMatch(f -> isKind(f, PaymentKind.PARTIAL_REDEMPTION))
        || resolved.keptAfter(settlement).stream().anyMatch(f -> isKind(f, PaymentKind.OTHER))
        || ScheduleEligibility.movedAfter(inputs, resolved, settlement)) {
      return false;
    }
    List<StoredCashFlow> due = resolved.dueAfter(settlement);
    List<StoredCashFlow> interest =
        due.stream().filter(f -> isKind(f, PaymentKind.INTEREST)).toList();
    boolean started =
        inputs.allotmentDate() != null
            || resolved.payments().stream()
                .anyMatch(
                    f ->
                        isKind(f, PaymentKind.INTEREST)
                            && !Objects.requireNonNull(f.dueDate()).isAfter(settlement));
    return due.stream().filter(f -> isKind(f, PaymentKind.FULL_REDEMPTION)).count() <= 1
        && started
        && !interest.isEmpty()
        && interest.stream().allMatch(f -> f.amount() != null && f.amount().signum() > 0);
  }

  private static boolean isKind(StoredCashFlow flow, PaymentKind kind) {
    return PaymentKind.of(flow.eventType()) == kind;
  }
}
