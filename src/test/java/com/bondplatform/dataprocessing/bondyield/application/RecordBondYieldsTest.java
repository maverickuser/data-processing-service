package com.bondplatform.dataprocessing.bondyield.application;

import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.NOW;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.bond;
import static com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.summary;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeInputs;
import com.bondplatform.dataprocessing.bondyield.application.YieldApplicationFixtures.FakeStore;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** U-YLD-09: recording a file (AC-1, AC-3, failure isolation). */
class RecordBondYieldsTest {

  private static final String ISIN = "INE000000001";

  private final FakeInputs inputs = new FakeInputs();
  private final FakeStore store = new FakeStore();
  private final RecordBondYields recorder =
      new RecordBondYields(
          inputs,
          store,
          new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver())),
          Clock.fixed(NOW.plusSeconds(3600), ZoneOffset.UTC));
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(RecordBondYields.class);

  @BeforeEach
  void captureLog() {
    inputs.inputs.put(Isin.of(ISIN), bond());
    log.start();
    logger.addAppender(log);
  }

  @AfterEach
  void releaseLog() {
    logger.detachAppender(log);
  }

  @Test
  void writesOneRecordPerBseSummaryAndNoneForAnotherExchange() {
    YieldCounts counts =
        recorder.recordFor(
            List.of(
                summary(ISIN, "2026-10-01", "BSE", "100.00"),
                summary(ISIN, "2026-09-30", "BSE", "99.00"),
                summary(ISIN, "2026-10-01", "NSE", "100.00")),
            NOW);

    assertThat(store.written).hasSize(2);
    assertThat(store.written).allSatisfy(r -> assertThat(r.exchangeName()).isEqualTo("BSE"));
    assertThat(store.times).containsExactly(NOW);
    assertThat(counts.total()).isEqualTo(2);
    assertThat(counts.count(YieldCounts.AVAILABLE)).isEqualTo(2);
    assertThat(inputs.inputReads).hasSize(1);
  }

  @Test
  void theVwapYieldUsesTurnoverOverVolumeInPaise() {
    recorder.recordFor(List.of(summary(ISIN, "2026-10-01", "BSE", "100.00")), NOW);

    assertThat(store.written.get(0).vwapPrice()).isEqualByComparingTo("100.00");
  }

  @Test
  void identicalInputsGiveIdenticalRecords() {
    List<com.bondplatform.dataprocessing.publication.domain.DailyMarketSummary> file =
        List.of(summary(ISIN, "2026-10-01", "BSE", "100.00"));

    recorder.recordFor(file, NOW);
    recorder.recordFor(file, NOW.plusSeconds(60));

    assertThat(store.written.get(0)).isEqualTo(store.written.get(1));
  }

  @Test
  void fileWithNoBseSummaryTouchesNoPort() {
    YieldCounts counts =
        recorder.recordFor(List.of(summary(ISIN, "2026-10-01", "NSE", "100.00")), NOW);

    assertThat(counts.total()).isZero();
    assertThat(store.written).isEmpty();
    assertThat(inputs.inputReads).isEmpty();
    assertThat(store.times).isEmpty();
  }

  @Test
  void bondWithNoStoredInputsGetsReasonNotFailure() {
    YieldCounts counts =
        recorder.recordFor(List.of(summary("INE000000009", "2026-10-01", "BSE", "100.00")), NOW);

    assertThat(counts.count("NO_CASH_FLOWS")).isEqualTo(1);
  }

  @Test
  void logsTheOutcomeCountsAndDurationButNoPrice() {
    recorder.recordFor(List.of(summary(ISIN, "2026-10-01", "BSE", "100.00")), NOW);

    ILoggingEvent event = log.list.get(0);
    assertThat(event.getLevel()).isEqualTo(Level.INFO);
    assertThat(event.getFormattedMessage())
        .startsWith("Yields recorded, summaries=1, available=1, outOfRange=0, noPrice=0")
        .contains("calculationError=0", "durationMs=0")
        .doesNotContain("100.00");
  }

  @Test
  void storeFailurePropagatesAndInputFailureToo() {
    store.failure = new IllegalStateException("upsert");
    assertThatThrownBy(
            () -> recorder.recordFor(List.of(summary(ISIN, "2026-10-01", "BSE", "100.00")), NOW))
        .hasMessage("upsert");

    inputs.failure = new IllegalStateException("read");
    assertThatThrownBy(
            () -> recorder.recordFor(List.of(summary(ISIN, "2026-10-01", "BSE", "100.00")), NOW))
        .hasMessage("read");
  }

  @Test
  void runsOnlyInsideTheCallersTransaction() throws NoSuchMethodException {
    Method method =
        RecordBondYields.class.getMethod("recordFor", List.class, java.time.Instant.class);

    assertThat(method.getAnnotation(Transactional.class).propagation())
        .isEqualTo(Propagation.MANDATORY);
  }
}
