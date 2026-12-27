package com.bondplatform.dataprocessing.bondyield.application;

import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.bond;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.prices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeInputs;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeStore;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.publication.application.YieldMetrics;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.UncategorizedSQLException;

/** The one-off recompute run (U-YLD-11, and the recompute part of U-YLD-13). */
class RecomputeStoredYieldsTest {

  private static final String A = "INE000000001";
  private static final String B = "INE000000002";
  private static final String C = "INE000000003";

  private int advances;
  private @Nullable RuntimeException advanceFailure;
  private final FakeInputs inputs = new FakeInputs();
  private final FakeStore store = new FakeStore();
  private final StepClock clock = new StepClock();
  private final List<String> metricsSeen = new ArrayList<>();
  private final YieldMetrics metrics =
      new YieldMetrics(
          new Metrics() {
            @Override
            public void record(Metric metric, long value, Map<String, String> dimensions) {
              metricsSeen.add(metric + " " + new java.util.TreeMap<>(dimensions) + " " + value);
            }
          });
  private final List<Isin> recomputed = new ArrayList<>();
  private @Nullable RuntimeException failOn;
  private @Nullable Isin failingIsin;
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(RecomputeStoredYields.class);

  @BeforeEach
  void setUp() {
    for (String isin : List.of(A, B, C)) {
      inputs.inputs.put(Isin.of(isin), bond());
      inputs.summaries.add(prices(isin, "2026-10-01", "100.00"));
    }
    log.start();
    logger.addAppender(log);
  }

  @AfterEach
  void releaseLog() {
    logger.detachAppender(log);
  }

