package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Decides the price basis of each listed bond, compares it with the stored decision and acts on the
 * change (LLD section 26.6): {@code NEW} stores it; {@code UNCHANGED} stores it only when its
 * evidence changed; {@code SOURCE_CHANGED} stores it and relabels the bond's records of that basis;
 * {@code BASIS_CHANGED} stores it and recomputes every stored BSE summary of the bond. It runs in
 * the caller's transaction, which already holds the listed bonds' row locks, so a failure rolls the
 * decisions and records back with the caller's writes. A basis change is logged as {@code Price
 * basis changed} with the bond's ISIN and enum names only (LLD section 26.8). Stateless; nothing
 * crosses calls.
 */
public class ReviewPriceBases {

  private static final Logger LOG = LoggerFactory.getLogger(ReviewPriceBases.class);
  private static final YieldInputs NO_INPUTS = new YieldInputs(List.of(), null, null);

  private final BondYieldInputs inputs;
  private final BondPriceBases bases;
  private final BondYieldStore store;
  private final ContainedCalculation calculation;
  private final PriceBasisDecider decider;

  /** Creates the use case. */
  public ReviewPriceBases(
      BondYieldInputs inputs,
      BondPriceBases bases,
      BondYieldStore store,
      ContainedCalculation calculation,
      PriceBasisDecider decider) {
    this.inputs = inputs;
    this.bases = bases;
    this.store = store;
    this.calculation = calculation;
    this.decider = decider;
  }

  /**
   * Reviews the listed bonds that have a BSE summary.
   *
   * @param isins the bonds; duplicates are reviewed once
   * @param stored the stored inputs per bond, as read under the caller's locks; a bond without an
   *     entry has none
   * @param callerTradeDates the trade dates whose records the caller computes and writes itself
   *     after the review (a bhavcopy's own day), which a basis change therefore does not recompute
   * @param now the time stored as {@code decided_at} and {@code computed_at}
   * @return the decisions in force and the counts
   * @throws RuntimeException the persistence layer's; nothing is caught, so the transaction rolls
   *     back
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public PriceBasisReview review(
      Collection<Isin> isins,
      Map<Isin, YieldInputs> stored,
      Set<LocalDate> callerTradeDates,
      Instant now) {
    List<Isin> ordered =
        isins.stream().distinct().sorted(Comparator.comparing(Isin::value)).toList();
    if (ordered.isEmpty()) {
      return new PriceBasisReview(Map.of(), PriceBasisCounts.none(), YieldCounts.none());
    }
    Map<Isin, PriceBasisDecision> previous = bases.decisionsFor(ordered);
    Map<Isin, List<BasisEvidenceDay>> evidence = inputs.evidenceFor(ordered);
    Map<Isin, PriceBasisDecision> inForce = new LinkedHashMap<>();
    Map<Isin, PriceBasisDecision> changed = new LinkedHashMap<>();
    Map<Isin, Change> changes = new LinkedHashMap<>();
    for (Isin isin : ordered) {
      List<BasisEvidenceDay> days = evidence.getOrDefault(isin, List.of());
      if (days.isEmpty()) {
        continue;
      }
      PriceBasisDecision before = previous.get(isin);
      PriceBasisDecision decision;
      try {
        decision = decider.decideWithSecondPass(stored.getOrDefault(isin, NO_INPUTS), days);
      } catch (RuntimeException failure) {
        // A defect in one bond keeps its stored decision; its records become CALCULATION_ERROR
        // where they are calculated, and the publication goes on.
        LOG.warn(
            "Price basis not decided, isin={}, exceptionClass={}",
            isin.value(),
            failure.getClass().getName());
        if (before != null) {
          inForce.put(isin, before);
        }
        continue;
      }
      Change change = Change.of(before, decision);
      inForce.put(isin, decision);
      changes.put(isin, change);
      if (before == null || change != Change.UNCHANGED || !decision.evidenceEquals(before)) {
        changed.put(isin, decision);
      }
    }
    if (!changed.isEmpty()) {
      bases.upsert(changed, now);
    }
    List<BondYieldRecord> recomputed = new ArrayList<>();
    for (Map.Entry<Isin, Change> entry : changes.entrySet()) {
      Isin isin = entry.getKey();
      PriceBasisDecision decision = Objects.requireNonNull(inForce.get(isin));
      if (entry.getValue() == Change.SOURCE_CHANGED) {
        bases.relabel(isin, decision, now);
      } else if (entry.getValue() == Change.BASIS_CHANGED) {
        // Enum names only: the change can be reviewed, and no figure is in the line.
        LOG.info(
            "Price basis changed, isin={}, from={}, to={}, source={}",
            isin.value(),
            Objects.requireNonNull(previous.get(isin)).basis().name(),
            decision.basis().name(),
            decision.source().name());
        recomputed.addAll(recompute(isin, stored, decision, callerTradeDates, now));
      }
    }
    return new PriceBasisReview(
        inForce,
        countsOf(inForce, changes, recomputed.size()),
        ContainedCalculation.countsOf(recomputed));
  }

  /** Recomputes the bond's stored BSE summaries, the caller's own days excepted. */
  private List<BondYieldRecord> recompute(
      Isin isin,
      Map<Isin, YieldInputs> stored,
      PriceBasisDecision decision,
      Set<LocalDate> callerTradeDates,
      Instant now) {
    List<YieldPrices> summaries =
        inputs.bseSummaries(isin, null).stream()
            .filter(summary -> !callerTradeDates.contains(summary.tradeDate()))
            .toList();
    if (summaries.isEmpty()) {
      return List.of();
    }
    List<BondYieldRecord> records =
        calculation.calculate(
            summaries, Map.of(isin, stored.getOrDefault(isin, NO_INPUTS)), Map.of(isin, decision));
    store.upsert(records, now);
    return records;
  }

  private static PriceBasisCounts countsOf(
      Map<Isin, PriceBasisDecision> inForce, Map<Isin, Change> changes, int recomputed) {
    Map<PriceBasisCounts.Decision, Integer> byDecision = new HashMap<>();
    inForce.values().stream()
        .map(d -> new PriceBasisCounts.Decision(d.basis().name(), d.source().name()))
        .forEach(key -> byDecision.merge(key, 1, Integer::sum));
    Map<String, Integer> byChange = new HashMap<>();
    changes.values().forEach(change -> byChange.merge(change.name(), 1, Integer::sum));
    return new PriceBasisCounts(byDecision, byChange, recomputed);
  }

  /** How a new decision differs from the stored one (LLD section 26.6, step 2). */
  enum Change {
    NEW,
    UNCHANGED,
    SOURCE_CHANGED,
    BASIS_CHANGED;

    static Change of(@Nullable PriceBasisDecision previous, PriceBasisDecision decision) {
      if (previous == null) {
        return NEW;
      }
      if (!decision.basisEquals(previous)) {
        return BASIS_CHANGED;
      }
      return decision.sourceEquals(previous) ? UNCHANGED : SOURCE_CHANGED;
    }
  }
}
