package com.bondplatform.dataprocessing.screener.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.screener.domain.InterestSchedule;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilder;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSecurityRow;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.shared.adapter.web.GlobalExceptionHandler;
import com.bondplatform.dataprocessing.shared.adapter.web.ProblemDetailFactory;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics.Recorded;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.lang.reflect.Method;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

/**
 * Test case U-SCR-15, holder part: the copy's lifetime of 60 minutes for a request and 55 for the
 * warm-up by the injected clock, and what a failed load leaves behind (LLD section 20.9). Test
 * cases U-SCR-08 and U-SCR-09, holder part: the copy-load log lines and {@code ScreenerCopyLoad}
 * (LLD sections 20.10 and 23.8).
 */
class ScreenerCopyHolderTest {

  private static final Instant START = Instant.parse("2026-11-30T03:00:00Z");
  private static final LocalDate ANCHOR = LocalDate.parse("2026-11-27");
  private static final Duration LOAD_TIME = Duration.ofMillis(1_500);

  private final MovableClock clock = new MovableClock();
  private final FakeSource source = new FakeSource(clock);
  private final RecordedMetrics metrics = new RecordedMetrics();
  private final FakeGenerations generations = new FakeGenerations();
  private final ScreenerCopyHolder holder =
      new ScreenerCopyHolder(
          new ScreenerCopyLoader(source, new ScreenerRowBuilder(NoYieldFallbacks::explain), clock),
          generations,
          clock,
          metrics);
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger holderLogger = (Logger) LoggerFactory.getLogger(ScreenerCopyHolder.class);

  @BeforeEach
  void captureLog() {
    log.start();
    holderLogger.addAppender(log);
  }

  @AfterEach
  void releaseLog() {
    holderLogger.detachAppender(log);
  }

  @Test
  void theLifetimesAreTheRequirementValues() {
    assertThat(ScreenerCopyHolder.REQUEST_LIFETIME).isEqualTo(Duration.ofMinutes(60));
    assertThat(ScreenerCopyHolder.WARM_UP_LIFETIME).isEqualTo(Duration.ofMinutes(55));
  }

  @Test
  void nothingIsLoadedUntilTheFirstCall() {
    assertThat(source.loads).hasValue(0);

    HeldScreenerCopy first = holder.current();

    assertThat(first.refreshed()).isTrue();
    assertThat(first.copy().loadedAt()).isEqualTo(START);
    assertThat(source.loads).hasValue(1);
  }

  @Test
  void withoutCopyTheWarmUpLoadsOne() {
    HeldScreenerCopy first = holder.currentForWarmUp();

    assertThat(first.refreshed()).isTrue();
    assertThat(source.loads).hasValue(1);
  }

