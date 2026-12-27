package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.RepaymentCode;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Step 8 of LLD section 24.3 (decision 0040): a day both passes refused is built on the one
 * repayment the published interest proves, when section 30 allows it. The derived payments run
 * through the second pass's checks like any others; stored cash flows are never changed. Pure.
 */
final class DerivedPayments {

  private static final String FULL_REDEMPTION = "Full Redemption";
  private static final String INTEREST = "Interest";

  private DerivedPayments() {}

  /**
   * Derives the repayment of a refused day.
   *
   * @param inputs the bond's stored inputs
   * @param resolved {@code ResolvedPayments.of(inputs.cashFlows())}
   * @param prices the summary whose face value is checked
   * @param settlement the settlement date
   * @param refused what the two passes gave
   * @return the cash flows on the derived payments, carrying the repayment; empty when the refusal
   *     stands
   */
  static Optional<YieldCashFlows.Checked> apply(
      YieldInputs inputs,
      ResolvedPayments resolved,
      YieldPrices prices,
      LocalDate settlement,
      YieldCashFlows.Checked refused) {
    YieldReason reason = refused.flows().reason();
    BigDecimal face = prices.faceValue();
    if ((reason != YieldReason.INCONSISTENT_SCHEDULE
            && reason != YieldReason.MISSING_FUTURE_AMOUNTS)
        || !RepaymentEligibility.covers(inputs, resolved, face, settlement)) {
      return Optional.empty();
    }
    CouponTerms terms = Objects.requireNonNull(inputs.couponTerms());
    Optional<DerivedRepayment.Repayment> derived =
        DerivedRepayment.derive(
            resolved.payments(),
            Objects.requireNonNull(face),
            terms,
            Objects.requireNonNull(inputs.redemptionDate()),
            inputs.allotmentDate(),
            settlement);
    if (derived.isEmpty()) {
      return Optional.empty();
    }
    DerivedRepayment.Repayment found = derived.get();
    RepaymentCode code = RepaymentCode.valueOf(found.code().name());
    ScheduleRepair.Repayment repayment =
        new ScheduleRepair.Repayment(
            found.dueDate(),
            code,
            found.principal(),
            code == RepaymentCode.PRINCIPAL_IN_INTEREST
                ? interestOn(resolved, found.dueDate()).amount()
                : found.published(),
            terms.largestRate());
    YieldCashFlows.Checked built =
        build(inputs, resolved, prices, settlement, repayment, found.finalCoupon());
    // A repayment on amounts for several bonds would leave the table's other rows as listed
    return !built.flows().scaled() && built.flows().reason() == null
        ? Optional.of(
            new YieldCashFlows.Checked(
                built
                    .flows()
                    .with(new ScheduleRepair(terms.frequency(), List.of(), null, repayment)),
                built.day(),
                built.rules()))
        : Optional.empty();
  }

  /**
   * Builds the cash flows of a repayment already derived: the face value repaid on its date, the
   * interest without any principal, and the final coupon the repayment row held.
   *
   * @param repayment the derived repayment, as stored
   * @param finalCoupon the coupon on a repayment row dated after the last interest, or {@code null}
   */
  static YieldCashFlows.Checked build(
      YieldInputs inputs,
      ResolvedPayments resolved,
      YieldPrices prices,
      LocalDate settlement,
      ScheduleRepair.Repayment repayment,
      @Nullable BigDecimal finalCoupon) {
    ResolvedPayments day = payments(resolved, settlement, repayment, finalCoupon);
    return new YieldCashFlows.Checked(
        YieldCashFlows.published(inputs, day, prices, settlement, ScheduleRules.SECOND),
        day,
        ScheduleRules.SECOND);
  }

  /**
   * The coupon the repayment row of a stored repayment held after the last interest date, as {@link
   * DerivedRepayment.Repayment#finalCoupon} reads it, so a stored repayment rebuilds the same set.
   */
  static @Nullable BigDecimal finalCouponOf(
      ResolvedPayments resolved, ScheduleRepair.Repayment repayment) {
    boolean interestThen =
        resolved.payments().stream()
            .filter(flow -> isKind(flow, PaymentKind.INTEREST))
            .anyMatch(flow -> !due(flow).isBefore(repayment.dueDate()));
    return interestThen ? null : repayment.published();
  }

  private static ResolvedPayments payments(
      ResolvedPayments resolved,
      LocalDate settlement,
      ScheduleRepair.Repayment repayment,
      @Nullable BigDecimal finalCoupon) {
    LocalDate date = repayment.dueDate();
    @Nullable StoredCashFlow row =
        resolved.dueAfter(settlement).stream()
            .filter(flow -> isKind(flow, PaymentKind.FULL_REDEMPTION))
            .findFirst()
            .orElse(null);
    List<StoredCashFlow> payments = new ArrayList<>(resolved.payments());
    payments.remove(row);
    StoredCashFlow source = row != null ? row : interestOn(resolved, date);
    if (repayment.code() == RepaymentCode.PRINCIPAL_IN_INTEREST) {
      StoredCashFlow interest = interestOn(resolved, date);
      payments.remove(interest);
      payments.add(
          copy(
              interest,
              INTEREST,
              date,
              Objects.requireNonNull(interest.amount()).subtract(repayment.principal())));
    }
    if (finalCoupon != null) {
      payments.add(copy(source, INTEREST, date, finalCoupon));
    }
    payments.add(copy(source, FULL_REDEMPTION, date, repayment.principal()));
    payments.sort(
        Comparator.comparing(DerivedPayments::due)
            .thenComparing(flow -> PaymentKind.of(flow.eventType())));
    FinalRedemption last = FinalRedemption.of(payments).orElse(null);
    return new ResolvedPayments(
        List.copyOf(payments), resolved.latestTie(), resolved.tiedRedemption(), last, last);
  }

  private static StoredCashFlow copy(
      StoredCashFlow source, String eventType, LocalDate date, BigDecimal amount) {
    return new StoredCashFlow(
        eventType, date, source.recordDate(), amount, null, source.firstRecordedAt());
  }

  private static StoredCashFlow interestOn(ResolvedPayments resolved, LocalDate date) {
    return resolved.payments().stream()
        .filter(flow -> isKind(flow, PaymentKind.INTEREST) && date.equals(flow.dueDate()))
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("No interest on the repayment date"));
  }

  private static boolean isKind(StoredCashFlow flow, PaymentKind kind) {
    return PaymentKind.of(flow.eventType()) == kind;
  }

  private static LocalDate due(StoredCashFlow flow) {
    return Objects.requireNonNull(flow.dueDate());
  }
}
