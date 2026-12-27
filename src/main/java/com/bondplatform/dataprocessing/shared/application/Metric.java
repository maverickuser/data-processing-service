package com.bondplatform.dataprocessing.shared.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** The metrics the service records (LLD section 23.8), with their CloudWatch names and units. */
public enum Metric {

  /**
   * One per finished attempt, by dataset and the job's status after it, and by status alone so one
   * alarm covers every dataset.
   */
  JOB_OUTCOME("JobOutcome", "Count", List.of("Dataset", "Outcome"), List.of("Outcome")),

  /** How long an attempt ran, from its start to its end, by dataset and over all datasets. */
  RUN_DURATION("RunDuration", "Milliseconds", List.of("Dataset"), List.of()),

  /** How many stuck jobs a sweep failed, zero included, so an alarm always has data. */
  STUCK_JOBS_FAILED("StuckJobsFailed", "Count", List.of()),

  /** How long the oldest pending outbox event has waited, measured after each sweep. */
  OLDEST_PENDING_OUTBOX_AGE("OldestPendingOutboxAge", "Seconds", List.of()),

  /**
   * One per screener request, by route and outcome, and by route alone so an alarm can divide the
   * server errors by all requests (LLD section 20.10).
   */
  SCREENER_REQUEST("ScreenerRequest", "Count", List.of("Route", "Outcome"), List.of("Route")),

  /** How long a screener request took, by route and whether it loaded the copy. */
  SCREENER_LATENCY("ScreenerLatency", "Milliseconds", List.of("Route", "Refreshed")),

  /** How long a successful load of the screener copy took, by what asked for it. */
  SCREENER_COPY_LOAD("ScreenerCopyLoad", "Milliseconds", List.of("Trigger")),

  /**
   * One per stored schedule repair that could not be read, counted by the function that read it
   * (LLD section 28.4).
   */
  UNREADABLE_SCHEDULE_REPAIRS("UnreadableScheduleRepairs", "Count", List.of()),

  /**
   * How many yield records a publication or recompute wrote, by what computed them and the headline
   * outcome, and by outcome alone so one alarm covers every trigger (LLD section 24.9).
   */
  YIELD_COMPUTATION("YieldComputation", "Count", List.of("Trigger", "Outcome"), List.of("Outcome")),

  /** How many records a write built on a repaired schedule, by what computed them (LLD 28.6). */
  SCHEDULE_REPAIRS("ScheduleRepairs", "Count", List.of("Trigger")),

  /** How long computing and writing the yield records took, by what computed them. */
  YIELD_COMPUTATION_DURATION("YieldComputationDuration", "Milliseconds", List.of("Trigger")),

  /**
   * One per price basis and source pair in force after a write's review, by what wrote it (LLD
   * section 26.8).
   */
  YIELD_PRICE_BASIS("YieldPriceBasis", "Count", List.of("Trigger", "Basis", "Source")),

  /** The same metric by change alone: the reviewed decisions per change (LLD section 26.8). */
  YIELD_PRICE_BASIS_CHANGE("YieldPriceBasis", "Count", List.of("Change")),

  /**
   * One per ordering group a reprocess run committed, by dataset and the group's outcome, and by
   * outcome alone (LLD section 25.6).
   */
  READMITTED_JOBS("ReadmittedJobs", "Count", List.of("Dataset", "Outcome"), List.of("Outcome"));

  private final String metricName;
  private final String unit;

  @SuppressWarnings("ImmutableEnumChecker") // List.copyOf lists cannot be changed
  private final List<List<String>> dimensionSets;

  /** The first dimension set names every dimension; a metric without dimensions has one, empty. */
  @SafeVarargs
  Metric(String metricName, String unit, List<String> recorded, List<String>... coarser) {
    this.metricName = metricName;
    this.unit = unit;
    List<List<String>> sets = new ArrayList<>();
    sets.add(recorded);
    sets.addAll(List.of(coarser));
    this.dimensionSets = List.copyOf(sets);
  }

  /** Returns the dimensions a value of this metric is recorded with. */
  public Set<String> dimensions() {
    return Set.copyOf(dimensionSets.get(0));
  }

  /** Returns the metric's name in CloudWatch. */
  public String metricName() {
    return metricName;
  }

  /**
   * Returns the dimension sets CloudWatch publishes the metric under; a value is recorded with
   * every dimension the first set names.
   */
  public List<List<String>> dimensionSets() {
    return dimensionSets;
  }

  /** Returns the metric's CloudWatch unit. */
  public String unit() {
    return unit;
  }
}
