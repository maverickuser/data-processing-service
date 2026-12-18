package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import org.jspecify.annotations.Nullable;

/**
 * The interest, principal and total of a payment or of a sum of payments, in rupees, exact (LLD
 * section 20.12). A part is {@code null} when it is not known.
 *
 * @param interest the interest, or {@code null} when the payment cannot be split
 * @param principal the face value repaid, or {@code null} when the payment cannot be split
 * @param total the whole payment, or {@code null} when its amount is not stored
 */
public record PaymentAmounts(
    @Nullable BigDecimal interest, @Nullable BigDecimal principal, @Nullable BigDecimal total) {

  /** Nothing paid: the sum of no payments. */
  public static final PaymentAmounts ZERO =
      new PaymentAmounts(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

  /** Returns these amounts times a whole number of bonds, exactly; unknown parts stay unknown. */
  public PaymentAmounts times(BigInteger quantity) {
    BigDecimal factor = new BigDecimal(quantity);
    return new PaymentAmounts(
        multiply(interest, factor), multiply(principal, factor), multiply(total, factor));
  }

  /** Returns the part-by-part sum; a part unknown on either side is unknown in the sum. */
  public PaymentAmounts plus(PaymentAmounts other) {
    return new PaymentAmounts(
        add(interest, other.interest), add(principal, other.principal), add(total, other.total));
  }

  private static @Nullable BigDecimal multiply(@Nullable BigDecimal value, BigDecimal factor) {
    return value == null ? null : value.multiply(factor);
  }

  private static @Nullable BigDecimal add(@Nullable BigDecimal left, @Nullable BigDecimal right) {
    return left == null || right == null ? null : left.add(right);
  }
}
