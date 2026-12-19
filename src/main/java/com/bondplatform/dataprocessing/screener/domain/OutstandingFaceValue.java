package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The face value of one bond on the as-of date, in rupees, exact as stored, and the rule that gave
 * it (LLD section 20.12, decision 0016, AC-1).
 *
 * @param value the face value; never negative
 * @param basis the rule that gave it
 * @param changedOn the due date of the redemption that set it, or {@code null} for {@link
 *     FaceValueBasis#ORIGINAL_FACE_VALUE} and {@link FaceValueBasis#LAST_TRADE}
 */
public record OutstandingFaceValue(
    BigDecimal value, FaceValueBasis basis, @Nullable LocalDate changedOn) {

  /**
   * Checks the value.
   *
   * @throws IllegalArgumentException when the value is negative
   */
  public OutstandingFaceValue {
    Objects.requireNonNull(value, "value");
    Objects.requireNonNull(basis, "basis");
    if (value.signum() < 0) {
      throw new IllegalArgumentException("An outstanding face value is never negative");
    }
  }

  /**
   * Takes the first rule of LLD section 20.12 that gives a value:
   *
   * <ol>
   *   <li>a full redemption due on or before the as-of date of a matured row gives 0; for a row
   *       that is not matured it is passed over (owner answer G2-R2);
   *   <li>a partial redemption due on or before the as-of date gives the partial value when it is
   *       known and not negative;
   *   <li>with no partial redemption due, the original face value;
   *   <li>the last trade's face value;
   *   <li>otherwise none.
   * </ol>
   *
   * <p>A partial redemption due without a usable new face value makes the original face value out
   * of date, so rule 3 is skipped (owner answer G2-OQ-1). Never throws.
   *
   * @param atAsOf the redemptions due on or before the as-of date, from {@link CashFlowTable}
   * @param matured whether the copy's row is matured
   * @param originalFaceValue the stored {@code original_face_value}, or {@code null}
   * @param lastTradeFaceValue the latest BSE summary's face value, or {@code null}
   * @return the outstanding face value, or {@code null} when no rule gives one
   */
  public static @Nullable OutstandingFaceValue resolve(
      FaceValueAtAsOf atAsOf,
      boolean matured,
      @Nullable BigDecimal originalFaceValue,
      @Nullable BigDecimal lastTradeFaceValue) {
    LocalDate fullRedemptionOn = atAsOf.fullRedemptionOn();
    if (matured && fullRedemptionOn != null) {
      return new OutstandingFaceValue(
          BigDecimal.ZERO, FaceValueBasis.FULL_REDEMPTION, fullRedemptionOn);
    }
    LocalDate lastPartialOn = atAsOf.lastPartialOn();
    BigDecimal partialValue = atAsOf.partialValue();
    if (lastPartialOn != null) {
      if (partialValue != null && partialValue.signum() >= 0) {
        return new OutstandingFaceValue(
            partialValue, FaceValueBasis.PARTIAL_REDEMPTION, lastPartialOn);
      }
    } else if (isUsable(originalFaceValue)) {
      return new OutstandingFaceValue(
          Objects.requireNonNull(originalFaceValue), FaceValueBasis.ORIGINAL_FACE_VALUE, null);
    }
    return isUsable(lastTradeFaceValue)
        ? new OutstandingFaceValue(
            Objects.requireNonNull(lastTradeFaceValue), FaceValueBasis.LAST_TRADE, null)
        : null;
  }

  /** Whether a stored face value can be shown; the database refuses negative ones anyway. */
  private static boolean isUsable(@Nullable BigDecimal faceValue) {
    return faceValue != null && faceValue.signum() >= 0;
  }
}
