package com.bondplatform.dataprocessing.publication.domain;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * What a price-basis review decided (LLD sections 26.5 and 26.8): the decisions in force per basis
 * and source, the decisions per change, and how many summaries a basis change recomputed. Names are
 * the enum names of LLD 26.4, held as text so that {@code publication} names no {@code bondyield}
 * or {@code screener} type.
 *
 * @param byDecision the count of each basis and source pair in force, every count above 0
 * @param byChange the count of each change ({@code NEW}, {@code UNCHANGED}, {@code SOURCE_CHANGED},
 *     {@code BASIS_CHANGED}), every count above 0
 * @param recomputedSummaries the summaries recomputed because a basis changed, 0 or more
 */
public record PriceBasisCounts(
    Map<Decision, Integer> byDecision, Map<String, Integer> byChange, int recomputedSummaries) {

  private static final Set<String> CHANGES =
      Set.of("NEW", "UNCHANGED", "SOURCE_CHANGED", "BASIS_CHANGED");

  /**
   * Copies the maps.
   *
   * @throws IllegalArgumentException if a change is unknown, a count is below 1, or the recomputed
   *     summaries are negative
   */
  public PriceBasisCounts {
    if (!CHANGES.containsAll(byChange.keySet())
        || byDecision.values().stream().anyMatch(count -> count < 1)
        || byChange.values().stream().anyMatch(count -> count < 1)
        || recomputedSummaries < 0) {
      throw new IllegalArgumentException("Unknown change or count out of range");
    }
    byDecision = Map.copyOf(byDecision);
    byChange = Map.copyOf(byChange);
  }

  /** Returns the counts of a review that decided nothing. */
  public static PriceBasisCounts none() {
    return new PriceBasisCounts(Map.of(), Map.of(), 0);
  }

  /** Returns the sum of both reviews, as a batch of reviews reports them. */
  public PriceBasisCounts plus(PriceBasisCounts other) {
    Map<Decision, Integer> decisions = new HashMap<>(byDecision);
    other.byDecision.forEach((key, count) -> decisions.merge(key, count, Integer::sum));
    Map<String, Integer> changes = new HashMap<>(byChange);
    other.byChange.forEach((key, count) -> changes.merge(key, count, Integer::sum));
    return new PriceBasisCounts(
        decisions, changes, recomputedSummaries + other.recomputedSummaries);
  }

  /**
   * Returns the counts as the log lines of LLD 26.8 name them, as {@code key=value} pairs: per
   * basis, per source, the changes other than {@code UNCHANGED}, and the recomputed summaries.
   */
  public String logFields() {
    return String.join(
        ", ",
        "basisClean=" + basis("CLEAN"),
        "basisDirty=" + basis("DIRTY"),
        "basisAccreted=" + basis("ACCRETED"),
        "sourceReported=" + source("SOURCE"),
        "sourceInferred=" + source("INFERRED"),
        "sourceDefault=" + source("DEFAULT"),
        "basisNew=" + byChange.getOrDefault("NEW", 0),
        "basisSourceChanged=" + byChange.getOrDefault("SOURCE_CHANGED", 0),
        "basisChanged=" + byChange.getOrDefault("BASIS_CHANGED", 0),
        "basisRecomputedSummaries=" + recomputedSummaries);
  }

  private int basis(String basis) {
    return byDecision.entrySet().stream()
        .filter(entry -> entry.getKey().basis().equals(basis))
        .mapToInt(Map.Entry::getValue)
        .sum();
  }

  private int source(String source) {
    return byDecision.entrySet().stream()
        .filter(entry -> entry.getKey().source().equals(source))
        .mapToInt(Map.Entry::getValue)
        .sum();
  }

  /**
   * One decision in force: a basis with a source, only in the pairs LLD 26.4 allows.
   *
   * @param basis {@code CLEAN}, {@code DIRTY} or {@code ACCRETED}
   * @param source {@code SOURCE}, {@code INFERRED} or {@code DEFAULT}
   */
  public record Decision(String basis, String source) {

    /**
     * Checks the pair.
     *
     * @throws IllegalArgumentException if LLD 26.4 never decides this pair
     */
    public Decision {
      boolean allowed =
          switch (basis) {
            case "CLEAN" -> Set.of("SOURCE", "INFERRED", "DEFAULT").contains(source);
            case "DIRTY" -> Set.of("SOURCE", "INFERRED").contains(source);
            case "ACCRETED" -> source.equals("INFERRED");
            default -> false;
          };
      if (!allowed) {
        throw new IllegalArgumentException("Not a decided pair: " + basis + "/" + source);
      }
    }
  }
}
