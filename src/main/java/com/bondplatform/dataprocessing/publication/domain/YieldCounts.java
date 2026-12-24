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
 */
public record YieldCounts(Map<String, Integer> byOutcome, PriceBasisCounts basis) {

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
          "CALCULATION_ERROR");

  /**
   * Copies the map in outcome order.
   *
   * @throws IllegalArgumentException if a count is below 1
   */
  public YieldCounts {
    if (byOutcome.values().stream().anyMatch(count -> count < 1)) {
      throw new IllegalArgumentException("A yield count is 1 or more");
    }
    byOutcome = Collections.unmodifiableMap(new TreeMap<>(byOutcome));
  }

  /** Creates the counts of a write that reviewed no price basis. */
  public YieldCounts(Map<String, Integer> byOutcome) {
    this(byOutcome, PriceBasisCounts.none());
  }

  /** Returns these counts with the given review's counts in place of this one's. */
  public YieldCounts withBasis(PriceBasisCounts review) {
    return new YieldCounts(byOutcome, review);
  }

  /** Returns the sum of both counts: the outcomes and the reviews added together. */
  public YieldCounts plus(YieldCounts other) {
    Map<String, Integer> sum = new TreeMap<>(byOutcome);
    other.byOutcome.forEach((outcome, count) -> sum.merge(outcome, count, Integer::sum));
    return new YieldCounts(sum, basis.plus(other.basis));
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
   * ({@code available=3, outOfRange=0, ...}); no price, amount or yield is in them.
   */
  public String logFields() {
    List<String> fields = new ArrayList<>();
    for (String outcome : LOGGED) {
      fields.add(camelCase(outcome) + "=" + count(outcome));
    }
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
