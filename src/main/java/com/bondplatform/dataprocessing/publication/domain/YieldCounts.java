package com.bondplatform.dataprocessing.publication.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * How many yield records a publication wrote under each headline outcome: {@code AVAILABLE}, or the
 * name of the reason the headline XIRR carries (LLD sections 24.1 and 24.9). Declared here so that
 * {@code publication} names no {@code bondyield} type. It also carries what the price-basis review
 * of the same write decided (LLD section 26.5), for the logs and the {@code YieldPriceBasis}
 * metric.
 *
 * @param byOutcome the count of each outcome that occurred, every count above 0
 * @param basis what the write's price-basis review decided; {@link PriceBasisCounts#none()} when it
 *     reviewed nothing
 * @param partialAsFinal the records built on a promoted partial final redemption (calculation
 *     version 3, LLD section 24.3 step 5.3), whatever their outcome; never in {@code byOutcome}
 * @param scaledAmounts the records built on issue-level amounts scaled to one bond (step 5.0)
 * @param lowRedemptionTotal the records refused {@code MISSING_FUTURE_AMOUNTS} for a redemption
 *     total below half the face value (step 5.5)
 * @param scheduleRepaired the records built on a repaired schedule (section 28)
 * @param scheduleMismatch the records holding a schedule mismatch
 * @param scheduleChecks per ISIN, the check of the latest such record written
 * @param unitRedemptions the records built on a redemption read as the face value (step 5.0, second
 *     pass (b))
 * @param principalDerived the records built on a derived repayment (section 30), each also counted
 *     in {@code scheduleRepaired}
 */
