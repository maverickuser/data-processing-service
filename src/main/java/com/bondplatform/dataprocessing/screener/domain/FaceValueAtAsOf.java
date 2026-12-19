package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * What the redemptions due on or before the as-of date did to one bond's face value (LLD section
 * 20.12 step 7, decision 0016), as stored, so {@link OutstandingFaceValue} can choose a value.
 *
 * @param partialValue the face value followed through the partial redemptions alone, in date order:
 *     the last one's {@code new_face_value}, which may be negative as stored; {@code null} when it
 *     has none, or when no partial redemption is due
 * @param lastPartialOn the due date of the last partial redemption, or {@code null} when none is
 *     due
 * @param fullRedemptionOn the due date of the last full redemption, or {@code null} when none is
 *     due
 */
public record FaceValueAtAsOf(
    @Nullable BigDecimal partialValue,
    @Nullable LocalDate lastPartialOn,
    @Nullable LocalDate fullRedemptionOn) {

  /** No redemption due on or before the as-of date. */
  public static final FaceValueAtAsOf NONE = new FaceValueAtAsOf(null, null, null);

  /**
   * Returns this record after one more payment due on or before the as-of date, in payment order.
   * Never throws: an interest or other payment changes nothing, a partial redemption sets the
   * partial value to its new face value (known or not) and its date, and a full redemption sets
   * only its date.
   *
   * @param kind the payment's kind
   * @param dueDate the payment's due date
   * @param newFaceValue the payment's stored {@code new_face_value}, or {@code null}
   * @return the record after the payment
   */
  FaceValueAtAsOf after(PaymentKind kind, LocalDate dueDate, @Nullable BigDecimal newFaceValue) {
    return switch (kind) {
      case PARTIAL_REDEMPTION -> new FaceValueAtAsOf(newFaceValue, dueDate, fullRedemptionOn);
      case FULL_REDEMPTION -> new FaceValueAtAsOf(partialValue, lastPartialOn, dueDate);
      case INTEREST, OTHER -> this;
    };
  }
}
