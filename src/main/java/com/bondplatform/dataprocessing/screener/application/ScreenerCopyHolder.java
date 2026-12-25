package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.dao.DataAccessException;

/**
 * Keeps the execution environment's one screener copy and refreshes it inside the invocation that
 * finds it due (LLD section 20.9). No thread or timer runs in the background, and nothing is loaded
 * until the first call, so no copy is ever part of a SnapStart snapshot.
 *
 * <p>A copy is due when there is none or, by the injected clock, it is older than {@link
 * #REQUEST_LIFETIME} for a request or {@link #WARM_UP_LIFETIME} for the warm-up; a copy exactly
 * that old is still served. When a load fails, a copy past its hour is dropped, so it is never
 * served and the next call loads again; a failed warm-up keeps a copy still within its hour, which
 * requests go on serving until it is due.
 *
 * <p>A copy is also reloaded when the data generation changed (decision 0033). The counter is read
 * at most once per {@link #GENERATION_CHECK_INTERVAL}. A failed read, or a failed reload made only
 * because the counter changed, leaves the held copy in service.
 *
 * <p>Lambda gives an environment one invocation at a time, so calls never overlap there. The
 * methods are still synchronized, so that concurrent callers (such as tests) never load twice or
 * see a half-replaced copy; uncontended, the lock costs nothing measurable.
 *
 * <p>Each successful load records {@code ScreenerCopyLoad} with its {@code Trigger} (LLD section
 * 23.8); a metric that cannot be recorded is logged and changes nothing else.
 */
public class ScreenerCopyHolder {

  /** How long a request may serve a copy after it was loaded. */
  public static final Duration REQUEST_LIFETIME = Duration.ofMinutes(60);

  /** How old a copy may be before the warm-up reloads it, five minutes before its hour ends. */
  public static final Duration WARM_UP_LIFETIME = Duration.ofMinutes(55);

  /** How long the holder waits after a read of the data generation before the next one. */
  static final Duration GENERATION_CHECK_INTERVAL = Duration.ofSeconds(30);

  private static final Logger LOG = LoggerFactory.getLogger(ScreenerCopyHolder.class);

  private final ScreenerCopyLoader loader;
  private final DataGenerationSource generations;
  private final Clock clock;
  private final Metrics metrics;
  private @Nullable ScreenerCopy copy;
  private long loadAttempts;
  private @Nullable Instant generationTriedAt;
  private @Nullable Long lastGeneration;
  private @Nullable Long copyGeneration;

  /** Creates an empty holder; nothing is loaded until the first call. */
  public ScreenerCopyHolder(
      ScreenerCopyLoader loader, DataGenerationSource generations, Clock clock, Metrics metrics) {
    this.loader = loader;
    this.generations = generations;
    this.clock = clock;
    this.metrics = metrics;
  }

  /**
   * Returns how many loads have been attempted since the holder was created, failed ones included.
   * Lambda runs one invocation at a time in an environment, so a change across a request means that
   * request tried to load the copy.
   */
  public synchronized long loadAttempts() {
    return loadAttempts;
  }

  /**
   * Returns the copy a request serves from, loading it first when there is none or it is older than
   * {@link #REQUEST_LIFETIME}, or when the data generation changed.
   *
   * @throws ScreenerCopyUnavailableException when a load the request needs fails; the stale copy is
   *     dropped
   */
  public synchronized HeldScreenerCopy current() {
    return copyFor(Trigger.REQUEST);
  }

  /**
   * Returns the copy after the warm-up's check, loading it first when there is none or it is older
   * than {@link #WARM_UP_LIFETIME}, or when the data generation changed.
   *
   * @throws ScreenerCopyUnavailableException when a load the warm-up needs fails; a copy within
   *     {@link #REQUEST_LIFETIME} is kept, an older one dropped
   */
  public synchronized HeldScreenerCopy currentForWarmUp() {
    return copyFor(Trigger.WARM_UP);
  }

  private HeldScreenerCopy copyFor(Trigger trigger) {
    Instant now = clock.instant();
    boolean generationRead = readGenerationIfDue(now);
    ScreenerCopy held = copy;
    boolean withinLifetime = held != null && isWithin(held, now, trigger.lifetime);
    boolean changed = generationRead && !Objects.equals(lastGeneration, copyGeneration);
    if (held != null && withinLifetime && !changed) {
      return new HeldScreenerCopy(held, false);
    }
    // Age wins over a changed generation: only a copy still within its lifetime is optional.
    if (held != null && withinLifetime) {
      try {
        return reload(trigger, Reason.DATA_CHANGED, held);
      } catch (ScreenerCopyUnavailableException e) {
        // The load has logged the failure; the held copy goes on being served.
        return new HeldScreenerCopy(held, false);
      }
    }
    // A failed load keeps only a copy requests may still serve; a stale one is dropped.
    copy = held != null && isWithin(held, now, REQUEST_LIFETIME) ? held : null;
    return reload(trigger, held == null ? Reason.ABSENT : Reason.EXPIRED, held);
  }

