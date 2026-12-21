package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Works out a bond's future payments from its scheduled cash flows (LLD section 20.12, decision
 * 0014). Pure and stateless.
 *
 * <p>NSDL's scheduled list gives each payment on one bond. A partial or full redemption's amount
 * includes the period's interest, so the principal is split out by following the face value: it
 * starts at the original face value, and each partial redemption sets it to its new face value.
 * NSDL's interest list is not read: its amounts are not per bond.
 */
public final class CashFlowScheduler {

  private static final Comparator<StoredCashFlow> BY_DATE_AND_KIND =
      Comparator.comparing((StoredCashFlow flow) -> Objects.requireNonNull(flow.dueDate()))
          .thenComparing(flow -> PaymentKind.of(flow.eventType()));

  private CashFlowScheduler() {}

  /**
   * Builds the table.
   *
   * <p>Entries without a due date are ignored. When an entry was stored again for the same event
   * type and due date (NSDL revised it), the one recorded last counts. Payments due after the as-of
   * date are listed; earlier ones only move the face value, and their redemptions are recorded in
   * the table's {@link FaceValueAtAsOf} (decision 0016). For each payment:
   *
   * <ul>
   *   <li>{@code INTEREST}: all interest.
   *   <li>{@code PARTIAL_REDEMPTION}: principal is the face value before it less its new face
   *       value; interest is the rest of the amount.
   *   <li>{@code FULL_REDEMPTION}: principal is the face value before it, which then becomes 0;
   *       interest is the rest of the amount.
   *   <li>{@code OTHER}: total only.
   * </ul>
   *
   * <p>A payment whose principal cannot be worked out, or exceeds its amount, keeps its total with
   * no split, and a payment without an amount has no total. A sum is unknown where any payment's
   * part is.
   *
   * @param flows the bond's scheduled cash flows, in any order
   * @param originalFaceValue the bond's original face value, or {@code null} when not stored
   * @param asOfDate the copy's as-of date
   * @param quantity the number of bonds, 1 to {@link CashFlowTable#MAX_QUANTITY}
   * @return the table
   * @throws IllegalArgumentException if the quantity is out of range
   */
  public static CashFlowTable schedule(
      List<StoredCashFlow> flows,
      @Nullable BigDecimal originalFaceValue,
      LocalDate asOfDate,
      int quantity) {
    if (quantity < 1 || quantity > CashFlowTable.MAX_QUANTITY) {
      throw new IllegalArgumentException("Quantity must be 1 to " + CashFlowTable.MAX_QUANTITY);
    }
    BigInteger factor = BigInteger.valueOf(quantity);
    @Nullable BigDecimal faceValue = originalFaceValue;
    List<CashFlowTable.Payment> payments = new ArrayList<>();
    PaymentAmounts perBond = PaymentAmounts.ZERO;
    FaceValueAtAsOf atAsOf = FaceValueAtAsOf.NONE;
    for (StoredCashFlow flow : latestPerEvent(flows)) {
      LocalDate dueDate = Objects.requireNonNull(flow.dueDate());
      PaymentKind kind = PaymentKind.of(flow.eventType());
      @Nullable BigDecimal principal = principal(kind, faceValue, flow.newFaceValue());
      faceValue = faceValueAfter(kind, faceValue, flow.newFaceValue());
      if (!dueDate.isAfter(asOfDate)) {
        atAsOf = atAsOf.after(kind, dueDate, flow.newFaceValue());
        continue;
      }
      PaymentAmounts amounts = split(kind, flow.amount(), principal);
      payments.add(new CashFlowTable.Payment(dueDate, kind, amounts, amounts.times(factor)));
      perBond = perBond.plus(amounts);
    }
    return new CashFlowTable(quantity, payments, perBond, perBond.times(factor), atAsOf);
  }

  /**
   * Returns the entries with a due date, the last recorded per event type (trimmed, case ignored)
   * and due date, in payment order (by date, then {@link PaymentKind}). This is the rule of the
   * cash-flow table, shared with the bond yield (LLD section 24.3).
   *
   * @param flows a bond's scheduled cash flows, in any order
   * @return the entries, each with its kind, amount, record date and recording time; never null
   */
  public static List<StoredCashFlow> latestPerEvent(List<StoredCashFlow> flows) {
    Map<String, StoredCashFlow> latest = new LinkedHashMap<>();
    for (StoredCashFlow flow : flows) {
      if (flow.dueDate() == null) {
        continue;
      }
      String key = normalized(flow.eventType()) + "|" + flow.dueDate();
      StoredCashFlow kept = latest.get(key);
      if (kept == null || !flow.firstRecordedAt().isBefore(kept.firstRecordedAt())) {
        latest.put(key, flow);
      }
    }
    List<StoredCashFlow> ordered = new ArrayList<>(latest.values());
    ordered.sort(BY_DATE_AND_KIND);
    return ordered;
  }

  private static String normalized(@Nullable String eventType) {
    return eventType == null ? "" : eventType.strip().toUpperCase(Locale.ROOT);
  }

  private static @Nullable BigDecimal principal(
      PaymentKind kind, @Nullable BigDecimal faceValue, @Nullable BigDecimal newFaceValue) {
    return switch (kind) {
      case INTEREST -> BigDecimal.ZERO;
      case PARTIAL_REDEMPTION -> {
        if (faceValue == null || newFaceValue == null) {
          yield null;
        }
        BigDecimal repaid = faceValue.subtract(newFaceValue);
        // A redemption that repays nothing is not told apart: it is likely a stored entry NSDL has
        // since moved to another date, and calling its whole amount interest would inflate totals
        yield repaid.signum() <= 0 ? null : repaid;
      }
      case FULL_REDEMPTION -> faceValue == null || faceValue.signum() <= 0 ? null : faceValue;
      case OTHER -> null;
    };
  }

  private static @Nullable BigDecimal faceValueAfter(
      PaymentKind kind, @Nullable BigDecimal faceValue, @Nullable BigDecimal newFaceValue) {
    return switch (kind) {
      case PARTIAL_REDEMPTION -> newFaceValue;
      case FULL_REDEMPTION -> BigDecimal.ZERO;
      case INTEREST, OTHER -> faceValue;
    };
  }

  private static PaymentAmounts split(
      PaymentKind kind, @Nullable BigDecimal amount, @Nullable BigDecimal principal) {
    if (amount == null) {
      return new PaymentAmounts(null, null, null);
    }
    if (kind == PaymentKind.OTHER || principal == null || principal.compareTo(amount) > 0) {
      return new PaymentAmounts(null, null, amount);
    }
    return new PaymentAmounts(amount.subtract(principal), principal, amount);
  }
}
