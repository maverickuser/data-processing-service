package com.bondplatform.dataprocessing.lambda;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.bondplatform.dataprocessing.DataProcessingApplication;
import com.bondplatform.dataprocessing.admission.application.ReadmissionBatch;
import com.bondplatform.dataprocessing.admission.application.ReadmissionCounts;
import com.bondplatform.dataprocessing.admission.application.ReadmitStoredJobs;
import com.bondplatform.dataprocessing.admission.application.RefetchList;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.admission.domain.ReprocessLabel;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Lambda entry point of the {@code source-reprocess} function (LLD section 25.5), invoked only by
 * the owner's workflow. The event is exactly one of {@code {"reprocessSources": {"dataset",
 * "label", "afterGroup"}}} and {@code {"listRefetch": {"afterIsin"}}}; any other shape fails the
 * invocation with a message naming the member and never a value. A reprocess run starts no group
 * once 4 minutes of the function's 5 have passed. Each invocation that answers ends with the line
 * {@code Reprocess batch}; one that fails after its input was accepted logs {@code Reprocess batch
 * failed} and is failed with the exception's type alone, never the label, a key or a database
 * detail.
 */
public class SourceReprocessHandler
    implements RequestHandler<Map<String, Object>, Map<String, Object>> {

  /** How long a reprocess run may start groups, of the function's 5-minute timeout. */
  static final Duration BUDGET = Duration.ofMinutes(4);

  private static final Logger LOG = LoggerFactory.getLogger(SourceReprocessHandler.class);
  private static final String REPROCESS = "reprocessSources";
  private static final String REFETCH = "listRefetch";
  private static final Pattern ISIN_SHAPE = Pattern.compile("[A-Z0-9]{12}");
  private static final Pattern DATE_SHAPE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

  private final ReadmitStoredJobs readmit;
  private final RefetchList refetch;
  private final Clock clock;

  /** Used by Lambda: starts the application context without a web server. */
  public SourceReprocessHandler() {
    this(
        new SpringApplicationBuilder(DataProcessingApplication.class)
            .web(WebApplicationType.NONE)
            .run());
  }

  private SourceReprocessHandler(ConfigurableApplicationContext context) {
    this(
        context.getBean(ReadmitStoredJobs.class),
        context.getBean(RefetchList.class),
        context.getBean(Clock.class));
  }

  /** Creates a handler over the given use cases and clock. */
  SourceReprocessHandler(ReadmitStoredJobs readmit, RefetchList refetch, Clock clock) {
    this.readmit = readmit;
    this.refetch = refetch;
    this.clock = clock;
  }

  /**
   * Validates the event, then runs it. Invalid input fails with an {@link IllegalArgumentException}
   * naming the member and logs nothing; any failure after the input was accepted logs {@code
   * Reprocess batch failed} and fails with a {@link ReprocessBatchFailed} carrying only the
   * original exception's type, so neither the log nor the runtime's error report holds a label, a
   * reprocess key, SQL or a database detail.
   */
  @Override
  public Map<String, Object> handleRequest(@Nullable Map<String, Object> event, Context context) {
    if (event == null || event.size() != 1) {
      throw new IllegalArgumentException(
          "A reprocess event has exactly one member, " + REPROCESS + " or " + REFETCH);
    }
    Instant started = clock.instant();
    String mode = event.keySet().iterator().next();
    Supplier<Map<String, Object>> work = accepted(event, mode, started);
    try {
      return work.get();
    } catch (RuntimeException e) {
      String exceptionClass = e.getClass().getName();
      LOG.warn("Reprocess batch failed, mode={}, exceptionClass={}", mode, exceptionClass);
      throw new ReprocessBatchFailed(exceptionClass);
    }
  }

  /** Validates every member of the event and returns its work, not yet started. */
  private Supplier<Map<String, Object>> accepted(
      Map<String, Object> event, String mode, Instant started) {
    if (REPROCESS.equals(mode)) {
      Map<?, ?> members = members(event, REPROCESS, Set.of("dataset", "label", "afterGroup"));
      ReprocessDataset dataset = datasetOf(members.get("dataset"));
      ReprocessLabel label = labelOf(members.get("label"));
      OrderingGroup afterGroup = groupOf(dataset, members.get("afterGroup"));
      return () -> reprocess(dataset, label, afterGroup, started);
    }
    if (REFETCH.equals(mode)) {
      Isin afterIsin = isinOf(members(event, REFETCH, Set.of("afterIsin")).get("afterIsin"));
      return () -> listRefetch(afterIsin, started);
    }
    throw new IllegalArgumentException(
        "A reprocess event has exactly one member, " + REPROCESS + " or " + REFETCH);
  }

  private Map<String, Object> reprocess(
      ReprocessDataset dataset,
      ReprocessLabel label,
      @Nullable OrderingGroup afterGroup,
      Instant started) {
    ReadmissionBatch batch = readmit.readmit(dataset, label, afterGroup, started.plus(BUDGET));
    ReadmissionCounts counts = batch.counts();
    LOG.info(
        "Reprocess batch, mode={}, dataset={}, admitted={}, alreadyAdmitted={},"
            + " previouslyFailed={}, skipped={}, unsent={}, delivered={}, done={}, stopReason={},"
            + " durationMs={}",
        REPROCESS,
        dataset,
        counts.admitted(),
        counts.alreadyAdmitted(),
        counts.previouslyFailed(),
        counts.skipped(),
        batch.unsent(),
        batch.delivered(),
        batch.done(),
        batch.stopReason(),
        millisSince(started));
    Map<String, Object> answer = new LinkedHashMap<>();
    answer.put("done", batch.done());
    answer.put("nextGroup", batch.nextGroup() == null ? null : batch.nextGroup().value());
    answer.put("stopReason", batch.stopReason() == null ? null : batch.stopReason().name());
    answer.put("admitted", counts.admitted());
    answer.put("alreadyAdmitted", counts.alreadyAdmitted());
    answer.put("previouslyFailed", counts.previouslyFailed());
    answer.put("skipped", counts.skipped());
    answer.put("unsent", batch.unsent());
    answer.put("delivered", batch.delivered());
    return answer;
  }

  private Map<String, Object> listRefetch(@Nullable Isin afterIsin, Instant started) {
    RefetchList.Page page = refetch.page(afterIsin);
    LOG.info(
        "Reprocess batch, mode={}, isins={}, done={}, durationMs={}",
        REFETCH,
        page.isins().size(),
        page.done(),
        millisSince(started));
    Map<String, Object> answer = new LinkedHashMap<>();
    answer.put("done", page.done());
    answer.put("nextIsin", page.nextIsin() == null ? null : page.nextIsin().value());
    answer.put("isins", page.isins().stream().map(Isin::value).toList());
    return answer;
  }

  /** Returns the object of {@code mode}, which must hold exactly the given members. */
  private static Map<?, ?> members(Map<String, Object> event, String mode, Set<String> names) {
    if (!(event.get(mode) instanceof Map<?, ?> members)) {
      throw new IllegalArgumentException(mode + " must be an object");
    }
    for (String name : names) {
      if (!members.containsKey(name)) {
        throw new IllegalArgumentException(mode + "." + name + " is missing");
      }
    }
    if (members.size() != names.size()) {
      throw new IllegalArgumentException(mode + " has an unknown member");
    }
    return members;
  }

  private static ReprocessDataset datasetOf(@Nullable Object value) {
    if ("BSE".equals(value)) {
      return ReprocessDataset.BSE;
    }
    if ("NSDL".equals(value)) {
      return ReprocessDataset.NSDL;
    }
    throw new IllegalArgumentException(REPROCESS + ".dataset must be BSE or NSDL");
  }

  private static ReprocessLabel labelOf(@Nullable Object value) {
    try {
      if (value instanceof String text) {
        return new ReprocessLabel(text);
      }
    } catch (IllegalArgumentException e) {
      // The label's own message names no value; this one names the member.
    }
    throw new IllegalArgumentException(
        REPROCESS + ".label must be 1 to 40 characters of a-z, 0-9 and -");
  }

  /** Reads a cursor of the dataset's group form: {@code trade-date:YYYY-MM-DD} or {@code isin:}. */
  private static @Nullable OrderingGroup groupOf(ReprocessDataset dataset, @Nullable Object value) {
    if (value == null) {
      return null;
    }
    if (value instanceof String text) {
      if (dataset == ReprocessDataset.NSDL
          && text.startsWith("isin:")
          && ISIN_SHAPE.matcher(text.substring(5)).matches()) {
        return new OrderingGroup(text);
      }
      if (dataset == ReprocessDataset.BSE
          && text.startsWith("trade-date:")
          && isTradeDate(text.substring(11))) {
        return new OrderingGroup(text);
      }
    }
    throw new IllegalArgumentException(
        REPROCESS + ".afterGroup must be null or an ordering group of the dataset");
  }

  private static boolean isTradeDate(String text) {
    if (!DATE_SHAPE.matcher(text).matches()) {
      return false;
    }
    try {
      TradeDate.parseIso(text);
      return true;
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static @Nullable Isin isinOf(@Nullable Object value) {
    if (value == null) {
      return null;
    }
    if (value instanceof String text && ISIN_SHAPE.matcher(text).matches()) {
      return Isin.of(text);
    }
    throw new IllegalArgumentException(REFETCH + ".afterIsin must be null or an ISIN");
  }

  private long millisSince(Instant started) {
    return Duration.between(started, clock.instant()).toMillis();
  }

  /**
   * The failure of an invocation whose input was accepted. Its message names only the type of the
   * exception it replaces, and it keeps no cause, so the runtime's error report holds no value.
   */
  public static final class ReprocessBatchFailed extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** Creates the failure naming the type of the exception it replaces. */
    ReprocessBatchFailed(String exceptionClass) {
      super("Reprocess batch failed, exceptionClass=" + exceptionClass);
    }
  }
}