  /**
   * Reads the data generation unless it was tried within the check interval, and returns whether
   * this call read it. A failed read counts as a try.
   */
  private boolean readGenerationIfDue(Instant now) {
    Instant triedAt = generationTriedAt;
    if (triedAt != null
        && Duration.between(triedAt, now).compareTo(GENERATION_CHECK_INTERVAL) < 0) {
      return false;
    }
    generationTriedAt = now;
    try {
      lastGeneration = generations.current();
      return true;
    } catch (DataAccessException e) {
      // The exception's message can quote the database, so only its type is logged.
      LOG.atWarn()
          .addKeyValue("exceptionClass", e.getClass().getName())
          .log("Screener data generation read failed");
      return false;
    }
  }

  private HeldScreenerCopy reload(Trigger trigger, Reason reason, @Nullable ScreenerCopy replaced) {
    // Read before the load: a counter advanced during it causes one further reload.
    Long generationBeforeLoad = lastGeneration;
    loadAttempts++;
    Instant startedAt = clock.instant();
    ScreenerCopy loaded = load(trigger);
    copy = loaded;
    copyGeneration = generationBeforeLoad;
    long durationMs = Duration.between(startedAt, clock.instant()).toMillis();
    logLoaded(trigger, reason, loaded, durationMs, startedAt, replaced);
    recordLoad(trigger, durationMs);
    return new HeldScreenerCopy(loaded, true);
  }

  private void recordLoad(Trigger trigger, long durationMs) {
    try {
      metrics.record(Metric.SCREENER_COPY_LOAD, durationMs, Map.of("Trigger", trigger.wireName));
    } catch (RuntimeException e) {
      LOG.atWarn()
          .addKeyValue("metric", Metric.SCREENER_COPY_LOAD.metricName())
          .addKeyValue("exceptionClass", e.getClass().getName())
          .log("Metric not recorded");
    }
  }

  private ScreenerCopy load(Trigger trigger) {
    try {
      return loader.load();
    } catch (RuntimeException e) {
      // The exception's message can quote the database, so only its type is logged.
      LOG.atWarn()
          .addKeyValue("trigger", trigger.wireName)
          .addKeyValue("exceptionClass", e.getClass().getName())
          .log("Screener copy load failed");
      if (e instanceof DataAccessException failure) {
        throw new ScreenerCopyUnavailableException(failure);
      }
      throw e;
    }
  }

  private void logLoaded(
      Trigger trigger,
      Reason reason,
      ScreenerCopy loaded,
      long durationMs,
      Instant startedAt,
      @Nullable ScreenerCopy replaced) {
    LoggingEventBuilder line =
        LOG.atInfo()
            .addKeyValue("trigger", trigger.wireName)
            .addKeyValue("reason", reason.wireName)
            .addKeyValue("rows", loaded.rows().size())
            .addKeyValue("durationMs", durationMs);
    // Without any BSE summary the copy has no latest trade date; without an earlier copy, no age.
    LocalDate latestTradeDate = loaded.anchorDate();
    if (latestTradeDate != null) {
      line = line.addKeyValue("latestTradeDate", latestTradeDate.toString());
    }
    if (replaced != null) {
      line = line.addKeyValue("replacedAgeSeconds", ageAt(replaced, startedAt).toSeconds());
    }
    long reasons = 0;
    long fallbacks = 0;
    for (ScreenerBond bond : loaded.rows()) {
      YieldReason absent = bond.yieldToMaturity().reason();
      if (absent != null) {
        reasons++;
        if (NoYieldFallbacks.of(absent).equals(bond.noYieldReason())) {
          fallbacks++;
        }
      }
    }
    line.addKeyValue("noYieldReasons", reasons)
        .addKeyValue("noYieldFallbacks", fallbacks)
        .log("Screener copy loaded");
  }

  /** Returns whether the copy is at most {@code lifetime} old at {@code now}. */
  private static boolean isWithin(ScreenerCopy held, Instant now, Duration lifetime) {
    return !ageAt(held, now).minus(lifetime).isPositive();
  }

  private static Duration ageAt(ScreenerCopy held, Instant now) {
    return Duration.between(held.loadedAt(), now);
  }

  /** Why a copy was loaded, as logged (LLD section 20.10). */
  private enum Reason {
    ABSENT("absent"),
    EXPIRED("expired"),
    DATA_CHANGED("dataChanged");

    private final String wireName;

    Reason(String wireName) {
      this.wireName = wireName;
    }
  }

  /** Why a copy is checked: each trigger has its own lifetime and log name (LLD section 20.10). */
  private enum Trigger {
    REQUEST("request", REQUEST_LIFETIME),
    WARM_UP("warmUp", WARM_UP_LIFETIME);

    private final String wireName;
    private final Duration lifetime;

    Trigger(String wireName, Duration lifetime) {
      this.wireName = wireName;
      this.lifetime = lifetime;
    }
  }
}
