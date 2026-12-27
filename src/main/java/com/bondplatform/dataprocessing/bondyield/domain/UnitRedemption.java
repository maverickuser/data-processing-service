package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The redemption read as the face value (LLD section 24.3, step 5.0, second pass (b); decision
 * 0034): coupons stored for one bond and the one redemption for {@code k} bonds. Every proof must
 * hold; none divides.
 */
final class UnitRedemption {

  /** A factor must be above the face-value band's upper limit. */
  private static final BigDecimal BAND_LIMIT = BigDecimal.valueOf(5);

  private static final BigDecimal COUPON_TOLERANCE = new BigDecimal("0.05");
  private static final BigDecimal DAYS_IN_YEAR = BigDecimal.valueOf(365);
  private static final BigDecimal LOWEST_PRICE = new BigDecimal("0.5");
  private static final BigDecimal HIGHEST_PRICE = new BigDecimal("1.5");

  private UnitRedemption() {}

  /**
   * Returns the payments with the redemption replaced by the face value, when proven.
   *
   * @param inputs the bond's stored inputs
   * @param payments the second pass's resolved payments
   * @param face the summary's face value, or {@code null}
   * @param close the close price, or {@code null} to skip the price bound
   * @param settlement the settlement date
   * @return the replaced payments, or empty when not proven
   */
  static Optional<ResolvedPayments> read(
      YieldInputs inputs,
      ResolvedPayments payments,
      @Nullable BigDecimal face,
      @Nullable BigDecimal close,
      LocalDate settlement) {
    BigDecimal rate = inputs.couponRate();
    if (face == null
        || face.signum() <= 0
        || rate == null
        || rate.signum() <= 0
        || !priceIsPlausible(close, face)) {
      return Optional.empty();
    }
    List<StoredCashFlow> redemptions =
        payments.payments().stream().filter(UnitRedemption::isRedemption).toList();
    if (redemptions.size() != 1) {
      return Optional.empty();
    }
    StoredCashFlow redemption = redemptions.getFirst();
    BigDecimal amount = redemption.amount();
    if (PaymentKind.of(redemption.eventType()) != PaymentKind.FULL_REDEMPTION
        || amount == null
        || !payments.keptAfter(settlement).contains(redemption)
        || amount.compareTo(face.multiply(BAND_LIMIT)) <= 0
        || amount.remainder(face).signum() != 0
        || !hasKeptCouponNear(payments, redemption, settlement)
        || !couponsAreOfOneBond(payments.coupons(), face.multiply(rate), inputs.allotmentDate())) {
      return Optional.empty();
    }
    ResolvedPayments replaced = payments.withAmount(redemption, face);
    AccrualTimeline before = AccrualTimeline.of(inputs, payments, ScheduleRules.SECOND);
    AccrualTimeline after = AccrualTimeline.of(inputs, replaced, ScheduleRules.SECOND);
    // Not issue-level as a whole, and not cumulative on either reading of the redemption.
    if (before.scaleAt(settlement, face).isPresent()
        || before.cumulativeAt(settlement)
        || after.cumulativeAt(settlement)) {
      return Optional.empty();
    }
    return Optional.of(replaced);
  }

  /**
   * Whether a coupon still to be received falls within the second pass's redemption tolerance of
   * the redemption; without one nothing ties the coupons of one bond to this repayment.
   */
  private static boolean hasKeptCouponNear(
      ResolvedPayments payments, StoredCashFlow redemption, LocalDate settlement) {
    LocalDate repaid = Objects.requireNonNull(redemption.dueDate());
    List<StoredCashFlow> kept = payments.keptAfter(settlement);
    return payments.coupons().stream()
        .filter(kept::contains)
        .anyMatch(
            coupon ->
                Math.abs(ChronoUnit.DAYS.between(Objects.requireNonNull(coupon.dueDate()), repaid))
                    <= ScheduleRules.SECOND.redemptionToleranceDays());
  }

  private static boolean isRedemption(StoredCashFlow flow) {
    PaymentKind kind = PaymentKind.of(flow.eventType());
    return kind == PaymentKind.FULL_REDEMPTION || kind == PaymentKind.PARTIAL_REDEMPTION;
  }

  /** Whether the close is from 0.5 to 1.5 times face, or there is none to bound by. */
  static boolean priceIsPlausible(@Nullable BigDecimal close, BigDecimal face) {
    return close == null
        || (close.compareTo(face.multiply(LOWEST_PRICE)) >= 0
            && close.compareTo(face.multiply(HIGHEST_PRICE)) <= 0);
  }

  /**
   * Whether there is a coupon and every one, past ones included, is within 5% of the yearly coupon
   * of one bond times its days over 365: {@code |a × 365 − y × days| ≤ 0.05 × y × days}.
   */
  private static boolean couponsAreOfOneBond(
      List<StoredCashFlow> coupons, BigDecimal yearly, @Nullable LocalDate allotmentDate) {
    @Nullable LocalDate start = allotmentDate;
    for (StoredCashFlow coupon : coupons) {
      LocalDate due = Objects.requireNonNull(coupon.dueDate());
      BigDecimal amount = coupon.amount();
      if (amount == null || start == null || !start.isBefore(due)) {
        return false;
      }
      BigDecimal expected =
          yearly.multiply(BigDecimal.valueOf(ChronoUnit.DAYS.between(start, due)));
      if (amount
              .multiply(DAYS_IN_YEAR)
              .subtract(expected)
              .abs()
              .compareTo(COUPON_TOLERANCE.multiply(expected))
          > 0) {
        return false;
      }
      start = due;
    }
    return !coupons.isEmpty();
  }
}
