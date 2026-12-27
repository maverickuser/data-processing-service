package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The issue-level scaling of LLD section 24.3, step 5.0 (decision 0031): a schedule whose amounts
 * cover {@code factor} bonds. Its proofs divide nothing, so {@link #of} never throws.
 *
 * @param factor the whole number of bonds the amounts cover, above 5
 */
record IssueLevelScale(BigDecimal factor) {

  /** The working precision of section 24.6, for amounts not proven divisible. */
  static final MathContext PRECISION = new MathContext(25, RoundingMode.HALF_EVEN);

  /** The band's upper limit: a factor must be above it. */
  private static final BigDecimal BAND_LIMIT = BigDecimal.valueOf(5);

  /** The relative tolerance of the coupon cross-check, inclusive. */
  private static final BigDecimal COUPON_TOLERANCE = new BigDecimal("0.05");

  /**
   * Validates the factor.
   *
   * @throws IllegalArgumentException when the factor is not a whole number above 5
   */
  IssueLevelScale {
    Objects.requireNonNull(factor, "factor");
    if (factor.compareTo(BAND_LIMIT) <= 0 || factor.remainder(BigDecimal.ONE).signum() != 0) {
      throw new IllegalArgumentException("factor must be a whole number above 5: " + factor);
    }
  }

  /**
   * Returns the factor when the kept payments are proven issue-level: a kept full redemption, every
   * kept redemption amount known, a face value above 0, a coupon-paying non-cumulative bond with a
   * regular frequency, a whole factor {@code k = R ÷ face} above 5, every kept redemption a whole
   * number of paise per bond, and the first kept coupon {@code i} with {@code |i × m − k × face ×
   * c| ≤ 0.05 × k × face × c}.
   *
   * @param kept the kept payments of step 4
   * @param faceValue the summary's face value, or {@code null}
   * @param couponRate the coupon rate as a decimal, or {@code null}
   * @param frequency the bond's interest frequency, or {@code null}
   * @param cumulative whether the bond is cumulative at settlement (step 3)
   * @return the scale, or empty when not proven
   */
  static Optional<IssueLevelScale> of(
      List<StoredCashFlow> kept,
      @Nullable BigDecimal faceValue,
      @Nullable BigDecimal couponRate,
      @Nullable InterestFrequency frequency,
      boolean cumulative) {
    int perYear = frequency == null ? 0 : paymentsPerYear(frequency);
    if (cumulative
        || perYear == 0
        || faceValue == null
        || faceValue.signum() <= 0
        || couponRate == null
        || couponRate.signum() <= 0) {
      return Optional.empty();
    }
    BigDecimal total = BigDecimal.ZERO;
    boolean full = false;
    @Nullable BigDecimal coupon = null;
    for (StoredCashFlow flow : kept) {
      PaymentKind kind = PaymentKind.of(flow.eventType());
      BigDecimal amount = flow.amount();
      if (kind == PaymentKind.FULL_REDEMPTION || kind == PaymentKind.PARTIAL_REDEMPTION) {
        if (amount == null) {
          return Optional.empty();
        }
        full = full || kind == PaymentKind.FULL_REDEMPTION;
        total = total.add(amount);
      } else if (kind == PaymentKind.INTEREST
          && coupon == null
          && amount != null
          && amount.signum() > 0) {
        coupon = amount;
      }
    }
    if (!full || coupon == null || total.remainder(faceValue).signum() != 0) {
      return Optional.empty();
    }
    BigDecimal k = total.divideToIntegralValue(faceValue);
    if (k.compareTo(BAND_LIMIT) <= 0) {
      return Optional.empty();
    }
    for (StoredCashFlow flow : kept) {
      PaymentKind kind = PaymentKind.of(flow.eventType());
      if ((kind == PaymentKind.FULL_REDEMPTION || kind == PaymentKind.PARTIAL_REDEMPTION)
          && !divisibleToThePaisa(Objects.requireNonNull(flow.amount()), k)) {
        return Optional.empty();
      }
    }
    BigDecimal expected = k.multiply(faceValue).multiply(couponRate);
    BigDecimal difference = coupon.multiply(BigDecimal.valueOf(perYear)).subtract(expected).abs();
    if (difference.compareTo(COUPON_TOLERANCE.multiply(expected)) > 0) {
      return Optional.empty();
    }
    return Optional.of(new IssueLevelScale(k.stripTrailingZeros()));
  }

  /**
   * Returns whether repaid principal agrees with this factor (LLD section 24.3, step 5.0, second
   * pass (a); decision 0034): at least two repayments on different due dates, the latest leaving
   * the face value, every one with an amount above 0 and a new face value, each amount a whole
   * number of paise divisible by the factor, and each after the first equal to the factor times the
   * fall of the face value, so every later fall is above 0 and at least one real fall confirms the
   * factor.
   *
   * @param repaid the repaid or ex-interest redemptions, in date order
   * @param faceValue the summary's face value
   * @return true when every repayment agrees
   */
  boolean agreesWithRepaid(List<StoredCashFlow> repaid, BigDecimal faceValue) {
    if (repaid.size() < 2) {
      return false;
    }
    @Nullable LocalDate previousDue = null;
    @Nullable BigDecimal previousFace = null;
    for (StoredCashFlow flow : repaid) {
      BigDecimal amount = flow.amount();
      BigDecimal left = flow.newFaceValue();
      LocalDate due = Objects.requireNonNull(flow.dueDate());
      if (amount == null
          || amount.signum() <= 0
          || left == null
          || due.equals(previousDue)
          || !divisibleToThePaisa(amount, factor)
          || (previousFace != null
              && amount.compareTo(factor.multiply(previousFace.subtract(left))) != 0)) {
        return false;
      }
      previousDue = due;
      previousFace = left;
    }
    return previousFace != null && previousFace.compareTo(faceValue) == 0;
  }

  /**
   * Returns an amount on one bond: exact when the amount is a whole number of paise divisible by
   * the factor, otherwise the quotient at {@link #PRECISION}.
   *
   * @param amount a stored amount, or {@code null}
   * @return the scaled amount, or {@code null} for a missing one
   */
  @Nullable BigDecimal apply(@Nullable BigDecimal amount) {
    if (amount == null) {
      return null;
    }
    if (divisibleToThePaisa(amount, factor)) {
      return amount.movePointRight(2).divide(factor).movePointLeft(2);
    }
    return amount.divide(factor, PRECISION);
  }

  /** Whether an amount, in paise, is a whole number divisible by {@code k}. */
  private static boolean divisibleToThePaisa(BigDecimal amount, BigDecimal k) {
    BigDecimal paise = amount.movePointRight(2);
    return paise.remainder(BigDecimal.ONE).signum() == 0 && paise.remainder(k).signum() == 0;
  }

  /** The number of payments a year of a regular frequency, or 0 for any other. */
  private static int paymentsPerYear(InterestFrequency frequency) {
    return switch (frequency) {
      case MONTHLY -> 12;
      case QUARTERLY -> 4;
      case HALF_YEARLY -> 2;
      case YEARLY -> 1;
      case AT_MATURITY, OTHER -> 0;
    };
  }
}
