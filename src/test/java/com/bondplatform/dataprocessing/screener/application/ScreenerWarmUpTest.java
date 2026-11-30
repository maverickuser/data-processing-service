package com.bondplatform.dataprocessing.screener.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilder;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;

/** Test case U-SCR-15, warm-up part: it reports whether it loaded and logs it (LLD 20.10). */
class ScreenerWarmUpTest {

  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger warmUpLogger = (Logger) LoggerFactory.getLogger(ScreenerWarmUp.class);
  private final AtomicInteger loads = new AtomicInteger();

  @BeforeEach
  void captureLog() {
    log.start();
    warmUpLogger.addAppender(log);
  }

  @AfterEach
  void releaseLog() {
    warmUpLogger.detachAppender(log);
  }

  @Test
  void loadsMissingCopyThenKeepsTheFreshOne() {
    ScreenerWarmUp warmUp = warmUp(asOfDate -> countedLoad());

    assertThat(warmUp.warmUp()).isTrue();
    assertThat(warmUp.warmUp()).isFalse();

    assertThat(loads).hasValue(1);
    assertThat(log.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly("Screener warm-up", "Screener warm-up");
    assertThat(log.list).allSatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.INFO));
    assertThat(log.list)
        .extracting(
            event ->
                event.getKeyValuePairs().get(0).key + "=" + event.getKeyValuePairs().get(0).value)
        .containsExactly("refreshed=true", "refreshed=false");
  }

  @Test
  void failedLoadReachesTheCallerAndLogsNoWarmUp() {
    ScreenerWarmUp warmUp =
        warmUp(
            asOfDate -> {
              throw new QueryTimeoutException("statement timeout");
            });

    assertThatThrownBy(warmUp::warmUp).isInstanceOf(ScreenerCopyUnavailableException.class);
    assertThat(log.list).isEmpty();
  }

  private ScreenerLoad countedLoad() {
    loads.incrementAndGet();
    return ScreenerLoad.NO_ANCHOR;
  }

  private static ScreenerWarmUp warmUp(ScreenerSource source) {
    Clock clock = Clock.fixed(Instant.parse("2026-11-30T03:00:00Z"), ZoneOffset.UTC);
    return new ScreenerWarmUp(
        new ScreenerCopyHolder(
            new ScreenerCopyLoader(source, new ScreenerRowBuilder(), clock), clock));
  }
}
