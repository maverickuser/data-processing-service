package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.publication.application.YieldMetrics;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one-off and repeat recompute of every stored yield (LLD section 24.8): bond by bond in ISIN
 * order through {@link RecomputeBondYields#recomputeAll}, each its own transaction, until the time
 * budget is spent. Not transactional itself. A lock wait that reached its timeout ends the batch
 * cleanly; any other failure propagates, and what was committed stays. A run that committed a bond
 * advances the data generation once, also when it then fails (decision 0033).
 */
public class RecomputeStoredYields {

  /** The ISINs read at a time. */
  static final int BATCH_SIZE = 500;

  /** No new bond is started after this long. */
  static final Duration TIME_BUDGET = Duration.ofMinutes(12);

  /** PostgreSQL's SQL state for a lock wait that reached {@code lock_timeout}. */
  private static final String LOCK_NOT_AVAILABLE = "55P03";

  private static final Logger LOG = LoggerFactory.getLogger(RecomputeStoredYields.class);

  private final BondYieldInputs inputs;
  private final RecomputeBondYields recomputer;
  private final DataGenerationMarker marker;
  private final YieldMetrics metrics;
  private final Clock clock;
  private final int batchSize;
  private final Duration budget;

  /** Creates the use case with the design's batch size and time budget. */
  public RecomputeStoredYields(
      BondYieldInputs inputs,
      RecomputeBondYields recomputer,
      DataGenerationMarker marker,
      YieldMetrics metrics,
      Clock clock) {
    this(inputs, recomputer, marker, metrics, clock, BATCH_SIZE, TIME_BUDGET);
  }

  /** Creates the use case with its own batch size (1 or more) and time budget, for tests. */
  public RecomputeStoredYields(
      BondYieldInputs inputs,
      RecomputeBondYields recomputer,
      DataGenerationMarker marker,
      YieldMetrics metrics,
      Clock clock,
      int batchSize,
      Duration budget) {
    this.inputs = inputs;
    this.recomputer = recomputer;
    this.marker = marker;
    this.metrics = metrics;
    this.clock = clock;
    this.batchSize = batchSize;
    this.budget = budget;
  }

  /**
   * Recomputes the bonds with a BSE summary after the given one, until all are done, the time
   * budget is spent or a row lock times out. Records the {@code recompute} metrics for what it
   * committed, and advances the data generation if it committed a bond, both also when it then
   * fails.
   *
   * @param afterIsin the last ISIN already committed, or {@code null} to start at the beginning
   * @return what this batch did; {@code done} is false when more bonds remain
   * @throws RuntimeException the persistence layer's, other than a lock timeout; the bonds before
   *     the failing one stay committed. A failed advance of the data generation after a successful
   *     batch is thrown too; after a failed batch the batch's failure is thrown
   */
  public RecomputeProgress run(@Nullable Isin afterIsin) {
    final Instant started = clock.instant();
    Batch batch = new Batch(afterIsin);
    RecomputeProgress progress;
    try {
      boolean done = recomputeFrom(batch, started.plus(budget));
      progress = finish(batch, done, started);
    } catch (RuntimeException failure) {
      LOG.warn(
          "Yield recompute failed, nextIsin={}, exceptionClass={}",
          batch.last,
          failure.getClass().getName());
      record(batch, started);
      try {
        advanceGeneration(batch, afterIsin);
      } catch (RuntimeException notAdvanced) {
        // Already logged; the batch's failure is the one thrown.
      }
      throw failure;
    }
    // Outside the try: a failed advance is not a failed batch and records no metric again.
    advanceGeneration(batch, afterIsin);
    return progress;
  }

  /** Advances the data generation once when the batch committed a bond, and logs the result. */
  private void advanceGeneration(Batch batch, @Nullable Isin afterIsin) {
    if (batch.isins == 0) {
      return;
    }
    try {
      long generation = marker.advance();
      LOG.info(
          "Screener data generation advanced, generation={}, isins={}", generation, batch.isins);
    } catch (RuntimeException failure) {
      LOG.warn(
          "Screener data generation not advanced, afterIsin={}, exceptionClass={}",
          afterIsin,
          failure.getClass().getName());
      throw failure;
    }
  }

  private boolean recomputeFrom(Batch batch, Instant deadline) {
    while (true) {
      List<Isin> page = inputs.isinsWithBseSummaries(batch.last, batchSize);
      for (Isin isin : page) {
        if (!clock.instant().isBefore(deadline)) {
          return false;
        }
        YieldCounts counts;
        try {
          counts = recomputer.recomputeAll(isin, clock.instant());
        } catch (RuntimeException failure) {
          if (!isLockTimeout(failure)) {
            throw failure;
          }
          LOG.warn("Yield recompute lock timeout, isin={}, nextIsin={}", isin.value(), batch.last);
          return false;
        }
        batch.add(isin, counts);
      }
      if (page.size() < batchSize) {
        return true;
      }
    }
  }

  private RecomputeProgress finish(Batch batch, boolean done, Instant started) {
    YieldCounts counts = batch.counts();
    LOG.info(
        "Yield recompute batch, isins={}, summaries={}, {}, {}, nextIsin={}, done={},"
            + " durationMs={}",
        batch.isins,
        counts.total(),
        counts.logFields(),
        counts.basis().logFields(),
        batch.last,
        done,
        millisSince(started));
    record(batch, started);
    return new RecomputeProgress(done, batch.last, batch.isins, counts.total(), counts);
  }

  private void record(Batch batch, Instant started) {
    metrics.record(
        YieldMetrics.Trigger.RECOMPUTE, new YieldWrite(batch.counts(), millisSince(started)));
  }

  private long millisSince(Instant started) {
    return Duration.between(started, clock.instant()).toMillis();
  }

  /** Whether a failure, or any cause of it, is a lock wait that reached {@code lock_timeout}. */
  private static boolean isLockTimeout(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql && LOCK_NOT_AVAILABLE.equals(sql.getSQLState())) {
        return true;
      }
    }
    return false;
  }

  /**
   * The totals of one batch, local to one {@link #run}: the outcomes, the reviews and the version 3
   * rule counts of its bonds summed.
   */
  private static final class Batch {
    private @Nullable Isin last;
    private int isins;
    private YieldCounts counts = YieldCounts.none();

    Batch(@Nullable Isin start) {
      this.last = start;
    }

    void add(Isin isin, YieldCounts bond) {
      last = isin;
      isins++;
      counts = counts.plus(bond);
    }

    YieldCounts counts() {
      return counts;
    }
  }
}
