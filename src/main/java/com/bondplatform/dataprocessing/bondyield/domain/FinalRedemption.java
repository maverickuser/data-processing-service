package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * A bond's one final redemption (LLD section 24.3, step 2a; decision 0031): its latest {@code
 * FULL_REDEMPTION}, or with none its latest {@code PARTIAL_REDEMPTION}. It reads no face value.
 *
 * @param dueDate the final redemption's due date
 * @param kind {@link PaymentKind#FULL_REDEMPTION} or {@link PaymentKind#PARTIAL_REDEMPTION}
 */
record FinalRedemption(LocalDate dueDate, PaymentKind kind) {

  /** The tolerance per kept partial redemption, in rupees per bond. */
  private static final BigDecimal TOLERANCE_PER_PARTIAL = new BigDecimal("0.01");

  /**
   * Validates the components.
   *
   * @throws IllegalArgumentException when the kind is not a redemption
   */
  FinalRedemption {
    Objects.requireNonNull(dueDate, "dueDate");
    if (kind != PaymentKind.FULL_REDEMPTION && kind != PaymentKind.PARTIAL_REDEMPTION) {
      throw new IllegalArgumentException("kind must be a redemption: " + kind);
    }
  }

  /**
   * Returns the final redemption of a set of payments.
   *
   * @param payments payments in any order; those without a due date are ignored
   * @return the latest full redemption, otherwise the latest partial redemption, otherwise empty
   */
  static Optional<FinalRedemption> of(List<StoredCashFlow> payments) {
    return latest(payments, PaymentKind.FULL_REDEMPTION)
        .or(() -> latest(payments, PaymentKind.PARTIAL_REDEMPTION));
  }

  /** Returns the latest payment of one kind as a final redemption, or empty. */
  private static Optional<FinalRedemption> latest(List<StoredCashFlow> payments, PaymentKind kind) {
    return payments.stream()
        .filter(flow -> flow.dueDate() != null && PaymentKind.of(flow.eventType()) == kind)
        .map(flow -> Objects.requireNonNull(flow.dueDate()))
        .max(LocalDate::compareTo)
        .map(date -> new FinalRedemption(date, kind));
  }

  /**
   * Returns whether this partial final redemption is confirmed for one summary (LLD section 24.3,
   * step 5.3, conditions (a) to (d)): the kept payments hold no full redemption, every kept partial
   * redemption has an amount, the face value is above 0, the running total of the kept partial
   * totals in due-date order first reaches {@code face − t} exactly on this due date and is there
   * at most {@code face + t}, {@code t} being ₹0.01 times the number of kept partial redemptions,
   * and the step 1 final redemption equals this one. Exact {@link BigDecimal}, bounds inclusive.
   *
   * @param kept the kept payments of step 4
   * @param faceValue the summary's face value, or {@code null}
   * @param stepOneFinal the final redemption over the step 1 payments, or {@code null}
   * @return true when confirmed; always false for a full redemption
   */
  boolean partialConfirmedBy(
      List<StoredCashFlow> kept,
      @Nullable BigDecimal faceValue,
      @Nullable FinalRedemption stepOneFinal) {
    if (kind != PaymentKind.PARTIAL_REDEMPTION
        || !equals(stepOneFinal)
        || faceValue == null
        || faceValue.signum() <= 0) {
      return false;
    }
    Map<LocalDate, BigDecimal> totals = new TreeMap<>();
    int partials = 0;
    for (StoredCashFlow flow : kept) {
      PaymentKind flowKind = PaymentKind.of(flow.eventType());
      if (flowKind == PaymentKind.FULL_REDEMPTION) {
        return false;
      }
      if (flowKind == PaymentKind.PARTIAL_REDEMPTION) {
        if (flow.amount() == null || flow.dueDate() == null) {
          return false;
        }
        totals.merge(flow.dueDate(), flow.amount(), BigDecimal::add);
        partials++;
      }
    }
    BigDecimal tolerance = TOLERANCE_PER_PARTIAL.multiply(BigDecimal.valueOf(partials));
    BigDecimal lower = faceValue.subtract(tolerance);
    BigDecimal running = BigDecimal.ZERO;
    for (Map.Entry<LocalDate, BigDecimal> entry : totals.entrySet()) {
      running = running.add(entry.getValue());
      if (running.compareTo(lower) >= 0) {
        return entry.getKey().equals(dueDate) && running.compareTo(faceValue.add(tolerance)) <= 0;
      }
    }
    return false;
  }
}
