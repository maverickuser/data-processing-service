package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/**
 * Applies a stored repair to a bond's payment table (LLD section 28.4), so its rows and totals use
 * the coupons the yield used. Pure and stateless.
 */
public final class RepairedCashFlows {

  private RepairedCashFlows() {}

  /**
   * Applies the repair's adjustments due after the as-of date: an interest row takes the coupon,
   * else the full redemption row of that date does, else an interest row is inserted. An adjusted
   * total is the published total plus the coupon used less the published coupon; principal is
   * unchanged.
   *
   * @param table the table as published
   * @param repair the stored repair, or {@code null}
   * @param asOfDate the copy's as-of date
   * @return the table, unchanged without an adjustment to apply
   */
  public static CashFlowTable apply(
      CashFlowTable table, @Nullable ScheduleRepair repair, LocalDate asOfDate) {
    if (repair == null) {
      return table;
    }
    BigInteger factor = BigInteger.valueOf(table.quantity());
    List<CashFlowTable.Payment> payments = new ArrayList<>(table.payments());
    boolean changed = false;
    for (ScheduleRepair.Adjustment adjustment : repair.adjustments()) {
      if (!adjustment.dueDate().isAfter(asOfDate)) {
        continue;
      }
      changed = true;
      OptionalInt row = rowFor(payments, adjustment.dueDate());
      PaymentAmounts amounts;
      PaymentKind kind;
      if (row.isPresent()) {
        CashFlowTable.Payment published = payments.get(row.getAsInt());
        kind = published.kind();
        amounts = adjusted(published, adjustment);
      } else {
        kind = PaymentKind.INTEREST;
        amounts = new PaymentAmounts(adjustment.coupon(), BigDecimal.ZERO, adjustment.coupon());
      }
      CashFlowTable.Payment payment =
          new CashFlowTable.Payment(
              adjustment.dueDate(),
              kind,
              amounts,
              amounts.times(factor),
              PaymentRepair.of(adjustment, repair.frequency(), asOfDate));
      if (row.isPresent()) {
        payments.set(row.getAsInt(), payment);
      } else {
        payments.add(payment);
      }
    }
    if (!changed) {
      return table;
    }
    payments.sort(
        Comparator.comparing(CashFlowTable.Payment::dueDate)
            .thenComparing(CashFlowTable.Payment::kind));
    PaymentAmounts perBond = PaymentAmounts.ZERO;
    for (CashFlowTable.Payment payment : payments) {
      perBond = perBond.plus(payment.perBond());
    }
    return new CashFlowTable(
        table.quantity(), payments, perBond, perBond.times(factor), table.faceValueAtAsOf());
  }

  private static OptionalInt rowFor(List<CashFlowTable.Payment> payments, LocalDate dueDate) {
    for (PaymentKind kind : List.of(PaymentKind.INTEREST, PaymentKind.FULL_REDEMPTION)) {
      OptionalInt row =
          IntStream.range(0, payments.size())
              .filter(
                  index ->
                      payments.get(index).kind() == kind
                          && payments.get(index).dueDate().equals(dueDate))
              .findFirst();
      if (row.isPresent()) {
        return row;
      }
    }
    return OptionalInt.empty();
  }

  private static PaymentAmounts adjusted(
      CashFlowTable.Payment published, ScheduleRepair.Adjustment adjustment) {
    BigDecimal before = adjustment.published();
    BigDecimal total = published.perBond().total();
    if (total != null) {
      total = total.add(adjustment.coupon()).subtract(before == null ? BigDecimal.ZERO : before);
    } else if (published.kind() == PaymentKind.INTEREST) {
      total = adjustment.coupon();
    }
    return new PaymentAmounts(adjustment.coupon(), published.perBond().principal(), total);
  }
}
