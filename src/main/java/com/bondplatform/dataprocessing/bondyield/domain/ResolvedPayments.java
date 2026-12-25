package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.CashFlowScheduler;
import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A bond's payments after moved ones are resolved (LLD section 24.3, steps 1 and 2). NSDL moves a
 * payment by a few days and leaves its old entry stored, so payments of one kind fewer than 15 days
 * apart form a cluster of which only the one recorded last stays.
 *
 * @param payments the resolved payments in payment order, each with a due date
 * @param tied whether two payments of one cluster share the latest recording time, so none can be
 *     told to be the current one
 * @param finalRedemption {@link FinalRedemption#of} over the resolved payments (step 2a), or {@code
 *     null}: the final redemption every later rule reads (decision 0031)
 * @param exemptionFinalRedemption {@link FinalRedemption#of} over the step 1 payments, or {@code
 *     null}: the one the cluster exemption of step 2 reads, and condition (d) of step 5.3
 */
record ResolvedPayments(
    List<StoredCashFlow> payments,
    boolean tied,
    @Nullable FinalRedemption finalRedemption,
    @Nullable FinalRedemption exemptionFinalRedemption) {

  /** Payments of one kind this close or closer are one moved payment. */
  private static final long CLUSTER_GAP_DAYS = 15;

  /**
   * Resolves a bond's stored cash flows, over all payments and before settlement or record dates
   * are looked at.
   *
   * @param flows the bond's {@code SCHEDULE} cash flows, in any order
   * @return the resolved payments; a tie is flagged, the first of its payments kept
   */
  static ResolvedPayments of(List<StoredCashFlow> flows) {
    List<StoredCashFlow> latest = CashFlowScheduler.latestPerEvent(flows);
    @Nullable FinalRedemption exemption = FinalRedemption.of(latest).orElse(null);
    Map<PaymentKind, List<StoredCashFlow>> byKind = new EnumMap<>(PaymentKind.class);
    for (StoredCashFlow flow : latest) {
      byKind.computeIfAbsent(PaymentKind.of(flow.eventType()), kind -> new ArrayList<>()).add(flow);
    }
    List<StoredCashFlow> resolved = new ArrayList<>();
    boolean tied = false;
    for (Map.Entry<PaymentKind, List<StoredCashFlow>> entry : byKind.entrySet()) {
      List<List<StoredCashFlow>> clusters = clusters(entry.getKey(), entry.getValue(), exemption);
      for (List<StoredCashFlow> cluster : clusters) {
        StoredCashFlow newest = cluster.getFirst();
        for (StoredCashFlow flow : cluster) {
          if (flow.firstRecordedAt().isAfter(newest.firstRecordedAt())) {
            newest = flow;
          }
        }
        Instant newestRecorded = newest.firstRecordedAt();
        tied =
            tied
                || cluster.stream().filter(f -> f.firstRecordedAt().equals(newestRecorded)).count()
                    > 1;
        resolved.add(newest);
      }
    }
    resolved.sort(
        java.util.Comparator.comparing(
                (StoredCashFlow flow) -> Objects.requireNonNull(flow.dueDate()))
            .thenComparing(flow -> PaymentKind.of(flow.eventType())));
    return new ResolvedPayments(
        List.copyOf(resolved),
        tied,
        FinalRedemption.of(resolved).orElse(null),
        FinalRedemption.of(latest).orElse(null));
  }

  /** These payments with the schedule repair's in their place (section 28.3). */
  ResolvedPayments repairedWith(List<StoredCashFlow> repaired) {
    return new ResolvedPayments(repaired, tied, finalRedemption, exemptionFinalRedemption);
  }

  /**
   * Returns these payments on one bond (LLD section 24.3, step 5.0): every amount divided by the
   * factor, exactly when it is a whole number of paise divisible by it (every proven kept
   * redemption), otherwise at 25 significant digits half-even; a missing amount stays missing.
   * Never throws.
   *
   * @param scale the proven issue-level scale
   * @return the scaled payments, in the same order, with the same flags
   */
  ResolvedPayments scaledBy(IssueLevelScale scale) {
    List<StoredCashFlow> scaled =
        payments.stream()
            .map(
                flow ->
                    new StoredCashFlow(
                        flow.eventType(),
                        flow.dueDate(),
                        flow.recordDate(),
                        scale.apply(flow.amount()),
                        flow.newFaceValue(),
                        flow.firstRecordedAt()))
            .toList();
    return new ResolvedPayments(scaled, tied, finalRedemption, exemptionFinalRedemption);
  }

  /**
   * Groups payments of one kind, in date order, into clusters whose neighbours are due fewer than
   * 15 days apart. A payment that is not of the final redemption's kind and is due on its date (the
   * final redemption over the step 1 payments) starts a cluster of its own: it is a short final
   * period (decision 0012). A payment of the final redemption's kind is not exempt, so a moved
   * final redemption's stale entry is still resolved.
   */
  private static List<List<StoredCashFlow>> clusters(
      PaymentKind kind, List<StoredCashFlow> sorted, @Nullable FinalRedemption exemption) {
    List<List<StoredCashFlow>> clusters = new ArrayList<>();
    @Nullable LocalDate previous = null;
    for (StoredCashFlow flow : sorted) {
      LocalDate due = Objects.requireNonNull(flow.dueDate());
      boolean finalPeriod =
          exemption != null && kind != exemption.kind() && due.equals(exemption.dueDate());
      boolean joins =
          previous != null
              && !finalPeriod
              && ChronoUnit.DAYS.between(previous, due) < CLUSTER_GAP_DAYS;
      if (joins) {
        clusters.getLast().add(flow);
      } else {
        clusters.add(new ArrayList<>(List.of(flow)));
      }
      previous = due;
    }
    return clusters;
  }

  /**
   * Returns the coupon payments: {@code INTEREST} payments whose amount is above 0 or not stored.
   * Nothing else is a coupon date (LLD section 24.3, step 3).
   *
   * @return the coupon payments in date order
   */
  List<StoredCashFlow> coupons() {
    return payments.stream()
        .filter(flow -> PaymentKind.of(flow.eventType()) == PaymentKind.INTEREST)
        .filter(flow -> flow.amount() == null || flow.amount().signum() > 0)
        .toList();
  }

  /**
   * Returns the payments due after settlement, ex-interest ones included.
   *
   * @param settlement the settlement date
   * @return the payments in payment order
   */
  List<StoredCashFlow> dueAfter(LocalDate settlement) {
    return payments.stream()
        .filter(flow -> Objects.requireNonNull(flow.dueDate()).isAfter(settlement))
        .toList();
  }

  /**
   * Returns the kept payments of LLD section 24.3, step 4: those due after settlement whose record
   * date is after it or not stored. A missing record date reads as the buyer's.
   *
   * @param settlement the settlement date
   * @return the payments in payment order
   */
  List<StoredCashFlow> keptAfter(LocalDate settlement) {
    return dueAfter(settlement).stream()
        .filter(flow -> flow.recordDate() == null || flow.recordDate().isAfter(settlement))
        .toList();
  }

  /**
   * Returns the total of the amounts of the given payments.
   *
   * @param flows payments whose amounts are all stored
   * @return the exact sum
   */
  static BigDecimal total(List<StoredCashFlow> flows) {
    BigDecimal sum = BigDecimal.ZERO;
    for (StoredCashFlow flow : flows) {
      sum = sum.add(Objects.requireNonNull(flow.amount()));
    }
    return sum;
  }
}