  @Test
  void requestServesCopyExactlySixtyMinutesOld() {
    HeldScreenerCopy loaded = holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(60)));

    HeldScreenerCopy served = holder.current();

    assertThat(served.refreshed()).isFalse();
    assertThat(served.copy()).isSameAs(loaded.copy());
    assertThat(source.loads).hasValue(1);
  }

  @Test
  void requestReloadsCopyOneMillisecondPastTheHourThenServesTheNewOne() {
    HeldScreenerCopy loaded = holder.current();
    Instant due = START.plus(Duration.ofMinutes(60)).plusMillis(1);
    clock.moveTo(due);

    HeldScreenerCopy reloaded = holder.current();
    HeldScreenerCopy servedAfter = holder.current();

    assertThat(reloaded.refreshed()).isTrue();
    assertThat(reloaded.copy()).isNotSameAs(loaded.copy());
    assertThat(reloaded.copy().loadedAt()).isEqualTo(due);
    assertThat(servedAfter.refreshed()).isFalse();
    assertThat(servedAfter.copy()).isSameAs(reloaded.copy());
    assertThat(source.loads).hasValue(2);
  }

  @Test
  void requestServesCopyTheWarmUpWouldReload() {
    holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(58)));

    assertThat(holder.current().refreshed()).isFalse();
    assertThat(source.loads).hasValue(1);
  }

  @Test
  void warmUpKeepsCopyExactlyFiftyFiveMinutesOld() {
    HeldScreenerCopy loaded = holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(55)));

    HeldScreenerCopy kept = holder.currentForWarmUp();

    assertThat(kept.refreshed()).isFalse();
    assertThat(kept.copy()).isSameAs(loaded.copy());
    assertThat(source.loads).hasValue(1);
  }

  @Test
  void warmUpReloadsCopyOneMillisecondOlderThanFiftyFiveMinutes() {
    HeldScreenerCopy loaded = holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(55)).plusMillis(1));

    HeldScreenerCopy reloaded = holder.currentForWarmUp();

    assertThat(reloaded.refreshed()).isTrue();
    assertThat(reloaded.copy()).isNotSameAs(loaded.copy());
    assertThat(source.loads).hasValue(2);
  }

  @Test
  void withWarmUpEveryFiveMinutesNoRequestMeetsCopyPastItsHourOrWaitsForLoad() {
    holder.currentForWarmUp();
    Instant end = START.plus(Duration.ofHours(4));
    int requests = 0;
    for (Instant now = START; now.isBefore(end); now = now.plus(Duration.ofMinutes(1))) {
      clock.moveTo(now);
      if (Duration.between(START, now).toMinutes() % 5 == 0) {
        holder.currentForWarmUp();
      }
      clock.moveTo(now.plusSeconds(30));
      HeldScreenerCopy served = holder.current();
      requests++;

      assertThat(served.refreshed()).as("request at %s", clock.instant()).isFalse();
      assertThat(Duration.between(served.copy().loadedAt(), clock.instant()))
          .isLessThanOrEqualTo(ScreenerCopyHolder.REQUEST_LIFETIME);
    }
    assertThat(requests).isEqualTo(240);
    assertThat(source.loads).hasValue(4);
  }

  @Test
  void theGenerationIsReadOnFirstCallAndNotAgainUntilThirtySecondsAfterTheLastTry() {
    assertThat(generations.reads).isZero();
    holder.current();
    clock.moveTo(START.plus(Duration.ofSeconds(30)).minusMillis(1));
    holder.current();
    assertThat(generations.reads).isEqualTo(1);

    clock.moveTo(START.plus(Duration.ofSeconds(30)));
    holder.current();

    assertThat(generations.reads).isEqualTo(2);
  }

  @Test
  void unchangedGenerationNeverReloadsAndTheLifetimesStillHold() {
    holder.current();
    for (int minute = 1; minute <= 55; minute++) {
      clock.moveTo(START.plus(Duration.ofMinutes(minute)));
      assertThat(holder.current().refreshed()).isFalse();
      assertThat(holder.currentForWarmUp().refreshed()).isFalse();
    }
    assertThat(source.loads).hasValue(1);
    clock.moveTo(START.plus(Duration.ofMinutes(56)));
    assertThat(holder.currentForWarmUp().refreshed()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void changedGenerationReloadsOnceForRequestAndForWarmUp(boolean warmUp) {
    final HeldScreenerCopy first = holder.current();
    generations.value = 1;
    clock.moveTo(START.plus(Duration.ofSeconds(40)));

    HeldScreenerCopy reloaded = warmUp ? holder.currentForWarmUp() : holder.current();
    clock.moveTo(START.plus(Duration.ofSeconds(90)));
    HeldScreenerCopy next = warmUp ? holder.currentForWarmUp() : holder.current();

    assertThat(reloaded.refreshed()).isTrue();
    assertThat(reloaded.copy()).isNotSameAs(first.copy());
    assertThat(next.refreshed()).isFalse();
    assertThat(source.loads).hasValue(2);
    assertThat(fields(lastLoadedLine())).containsEntry("reason", "dataChanged");
  }

  @Test
  void generationAdvancedDuringTheLoadCausesOneFurtherReload() {
    source.next.add(
        asOfDate -> {
          generations.value = 1;
          return source.load;
        });
    holder.current();
    clock.moveTo(START.plus(Duration.ofSeconds(40)));

    assertThat(holder.current().refreshed()).isTrue();
    clock.moveTo(START.plus(Duration.ofSeconds(90)));
    assertThat(holder.current().refreshed()).isFalse();
    assertThat(source.loads).hasValue(2);
  }

  @Test
  void generationAdvancedBetweenReadAndAgeDueLoadCausesOneFurtherReload() {
    holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(60)).minusSeconds(1));
    holder.current();
    generations.value = 1;
    clock.moveTo(START.plus(Duration.ofMinutes(60)).plusSeconds(1));
    holder.current();
    assertThat(fields(lastLoadedLine())).containsEntry("reason", "expired");

    clock.moveTo(START.plus(Duration.ofMinutes(61)));

    assertThat(holder.current().refreshed()).isTrue();
    clock.moveTo(START.plus(Duration.ofMinutes(62)));
    assertThat(holder.current().refreshed()).isFalse();
    assertThat(source.loads).hasValue(3);
  }

  @Test
  void expiredCopyWithChangedGenerationIsRequiredAndReportsExpired() {
    holder.current();
    generations.value = 1;
    clock.moveTo(START.plus(Duration.ofMinutes(61)));
    source.failNextWith(new QueryTimeoutException("timeout"));

    assertThatThrownBy(holder::current).isInstanceOf(ScreenerCopyUnavailableException.class);

    assertThat(holder.current().refreshed()).isTrue();
    assertThat(fields(lastLoadedLine())).containsEntry("reason", "absent");
  }

  @Test
  void failedReadServesTheHeldCopyLogsTheClassOnlyAndIsNotRetriedForThirtySeconds() {
    final HeldScreenerCopy first = holder.current();
    generations.failure = new QueryTimeoutException("password=secret");
    clock.moveTo(START.plus(Duration.ofSeconds(40)));

    assertThat(holder.current().copy()).isSameAs(first.copy());
    clock.moveTo(START.plus(Duration.ofSeconds(69)));
    holder.current();

    assertThat(generations.reads).isEqualTo(2);
    List<ILoggingEvent> warnings =
        log.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
    assertThat(warnings).hasSize(1);
    assertThat(warnings.get(0).getFormattedMessage())
        .isEqualTo("Screener data generation read failed");
    assertThat(warnings.get(0).getThrowableProxy()).isNull();
    assertThat(fields(warnings.get(0)))
        .containsExactlyEntriesOf(Map.of("exceptionClass", QueryTimeoutException.class.getName()));
    clock.moveTo(START.plus(Duration.ofMinutes(61)));
    assertThat(holder.current().refreshed()).as("an age-due copy still loads").isTrue();
  }

  @Test
  void copyLoadedWithoutAnyValueReadIsReloadedOnceByTheFirstSuccessfulRead() {
    generations.failure = new QueryTimeoutException("timeout");
    holder.current();
    generations.failure = null;
    clock.moveTo(START.plus(Duration.ofSeconds(40)));

    assertThat(holder.current().refreshed()).isTrue();
    clock.moveTo(START.plus(Duration.ofSeconds(90)));
    assertThat(holder.current().refreshed()).isFalse();
    assertThat(source.loads).hasValue(2);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void failedDataChangedReloadServesTheHeldCopyAndIsTriedAfterTheNextRead(boolean warmUp) {
    final HeldScreenerCopy first = holder.current();
    generations.value = 1;
    source.failNextWith(new QueryTimeoutException("timeout"));
    clock.moveTo(START.plus(Duration.ofSeconds(40)));

    HeldScreenerCopy served = warmUp ? holder.currentForWarmUp() : holder.current();
    clock.moveTo(START.plus(Duration.ofSeconds(60)));
    holder.current();

    assertThat(served.refreshed()).isFalse();
    assertThat(served.copy()).isSameAs(first.copy());
    assertThat(source.loads).hasValue(2);
    clock.moveTo(START.plus(Duration.ofSeconds(80)));
    assertThat(holder.current().refreshed()).isTrue();
    assertThat(holder.loadAttempts()).isEqualTo(3);
  }

  @Test
  void programmingErrorInReadOrInDataChangedReloadPropagates() {
    IllegalStateException bug = new IllegalStateException("bug");
    generations.failure = bug;
    assertThatThrownBy(holder::current).isSameAs(bug);
    generations.failure = null;
    clock.moveTo(START.plus(Duration.ofSeconds(30)));
    holder.current();
    generations.value = 1;
    source.failNextWith(bug);
    clock.moveTo(START.plus(Duration.ofSeconds(60)));

    assertThatThrownBy(holder::current).isSameAs(bug);
  }

  static Stream<DataAccessException> loadFailures() {
    return Stream.of(
        new QueryTimeoutException("canceling statement due to statement timeout"),
        new DataAccessResourceFailureException("The screener load transaction failed"),
        new DataRetrievalFailureException("Column traded_volume_1d is not a whole number"));
  }

  @ParameterizedTest
  @MethodSource("loadFailures")
  void failedLoadDropsTheStaleCopySurfacesAs503AndTheNextCallLoadsAgain(DataAccessException failure)
      throws Exception {
    holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(61)));
    source.failNextWith(failure);

    assertThatThrownBy(holder::current)
        .isInstanceOf(ScreenerCopyUnavailableException.class)
        .hasCause(failure)
        .satisfies(ScreenerCopyHolderTest::answersServiceUnavailableWithRetryAfter);

    clock.moveTo(START.plus(Duration.ofMinutes(62)));
    HeldScreenerCopy next = holder.current();
    assertThat(next.refreshed()).isTrue();
    assertThat(next.copy().loadedAt()).isEqualTo(START.plus(Duration.ofMinutes(62)));
    assertThat(source.loads).hasValue(3);
    // The stale copy was dropped: the load that follows replaces nothing.
    assertThat(fields(lastLoadedLine())).doesNotContainKey("replacedAgeSeconds");
  }

  @Test
  void failedWarmUpKeepsCopyWithinItsHourSoRequestsServeItUntilItIsDue() {
    final HeldScreenerCopy loaded = holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(56)));
    source.failNextWith(new QueryTimeoutException("canceling statement due to statement timeout"));

    assertThatThrownBy(holder::currentForWarmUp)
        .isInstanceOf(ScreenerCopyUnavailableException.class);

    clock.moveTo(START.plus(Duration.ofMinutes(57)));
    HeldScreenerCopy served = holder.current();
    assertThat(served.refreshed()).isFalse();
    assertThat(served.copy()).isSameAs(loaded.copy());
    assertThat(source.loads).hasValue(2);

    clock.moveTo(START.plus(Duration.ofMinutes(60)).plusMillis(1));
    HeldScreenerCopy reloaded = holder.current();
    assertThat(reloaded.refreshed()).isTrue();
    assertThat(reloaded.copy().loadedAt()).isEqualTo(clock.instant().minus(LOAD_TIME));
    assertThat(source.loads).hasValue(3);
    assertThat(fields(lastLoadedLine())).containsEntry("replacedAgeSeconds", "3600");
  }

  @Test
  void failedWarmUpDropsCopyPastItsHour() {
    holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(61)));
    source.failNextWith(new QueryTimeoutException("canceling statement due to statement timeout"));

    assertThatThrownBy(holder::currentForWarmUp)
        .isInstanceOf(ScreenerCopyUnavailableException.class);

    assertThat(holder.current().refreshed()).isTrue();
    assertThat(fields(lastLoadedLine())).doesNotContainKey("replacedAgeSeconds");
  }

  @Test
  void programmingErrorIsNotRelabelledAndTheStaleCopyIsStillDropped() {
    holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(61)));
    IllegalStateException bug = new IllegalStateException("bug");
    source.failNextWith(bug);

    assertThatThrownBy(holder::current).isSameAs(bug);

    assertThat(holder.current().refreshed()).isTrue();
    assertThat(fields(lastLoadedLine())).doesNotContainKey("replacedAgeSeconds");
  }

  @Test
  void programmingErrorInWarmUpKeepsCopyWithinItsHour() {
    final HeldScreenerCopy loaded = holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(56)));
    IllegalStateException bug = new IllegalStateException("bug");
    source.failNextWith(bug);

    assertThatThrownBy(holder::currentForWarmUp).isSameAs(bug);

    assertThat(holder.current().copy()).isSameAs(loaded.copy());
  }

  @Test
  void loadLogsItsTriggerRowsDurationLatestTradeDateAndTheReplacedCopysAge() {
    holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(56)));
    holder.currentForWarmUp();

    List<ILoggingEvent> loaded =
        log.list.stream()
            .filter(event -> event.getFormattedMessage().equals("Screener copy loaded"))
            .toList();
    assertThat(loaded).hasSize(2).allSatisfy(e -> assertThat(e.getLevel()).isEqualTo(Level.INFO));
    assertThat(fields(loaded.get(0)))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "trigger", "request",
                "reason", "absent",
                "rows", "0",
                "durationMs", "1500",
                "latestTradeDate", "2026-11-27",
                "noYieldReasons", "0",
                "noYieldFallbacks", "0"));
    assertThat(fields(loaded.get(1)))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "trigger", "warmUp",
                "reason", "expired",
                "rows", "0",
                "durationMs", "1500",
                "latestTradeDate", "2026-11-27",
                "noYieldReasons", "0",
                "noYieldFallbacks", "0",
                "replacedAgeSeconds", "3360"));
  }

  /** U-SCR-71: the load line counts the bonds with a sentence and those with a fallback. */
  @Test
  void loadLogsItsNoYieldSentencesAndFallbacks() {
    source.next.add(
        asOfDate ->
            new ScreenerLoad(
                ANCHOR, List.of(noRecord("INE000000A01"), noRecord("INE000000B01")), Map.of()));

    holder.current();

    assertThat(fields(lastLoadedLine()))
        .containsEntry("noYieldReasons", "2")
        .containsEntry("noYieldFallbacks", "2");
  }

  private static ScreenerSecurityRow noRecord(String isin) {
    Map<VolumePeriod, BigInteger> volumes = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      volumes.put(period, BigInteger.ONE);
    }
    return new ScreenerSecurityRow(
        Isin.of(isin),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        new LastTrade(ANCHOR, null, null, null),
        new TradedVolumes(volumes),
        InterestSchedule.NONE,
        null,
        false,
        null,
        null,
        List.of(),
        null,
        null,
        null,
        null);
  }

  @Test
  void loadWithoutAnyTradeLogsNoLatestTradeDate() {
    source.loadsNoAnchor();

    holder.current();

    assertThat(fields(log.list.get(0))).doesNotContainKey("latestTradeDate").containsKey("rows");
  }

  @Test
  void failedLoadLogsItsTriggerAndExceptionClassOnly() {
    source.failNextWith(new QueryTimeoutException("isin=INE000000A01 password=secret"));

    assertThatThrownBy(holder::currentForWarmUp)
        .isInstanceOf(ScreenerCopyUnavailableException.class);

    ILoggingEvent failed = log.list.get(0);
    assertThat(failed.getLevel()).isEqualTo(Level.WARN);
    assertThat(failed.getFormattedMessage()).isEqualTo("Screener copy load failed");
    assertThat(failed.getThrowableProxy()).isNull();
    assertThat(fields(failed))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of("trigger", "warmUp", "exceptionClass", QueryTimeoutException.class.getName()));
    assertThat(log.list).hasSize(1);
  }

  @Test
  void eachSuccessfulLoadRecordsItsDurationByTriggerAndCountsTheAttempt() {
    assertThat(holder.loadAttempts()).isZero();
    holder.current();
    holder.current();
    clock.moveTo(START.plus(Duration.ofMinutes(56)));
    holder.currentForWarmUp();

    assertThat(metrics.all())
        .containsExactly(
            new Recorded(Metric.SCREENER_COPY_LOAD, 1_500, Map.of("Trigger", "request")),
            new Recorded(Metric.SCREENER_COPY_LOAD, 1_500, Map.of("Trigger", "warmUp")));
    assertThat(holder.loadAttempts()).isEqualTo(2);
  }

  @Test
  void failedLoadRecordsNoLoadButCountsTheAttempt() {
    source.failNextWith(new QueryTimeoutException("statement timeout"));

    assertThatThrownBy(holder::current).isInstanceOf(ScreenerCopyUnavailableException.class);

    assertThat(metrics.all()).isEmpty();
    assertThat(holder.loadAttempts()).isEqualTo(1);
  }

  @Test
  void metricThatCannotBeRecordedIsLoggedAndTheLoadStillServes() {
    metrics.failEveryWrite();

    HeldScreenerCopy loaded = holder.current();

    assertThat(loaded.refreshed()).isTrue();
    assertThat(holder.loadAttempts()).isEqualTo(1);
    assertThat(holder.current().copy()).isSameAs(loaded.copy());
    ILoggingEvent warning =
        log.list.stream()
            .filter(event -> event.getFormattedMessage().equals("Metric not recorded"))
            .findFirst()
            .orElseThrow();
    assertThat(warning.getLevel()).isEqualTo(Level.WARN);
    assertThat(warning.getThrowableProxy()).isNull();
    assertThat(fields(warning))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "metric",
                "ScreenerCopyLoad",
                "exceptionClass",
                IllegalStateException.class.getName()));
  }

  @Test
  void concurrentCallersShareOneLoad() throws InterruptedException {
    CountDownLatch loading = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    source.blockNextLoad(loading, release);
    AtomicReference<HeldScreenerCopy> first = new AtomicReference<>();
    AtomicReference<HeldScreenerCopy> second = new AtomicReference<>();
    Thread loader = new Thread(() -> first.set(holder.current()));
    Thread waiter = new Thread(() -> second.set(holder.current()));

    loader.start();
    assertThat(loading.await(5, TimeUnit.SECONDS)).isTrue();
    waiter.start();
    awaitBlocked(waiter);
    release.countDown();
    loader.join(5_000);
    waiter.join(5_000);

    HeldScreenerCopy loaded = Objects.requireNonNull(first.get());
    HeldScreenerCopy shared = Objects.requireNonNull(second.get());
    assertThat(source.loads).hasValue(1);
    assertThat(loaded.refreshed()).isTrue();
    assertThat(shared.refreshed()).isFalse();
    assertThat(shared.copy()).isSameAs(loaded.copy());
  }

  /** Checks that Spring dispatches the failure to the {@code 503} handler with Retry-After. */
  private static void answersServiceUnavailableWithRetryAfter(Throwable thrown) {
    Exception exception = (Exception) thrown;
    GlobalExceptionHandler handler =
        new GlobalExceptionHandler(new ProblemDetailFactory(UUID::randomUUID));
    Method method =
        Objects.requireNonNull(
            new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class)
                .resolveMethod(exception));
    assertThat(method.getName()).isEqualTo("storageUnavailable");
    ResponseEntity<ProblemDetail> response = handler.storageUnavailable(exception);
    assertThat(response.getStatusCode().value()).isEqualTo(503);
    assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
  }

  private ILoggingEvent lastLoadedLine() {
    return log.list.stream()
        .filter(event -> event.getFormattedMessage().equals("Screener copy loaded"))
        .reduce((first, second) -> second)
        .orElseThrow();
  }

  private static Map<String, String> fields(ILoggingEvent event) {
    List<KeyValuePair> pairs = Objects.requireNonNullElse(event.getKeyValuePairs(), List.of());
    return pairs.stream()
        .collect(Collectors.toMap(pair -> pair.key, pair -> String.valueOf(pair.value)));
  }

  private static void awaitBlocked(Thread thread) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (thread.getState() != Thread.State.BLOCKED) {
      assertThat(System.nanoTime()).as("waiting thread blocked").isLessThan(deadline);
      Thread.sleep(1);
    }
  }

  /** A counter a test sets, which can fail. */
  private static final class FakeGenerations implements DataGenerationSource {

    private long value;
    private int reads;
    private @Nullable RuntimeException failure;

    @Override
    public long current() {
      reads++;
      RuntimeException thrown = failure;
      if (thrown != null) {
        throw thrown;
      }
      return value;
    }
  }

  /** A source that counts its loads, takes {@link #LOAD_TIME} on the clock, and can fail. */
  private static final class FakeSource implements ScreenerSource {

    private final MovableClock clock;
    private final Deque<Function<LocalDate, ScreenerLoad>> next = new ArrayDeque<>();
    private ScreenerLoad load = new ScreenerLoad(ANCHOR, List.of(), Map.of());
    private final AtomicInteger loads = new AtomicInteger();

    FakeSource(MovableClock clock) {
      this.clock = clock;
    }

    @Override
    public ScreenerLoad load(LocalDate asOfDate) {
      loads.incrementAndGet();
      Function<LocalDate, ScreenerLoad> behaviour = next.poll();
      ScreenerLoad result = behaviour == null ? load : behaviour.apply(asOfDate);
      clock.advance(LOAD_TIME);
      return result;
    }

    void loadsNoAnchor() {
      load = ScreenerLoad.NO_ANCHOR;
    }

    void failNextWith(RuntimeException failure) {
      next.add(
          asOfDate -> {
            throw failure;
          });
    }

    void blockNextLoad(CountDownLatch loading, CountDownLatch release) {
      next.add(
          asOfDate -> {
            loading.countDown();
            try {
              release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            return load;
          });
    }
  }

  /** A clock a test moves by hand; it starts at {@link #START}. */
  private static final class MovableClock extends Clock {

    private volatile Instant now = START;

    void moveTo(Instant instant) {
      now = instant;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
