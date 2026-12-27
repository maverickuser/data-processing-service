package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/**
 * Applies a stored repair to a bond's payment table (LLD sections 28.4 and 30.4), so its rows and
 * totals use the figures the yield used. Pure and stateless.
 */
public final class RepairedCashFlows {

  private RepairedCashFlows() {}

  /**
   * Applies the repair's adjustments due after the as-of date: an interest row takes the coupon,
   * else the full redemption row of that date does, else an interest row is inserted. An adjusted
   * total is the published total plus the coupon used less the published coupon; principal is
   * unchanged. A derived repayment due after the as-of date puts the principal on its date.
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
    ScheduleRepair.PerBond perBond = repair.perBond();
    if (perBond != null) {
      changed = showForOneBond(payments, perBond, factor);
    }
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
      put(payments, row, payment);
    }
    ScheduleRepair.Repayment repayment = repair.repayment();
    if (repayment != null && repayment.dueDate().isAfter(asOfDate)) {
      changed = true;
      if (repayment.code() == ScheduleRepair.RepaymentCode.PRINCIPAL_IN_INTEREST) {
        moveOutOfInterest(payments, repayment, factor);
      } else {
        addPrincipal(payments, repayment, factor);
      }
    }
    if (!changed) {
      return table;
    }
    payments.sort(
        Comparator.comparing(CashFlowTable.Payment::dueDate)
            .thenComparing(CashFlowTable.Payment::kind));
    PaymentAmounts total = PaymentAmounts.ZERO;
    for (CashFlowTable.Payment payment : payments) {
      total = total.plus(payment.perBond());
    }
    return new CashFlowTable(
        table.quantity(), payments, total, total.times(factor), table.faceValueAtAsOf());
  }

  /**
   * Shows amounts NSDL lists for several bonds for one (decision 0034): the one redemption as the
   * face value, or every payment divided by the number of bonds. A redemption so read is all
   * principal, which the proof behind it requires: the amounts are whole multiples of the face
   * value.
   *
   * @return whether any row changed
   */
  private static boolean showForOneBond(
      List<CashFlowTable.Payment> payments, ScheduleRepair.PerBond perBond, BigInteger factor) {
    // An entry NSDL has since moved is not paid again: the yield counts only the later one
    boolean changed =
        payments.removeIf(
            payment ->
                perBond
                    .moved()
                    .contains(new ScheduleRepair.Moved(payment.dueDate(), payment.kind())));
    for (int index = 0; index < payments.size(); index++) {
      CashFlowTable.Payment published = payments.get(index);
      PaymentAmounts amounts;
      if (perBond.code() == ScheduleRepair.PerBondCode.AMOUNTS_PER_BOND) {
        amounts = divided(published, perBond.units());
      } else if (published.kind() == PaymentKind.FULL_REDEMPTION
          && published.dueDate().equals(perBond.dueDate())) {
        amounts = new PaymentAmounts(BigDecimal.ZERO, perBond.principal(), perBond.principal());
      } else {
        continue;
      }
      payments.set(
          index,
          new CashFlowTable.Payment(
              published.dueDate(),
              published.kind(),
              amounts,
              amounts.times(factor),
              PaymentRepair.of(perBond, published.perBond().total())));
      changed = true;
    }
    return changed;
  }

  /** One bond's share of a row listed for several, exact to the paisa or rounded half-even. */
  private static PaymentAmounts divided(CashFlowTable.Payment published, BigDecimal units) {
    BigDecimal listed = published.perBond().total();
    if (listed == null) {
      return new PaymentAmounts(null, null, null);
    }
    BigDecimal share = listed.divide(units, 2, RoundingMode.HALF_EVEN);
    return switch (published.kind()) {
      case INTEREST -> new PaymentAmounts(share, BigDecimal.ZERO, share);
      case PARTIAL_REDEMPTION, FULL_REDEMPTION -> new PaymentAmounts(BigDecimal.ZERO, share, share);
      case OTHER -> new PaymentAmounts(null, null, share);
    };
  }

  /**
   * N2: the last interest payment shows the principal apart from its coupon, its total unchanged. A
   * full redemption listed on the same date is the same principal, so it is not listed twice.
   */
  private static void moveOutOfInterest(
      List<CashFlowTable.Payment> payments, ScheduleRepair.Repayment repayment, BigInteger factor) {
    LocalDate date = repayment.dueDate();
    rowFor(payments, date, PaymentKind.FULL_REDEMPTION).ifPresent(index -> payments.remove(index));
    BigDecimal total = Objects.requireNonNull(repayment.published());
    PaymentAmounts amounts =
        new PaymentAmounts(total.subtract(repayment.principal()), repayment.principal(), total);
    put(
        payments,
        rowFor(payments, date, PaymentKind.INTEREST),
        new CashFlowTable.Payment(
            date,
            PaymentKind.INTEREST,
            amounts,
            amounts.times(factor),
            PaymentRepair.of(repayment, false)));
  }

  /**
   * N1: the full redemption row of the date, inserted when there is none, repays the face value. A
   * coupon NSDL wrote there instead shows as interest, unless the date's interest row lists it.
   */
  private static void addPrincipal(
      List<CashFlowTable.Payment> payments, ScheduleRepair.Repayment repayment, BigInteger factor) {
    LocalDate date = repayment.dueDate();
    OptionalInt row = rowFor(payments, date, PaymentKind.FULL_REDEMPTION);
    BigDecimal interest = BigDecimal.ZERO;
    boolean principalPublished = false;
    if (row.isPresent()) {
      PaymentAmounts published = payments.get(row.getAsInt()).perBond();
      BigDecimal principal = published.principal();
      // An amount just under the face value is not split, yet NSDL did list the repayment
      principalPublished =
          repayment.listsRepayment() || (principal != null && principal.signum() > 0);
      BigDecimal total = published.total();
      // Within a rupee of the face value the amount is the repayment itself (LLD section 30.2)
      if (total != null
          && total.subtract(repayment.principal()).abs().compareTo(BigDecimal.ONE) > 0
          && rowFor(payments, date, PaymentKind.INTEREST).isEmpty()) {
        interest = total;
      }
    }
    PaymentAmounts amounts =
        new PaymentAmounts(interest, repayment.principal(), interest.add(repayment.principal()));
    put(
        payments,
        row,
        new CashFlowTable.Payment(
            date,
            PaymentKind.FULL_REDEMPTION,
            amounts,
            amounts.times(factor),
            PaymentRepair.of(repayment, principalPublished)));
  }

  private static void put(
      List<CashFlowTable.Payment> payments, OptionalInt row, CashFlowTable.Payment payment) {
    if (row.isPresent()) {
      payments.set(row.getAsInt(), payment);
    } else {
      payments.add(payment);
    }
  }

  private static OptionalInt rowFor(List<CashFlowTable.Payment> payments, LocalDate dueDate) {
    OptionalInt interest = rowFor(payments, dueDate, PaymentKind.INTEREST);
    return interest.isPresent() ? interest : rowFor(payments, dueDate, PaymentKind.FULL_REDEMPTION);
  }

  private static OptionalInt rowFor(
      List<CashFlowTable.Payment> payments, LocalDate dueDate, PaymentKind kind) {
    return IntStream.range(0, payments.size())
        .filter(
            index ->
                payments.get(index).kind() == kind && payments.get(index).dueDate().equals(dueDate))
        .findFirst();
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
