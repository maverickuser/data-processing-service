package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A bond's future payments for a number of bonds (LLD section 20.12, decision 0014): every value
 * the site shows, worked out on the server so the browser only renders.
 *
 * @param quantity the number of bonds, 1 to {@link #MAX_QUANTITY}
 * @param payments the payments due after the as-of date, by due date then kind
 * @param totalPerBond the sum of every payment on one bond
 * @param totalForQuantity the sum of every payment on {@code quantity} bonds
 * @param faceValueAtAsOf what the redemptions due on or before the as-of date did to the face value
 *     (decision 0016); they are not listed
 */
public record CashFlowTable(
    int quantity,
    List<Payment> payments,
    PaymentAmounts totalPerBond,
    PaymentAmounts totalForQuantity,
    FaceValueAtAsOf faceValueAtAsOf) {

  /** The most bonds a table is worked out for. */
  public static final int MAX_QUANTITY = 10_000;

  /**
   * Checks the quantity and keeps an unmodifiable copy of the payments.
   *
   * @throws IllegalArgumentException if the quantity is outside 1 to {@link #MAX_QUANTITY}
   */
  public CashFlowTable {
    if (quantity < 1 || quantity > MAX_QUANTITY) {
      throw new IllegalArgumentException("Quantity must be 1 to " + MAX_QUANTITY);
    }
    payments = List.copyOf(payments);
  }

  /**
   * One future payment.
   *
   * @param dueDate the due date
   * @param kind what the payment is
   * @param perBond the payment on one bond
   * @param forQuantity the payment on the table's number of bonds
   * @param repair what the schedule repair did to it, or {@code null} as published
   */
  public record Payment(
      LocalDate dueDate,
      PaymentKind kind,
      PaymentAmounts perBond,
      PaymentAmounts forQuantity,
      @Nullable PaymentRepair repair) {

    /** Creates a payment as published. */
    public Payment(
        LocalDate dueDate, PaymentKind kind, PaymentAmounts perBond, PaymentAmounts forQuantity) {
      this(dueDate, kind, perBond, forQuantity, null);
    }
  }
}