  private RecomputeBondYields recomputer() {
    return new RecomputeBondYields(
        inputs,
        store,
        new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver())),
        YieldApplicationFixtures.review(inputs, new YieldApplicationFixtures.FakeBases(), store),
        clock) {
      @Override
      public com.bondplatform.dataprocessing.publication.domain.YieldCounts recomputeAll(
          Isin isin, Instant now) {
        RuntimeException failure = failOn;
        if (failure != null && isin.equals(failingIsin)) {
          throw failure;
        }
        recomputed.add(isin);
        return super.recomputeAll(isin, now);
      }
    };
  }

  private long advance() {
    advances++;
    RuntimeException failure = advanceFailure;
    if (failure != null) {
      throw failure;
    }
    return advances;
  }

  private RecomputeStoredYields run(int batchSize, Duration budget) {
    return new RecomputeStoredYields(
        inputs, recomputer(), this::advance, metrics, clock, batchSize, budget);
  }

  @Test
  void recomputesEveryBondInAscendingOrderAcrossPagesAndIsDone() {
    RecomputeProgress progress = run(2, Duration.ofMinutes(12)).run(null);

    assertThat(recomputed).extracting(Isin::value).containsExactly(A, B, C);
    assertThat(progress.done()).isTrue();
    assertThat(progress.nextIsin()).isEqualTo(Isin.of(C));
    assertThat(progress.isins()).isEqualTo(3);
    assertThat(progress.summaries()).isEqualTo(3);
    assertThat(progress.counts().count("AVAILABLE")).isEqualTo(3);
    assertThat(metricsSeen)
        .anyMatch(
            line -> line.contains("YIELD_COMPUTATION {Outcome=AVAILABLE, Trigger=recompute} 3"))
        .anyMatch(line -> line.contains("YIELD_COMPUTATION_DURATION {Trigger=recompute}"));
  }

  @Test
  void resumesAfterTheGivenIsin() {
    RecomputeProgress progress = run(500, Duration.ofMinutes(12)).run(Isin.of(A));

    assertThat(recomputed).extracting(Isin::value).containsExactly(B, C);
    assertThat(progress.isins()).isEqualTo(2);
  }

  @Test
  void batchOfExactlyTheBatchSizeReadsOnceMoreAndIsDone() {
    RecomputeProgress progress = run(3, Duration.ofMinutes(12)).run(null);

    assertThat(progress.done()).isTrue();
    assertThat(progress.isins()).isEqualTo(3);
  }

  @Test
  void stopsStartingBondsOnceTheBudgetIsSpentAndReturnsWhereToResume() {
    clock.stepSeconds = 400;

    RecomputeProgress progress = run(500, Duration.ofMinutes(12)).run(null);

    assertThat(progress.done()).isFalse();
    assertThat(progress.nextIsin()).isNotNull();
    assertThat(progress.isins()).isLessThan(3).isPositive();
    assertThat(progress.nextIsin()).isEqualTo(recomputed.get(recomputed.size() - 1));
    assertThat(log.list)
        .anyMatch(
            e ->
                e.getFormattedMessage().contains("Yield recompute batch, isins=")
                    && e.getFormattedMessage().contains("done=false"));
  }

  @Test
  void rerunFromTheStartWritesIdenticalRecords() {
    RecomputeStoredYields job = run(500, Duration.ofMinutes(12));
    job.run(null);
    List<?> first = List.copyOf(store.written);
    store.written.clear();

    job.run(null);

    assertThat(store.written).isEqualTo(first);
  }

  @Test
  void lockTimeoutEndsTheBatchCleanlyAtTheLastCommittedIsin() {
    failingIsin = Isin.of(B);
    failOn =
        new UncategorizedSQLException(
            "lock", "SELECT", new SQLException("canceling statement due to lock timeout", "55P03"));

    RecomputeProgress progress = run(500, Duration.ofMinutes(12)).run(null);

    assertThat(progress.done()).isFalse();
    assertThat(progress.nextIsin()).isEqualTo(Isin.of(A));
    assertThat(progress.isins()).isEqualTo(1);
    List<String> warnings =
        log.list.stream()
            .filter(e -> e.getFormattedMessage().startsWith("Yield recompute lock timeout"))
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    assertThat(warnings)
        .containsExactly("Yield recompute lock timeout, isin=" + B + ", nextIsin=" + A);
    assertThat(metricsSeen).isNotEmpty();
  }

  @Test
  void lockTimeoutOnTheFirstBondKeepsTheStartingPoint() {
    failingIsin = Isin.of(A);
    failOn = new UncategorizedSQLException("lock", "SELECT", new SQLException("t", "55P03"));

    RecomputeProgress progress = run(500, Duration.ofMinutes(12)).run(null);

    assertThat(progress.done()).isFalse();
    assertThat(progress.nextIsin()).isNull();
    assertThat(progress.isins()).isZero();
    assertThat(metricsSeen).isEmpty();
  }

  @Test
  void anyOtherFailureLogsTheLastCommittedIsinAndPropagatesKeepingEarlierWork() {
    failingIsin = Isin.of(C);
    failOn =
        new UncategorizedSQLException("db", "SELECT", new SQLException("secret detail", "08006"));

    assertThatThrownBy(() -> run(500, Duration.ofMinutes(12)).run(null)).isSameAs(failOn);

    assertThat(store.written).hasSize(2);
    List<String> failed =
        log.list.stream()
            .filter(e -> e.getFormattedMessage().startsWith("Yield recompute failed"))
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    assertThat(failed)
        .singleElement()
        .isEqualTo(
            "Yield recompute failed, nextIsin="
                + B
                + ", exceptionClass="
                + failOn.getClass().getName());
    assertThat(metricsSeen)
        .anyMatch(line -> line.contains("{Outcome=AVAILABLE, Trigger=recompute} 2"));
  }

  @Test
  void failureReadingTheIsinsPropagates() {
    inputs.failure = new IllegalStateException("read");

    assertThatThrownBy(() -> run(500, Duration.ofMinutes(12)).run(null)).hasMessage("read");
  }

  @Test
  void theBatchLineHoldsCountsAndNoPriceOrYield() {
    run(500, Duration.ofMinutes(12)).run(null);

    String line =
        log.list.stream()
            .map(ILoggingEvent::getFormattedMessage)
            .filter(message -> message.startsWith("Yield recompute batch"))
            .findFirst()
            .orElseThrow();
    assertThat(line)
        .startsWith("Yield recompute batch, isins=3, summaries=3, available=3, outOfRange=0")
        .contains("nextIsin=" + C, "done=true", "durationMs=")
        .doesNotContain("100.00", "0.0");
  }

  @Test
  void nothingStoredIsDoneWithNothingToReport() {
    inputs.summaries.clear();

    RecomputeProgress progress = run(500, Duration.ofMinutes(12)).run(null);

    assertThat(progress.done()).isTrue();
    assertThat(progress.nextIsin()).isNull();
    assertThat(metricsSeen).isEmpty();
  }

  @Test
  void productionConstructorUsesTheDesignBudgetAndBatchSize() {
    assertThat(RecomputeStoredYields.BATCH_SIZE).isEqualTo(500);
    assertThat(RecomputeStoredYields.TIME_BUDGET).isEqualTo(Duration.ofMinutes(12));
    assertThat(
            new RecomputeStoredYields(inputs, recomputer(), this::advance, metrics, clock)
                .run(null)
                .done())
        .isTrue();
  }

  /** A clock that moves forward a fixed number of seconds at each reading. */
  private static final class StepClock extends Clock {
    private Instant now = Instant.parse("2026-12-21T10:00:00Z");
    int stepSeconds;

    @Override
    public Instant instant() {
      Instant current = now;
      now = now.plusSeconds(stepSeconds);
      return current;
    }

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }

  @Test
  void theBatchLineSumsTheVersionThreeCountsOfItsBonds() {
    // U-YLD-13 extended (decision 0031): record counts over the batch, no ISIN added
    inputs.inputs.put(Isin.of(A), YieldApplicationFixtures.partialOnlyBond());
    inputs.inputs.put(Isin.of(B), YieldApplicationFixtures.lowTotalBond());

    RecomputeProgress progress = run(500, Duration.ofMinutes(12)).run(null);

    assertThat(progress.counts().partialAsFinal()).isEqualTo(1);
    assertThat(progress.counts().lowRedemptionTotal()).isEqualTo(1);
    String line =
        log.list.stream()
            .map(ILoggingEvent::getFormattedMessage)
            .filter(message -> message.startsWith("Yield recompute batch"))
            .findFirst()
            .orElseThrow();
    assertThat(line)
        .contains(
            "calculationError=0, tooCloseToMaturity=0, priceBasisUnknown=0,"
                + " partialAsFinal=1, scaledAmounts=0, lowRedemptionTotal=1, "
                + "scheduleRepaired=0, scheduleMismatch=0, unitRedemptions=0, principalDerived=0")
        .doesNotContain("50.00", "5.00");
  }

  // U-YLD-40
  @Test
  void runThatCommittedBondsAdvancesOnceAndLogsTheNewGeneration() {
    run(2, Duration.ofMinutes(12)).run(null);

    assertThat(advances).isEqualTo(1);
    assertThat(messages("Screener data generation"))
        .containsExactly("Screener data generation advanced, generation=1, isins=3");
  }

  @Test
  void runOutOfBudgetOrStoppedByLockTimeoutAdvancesOnce() {
    clock.stepSeconds = 400;
    run(500, Duration.ofMinutes(12)).run(null);
    assertThat(advances).isEqualTo(1);

    clock.stepSeconds = 0;
    failingIsin = Isin.of(B);
    failOn = new UncategorizedSQLException("lock", "SELECT", new SQLException("t", "55P03"));
    run(500, Duration.ofMinutes(12)).run(null);
    assertThat(advances).isEqualTo(2);
  }

  @Test
  void emptyRunOrLockTimeoutOnTheFirstBondDoesNotAdvance() {
    failingIsin = Isin.of(A);
    failOn = new UncategorizedSQLException("lock", "SELECT", new SQLException("t", "55P03"));
    run(500, Duration.ofMinutes(12)).run(null);
    run(500, Duration.ofMinutes(12)).run(Isin.of(C));

    assertThat(advances).isZero();
  }

  @Test
  void failureOnTheFirstBondDoesNotAdvance() {
    failingIsin = Isin.of(A);
    failOn = new IllegalStateException("db");

    assertThatThrownBy(() -> run(500, Duration.ofMinutes(12)).run(null)).isSameAs(failOn);

    assertThat(advances).isZero();
  }

  @Test
  void failureAfterCommitsAdvancesOnceAndIsTheOneThrownAlsoWhenTheAdvanceFails() {
    failingIsin = Isin.of(C);
    failOn = new IllegalStateException("db");
    assertThatThrownBy(() -> run(500, Duration.ofMinutes(12)).run(null)).isSameAs(failOn);
    assertThat(advances).isEqualTo(1);

    advanceFailure = new EmptyResultDataAccessException(1);
    assertThatThrownBy(() -> run(500, Duration.ofMinutes(12)).run(null)).isSameAs(failOn);

    assertThat(advances).isEqualTo(2);
    assertThat(messages("Screener data generation not advanced"))
        .containsExactly(
            "Screener data generation not advanced, afterIsin=null, exceptionClass="
                + EmptyResultDataAccessException.class.getName());
  }

  @Test
  void failedAdvanceAfterSuccessfulBatchFailsTheRunAndRecordsTheMetricsOnce() {
    advanceFailure = new EmptyResultDataAccessException(1);

    assertThatThrownBy(() -> run(500, Duration.ofMinutes(12)).run(Isin.of(A)))
        .isSameAs(advanceFailure);

    assertThat(metricsSeen)
        .filteredOn(line -> line.startsWith("YIELD_COMPUTATION_DURATION"))
        .hasSize(1);
    assertThat(messages("Screener data generation not advanced"))
        .containsExactly(
            "Screener data generation not advanced, afterIsin="
                + A
                + ", exceptionClass="
                + EmptyResultDataAccessException.class.getName());
    assertThat(messages("Yield recompute failed")).isEmpty();
  }

  private List<String> messages(String prefix) {
    return log.list.stream()
        .map(ILoggingEvent::getFormattedMessage)
        .filter(message -> message.startsWith(prefix))
        .toList();
  }
}
