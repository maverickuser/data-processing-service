package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.AdjustmentCode;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The second pass of LLD section 24.3 over a day the standard pass refused (decision 0034): the
 * implausible redemption record dates ignored, the redemption read as the face value where proven,
 * then the same checks under {@link ScheduleRules#SECOND}. Pure.
 */
final class SecondPass {

  private SecondPass() {}

  /**
   * Builds a refused day again.
   *
   * @param inputs the bond's stored inputs
   * @param resolved {@code ResolvedPayments.of(inputs.cashFlows())}
   * @param prices the summary whose face value is checked
   * @param settlement the settlement date
   * @param close the close price bounding a redemption read as the face value, or {@code null} to
   *     skip that bound (a day assessed without a price)
   * @return the second pass's cash flows or reason, or empty when the standard refusal stands
   */
  static Optional<YieldCashFlows.Checked> check(
      YieldInputs inputs,
      ResolvedPayments resolved,
      YieldPrices prices,
      LocalDate settlement,
      @Nullable BigDecimal close) {
    BigDecimal face = prices.faceValue();
    ResolvedPayments dated = resolved.withoutImplausibleRecordDates();
    Optional<ResolvedPayments> unit = UnitRedemption.read(inputs, dated, face, close, settlement);
    ResolvedPayments read = unit.orElse(dated);
    YieldCashFlows.Checked second =
        YieldCashFlows.checked(inputs, read, prices, settlement, ScheduleRules.SECOND);
    if (second.flows().reason() != null) {
      return Optional.of(second);
    }
    // A record date was ignored and more than the face value is redeemed: only the coupon the
    // bond's terms prove explains the excess.
    if (!dated.equals(resolved)
        && redeemsAboveFace(inputs, read, face, settlement)
        && !correctedRedemptionCoupon(second.flows().scheduleRepair(), read)) {
      return Optional.empty();
    }
    return Optional.of(
        unit.isPresent() ? second.asUnitRedemption(reading(inputs, dated, face)) : second);
  }

  /** How the one redemption was read as the face value, for the table to say and show. */
  private static ScheduleRepair.PerBond reading(
      YieldInputs inputs, ResolvedPayments listed, @Nullable BigDecimal face) {
    StoredCashFlow redemption =
        listed.payments().stream()
            .filter(flow -> PaymentKind.of(flow.eventType()) == PaymentKind.FULL_REDEMPTION)
            .findFirst()
            .orElseThrow();
    BigDecimal published = Objects.requireNonNull(redemption.amount());
    BigDecimal principal = Objects.requireNonNull(face);
    return new ScheduleRepair.PerBond(
        ScheduleRepair.PerBondCode.REDEMPTION_PER_BOND,
        published.divideToIntegralValue(principal),
        principal,
        Objects.requireNonNull(inputs.couponRate()).movePointRight(2),
        redemption.dueDate(),
        published,
        listed.movedRedemptions(inputs.cashFlows()));
  }

  /** Whether the final date repays more than the face value, or that cannot be told. */
  private static boolean redeemsAboveFace(
      YieldInputs inputs, ResolvedPayments read, @Nullable BigDecimal face, LocalDate settlement) {
    FinalRedemption last = read.finalRedemption();
    if (face == null || last == null) {
      return true;
    }
    BigDecimal redeemed = BigDecimal.ZERO;
    for (StoredCashFlow flow :
        AccrualTimeline.of(inputs, read, ScheduleRules.SECOND)
            .resolvedAt(settlement, face)
            .payments()) {
      PaymentKind kind = PaymentKind.of(flow.eventType());
      if ((kind == PaymentKind.FULL_REDEMPTION || kind == PaymentKind.PARTIAL_REDEMPTION)
          && last.dueDate().equals(flow.dueDate())
          && flow.amount() != null) {
        redeemed = redeemed.add(flow.amount());
      }
    }
    return redeemed.compareTo(face) > 0;
  }

  /** Whether the schedule check split a coupon out of the final redemption (section 28.3). */
  private static boolean correctedRedemptionCoupon(
      @Nullable ScheduleRepair repair, ResolvedPayments read) {
    LocalDate last = Objects.requireNonNull(read.finalRedemption()).dueDate();
    return repair != null
        && repair.adjustments().stream()
            .anyMatch(
                adjustment ->
                    adjustment.code() == AdjustmentCode.FINAL_COUPON_PRORATED
                        && adjustment.dueDate().equals(last));
  }
}