public record YieldCounts(
    Map<String, Integer> byOutcome,
    PriceBasisCounts basis,
    int partialAsFinal,
    int scaledAmounts,
    int lowRedemptionTotal,
    int scheduleRepaired,
    int scheduleMismatch,
    Map<String, ScheduleChecked> scheduleChecks,
    int unitRedemptions,
    int principalDerived) {

  /** The outcome of a record whose headline yield is shown. */
  public static final String AVAILABLE = "AVAILABLE";

  /** The outcomes the {@code Yields recorded} log line names, in its order. */
  private static final List<String> LOGGED =
      List.of(
          AVAILABLE,
          "OUT_OF_RANGE",
          "NO_PRICE",
          "MATURED",
          "NO_CASH_FLOWS",
          "MISSING_FUTURE_AMOUNTS",
          "INCONSISTENT_SCHEDULE",
          "NOT_CONVERGED",
          "CALCULATION_ERROR",
          "TOO_CLOSE_TO_MATURITY",
          "PRICE_BASIS_UNKNOWN");

  /**
   * Copies the map in outcome order.
   *
   * @throws IllegalArgumentException if an outcome count is below 1 or a rule count below 0
   */
  public YieldCounts {
    if (byOutcome.values().stream().anyMatch(count -> count < 1)) {
      throw new IllegalArgumentException("A yield count is 1 or more");
    }
    if (partialAsFinal < 0 || scaledAmounts < 0 || lowRedemptionTotal < 0) {
      throw new IllegalArgumentException("A rule count is 0 or more");
    }
    if (scheduleRepaired < 0
        || scheduleMismatch < 0
        || unitRedemptions < 0
        || principalDerived < 0) {
      throw new IllegalArgumentException("A rule count is 0 or more");
    }
    byOutcome = Collections.unmodifiableMap(new TreeMap<>(byOutcome));
    scheduleChecks = Collections.unmodifiableMap(new TreeMap<>(scheduleChecks));
  }

  /** Creates the counts of a write whose records held no schedule check. */
  public YieldCounts(
      Map<String, Integer> byOutcome,
      PriceBasisCounts basis,
      int partialAsFinal,
      int scaledAmounts,
      int lowRedemptionTotal) {
    this(byOutcome, basis, partialAsFinal, scaledAmounts, lowRedemptionTotal, 0, 0, Map.of(), 0, 0);
  }

  /** Creates the counts of a write whose records used none of the version 3 rules. */
  public YieldCounts(Map<String, Integer> byOutcome, PriceBasisCounts basis) {
    this(byOutcome, basis, 0, 0, 0);
  }

  /** Creates the counts of a write that reviewed no price basis and used no version 3 rule. */
  public YieldCounts(Map<String, Integer> byOutcome) {
    this(byOutcome, PriceBasisCounts.none());
  }

  /** Returns these counts with the given review's counts in place of this one's. */
  public YieldCounts withBasis(PriceBasisCounts review) {
    return new YieldCounts(
        byOutcome,
        review,
        partialAsFinal,
        scaledAmounts,
        lowRedemptionTotal,
        scheduleRepaired,
        scheduleMismatch,
        scheduleChecks,
        unitRedemptions,
        principalDerived);
  }

  /** Returns the sum of both counts: the outcomes, the reviews and the rule counts added. */
  public YieldCounts plus(YieldCounts other) {
    Map<String, Integer> sum = new TreeMap<>(byOutcome);
    other.byOutcome.forEach((outcome, count) -> sum.merge(outcome, count, Integer::sum));
    return new YieldCounts(
        sum,
        basis.plus(other.basis),
        partialAsFinal + other.partialAsFinal,
        scaledAmounts + other.scaledAmounts,
        lowRedemptionTotal + other.lowRedemptionTotal,
        scheduleRepaired + other.scheduleRepaired,
        scheduleMismatch + other.scheduleMismatch,
        merged(scheduleChecks, other.scheduleChecks),
        unitRedemptions + other.unitRedemptions,
        principalDerived + other.principalDerived);
  }

  private static Map<String, ScheduleChecked> merged(
      Map<String, ScheduleChecked> first, Map<String, ScheduleChecked> second) {
    Map<String, ScheduleChecked> merged = new TreeMap<>(first);
    second.forEach((isin, check) -> merged.merge(isin, check, ScheduleChecked::later));
    return merged;
  }

  /** Returns the counts of a publication that wrote no record. */
  public static YieldCounts none() {
    return new YieldCounts(Map.of());
  }

  /**
   * Counts the outcomes of the records written.
   *
   * @param outcomes one outcome per record
   * @return the counts
   */
  public static YieldCounts of(List<String> outcomes) {
    Map<String, Integer> counts = new TreeMap<>();
    outcomes.forEach(outcome -> counts.merge(outcome, 1, Integer::sum));
    return new YieldCounts(counts);
  }

  /**
   * Returns these counts with the given rule counts in place of this one's.
   *
   * @param promoted the records built on a promoted partial final redemption
   * @param scaled the records built on scaled issue-level amounts
   * @param lowTotal the records refused for a low redemption total
   * @return the counts
   */
  public YieldCounts withRules(int promoted, int scaled, int lowTotal) {
    return new YieldCounts(
        byOutcome,
        basis,
        promoted,
        scaled,
        lowTotal,
        scheduleRepaired,
        scheduleMismatch,
        scheduleChecks,
        unitRedemptions,
        principalDerived);
  }

  /**
   * Returns these counts with the given counts of the version 7 readings in place of this one's.
   *
   * @param units the records built on a redemption read as the face value
   * @param derived the records built on a derived repayment
   * @return the counts
   */
  public YieldCounts withReadings(int units, int derived) {
    return new YieldCounts(
        byOutcome,
        basis,
        partialAsFinal,
        scaledAmounts,
        lowRedemptionTotal,
        scheduleRepaired,
        scheduleMismatch,
        scheduleChecks,
        units,
        derived);
  }

  /**
   * Returns these counts with the given schedule checks' in place of this one's.
   *
   * @param repaired the records built on a repaired schedule
   * @param mismatched the records holding a mismatch
   * @param checks one check per such record
   * @return the counts, keeping each bond's latest check
   */
  public YieldCounts withSchedule(int repaired, int mismatched, List<ScheduleChecked> checks) {
    Map<String, ScheduleChecked> latest = new TreeMap<>();
    checks.forEach(check -> latest.merge(check.isin(), check, ScheduleChecked::later));
    return new YieldCounts(
        byOutcome,
        basis,
        partialAsFinal,
        scaledAmounts,
        lowRedemptionTotal,
        repaired,
        mismatched,
        latest,
        unitRedemptions,
        principalDerived);
  }

  /** Returns the number of records with this outcome, 0 when none has. */
  public int count(String outcome) {
    return byOutcome.getOrDefault(outcome, 0);
  }

  /** Returns the number of records written. */
  public int total() {
    return byOutcome.values().stream().mapToInt(Integer::intValue).sum();
  }

  /**
   * Returns the count of every outcome the logs name as {@code key=value} pairs in camel case
   * ({@code available=3, outOfRange=0, ...}), then {@code partialAsFinal}, {@code scaledAmounts}
   * {@code lowRedemptionTotal}, {@code scheduleRepaired}, {@code scheduleMismatch}, {@code
   * unitRedemptions} and {@code principalDerived}; no price, amount or yield is in them.
   */
  public String logFields() {
    List<String> fields = new ArrayList<>();
    for (String outcome : LOGGED) {
      fields.add(camelCase(outcome) + "=" + count(outcome));
    }
    fields.add("partialAsFinal=" + partialAsFinal);
    fields.add("scaledAmounts=" + scaledAmounts);
    fields.add("lowRedemptionTotal=" + lowRedemptionTotal);
    fields.add("scheduleRepaired=" + scheduleRepaired);
    fields.add("scheduleMismatch=" + scheduleMismatch);
    fields.add("unitRedemptions=" + unitRedemptions);
    fields.add("principalDerived=" + principalDerived);
    return String.join(", ", fields);
  }

  private static String camelCase(String outcome) {
    StringBuilder camel = new StringBuilder();
    boolean upper = false;
    for (int index = 0; index < outcome.length(); index++) {
      char letter = outcome.charAt(index);
      if (letter == '_') {
        upper = true;
      } else {
        camel.append(upper ? letter : Character.toLowerCase(letter));
        upper = false;
      }
    }
    return camel.toString();
  }
}
