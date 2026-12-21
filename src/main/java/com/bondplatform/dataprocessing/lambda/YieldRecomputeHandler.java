package com.bondplatform.dataprocessing.lambda;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.bondplatform.dataprocessing.DataProcessingApplication;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeProgress;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeStoredYields;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * Lambda entry point of the {@code yield-recompute} function (LLD section 24.8), invoked directly
 * by the owner's script and by nothing else. The event is {@code {"recomputeYields": {"afterIsin":
 * null or an ISIN}}}; the answer says whether the run is {@code done}, the {@code nextIsin} to
 * resume from, and the counts. Any other event fails the invocation with "Invalid recompute event",
 * naming no value; a database failure propagates.
 */
public class YieldRecomputeHandler
    implements RequestHandler<Map<String, Object>, Map<String, Object>> {

  private static final String EVENT_MEMBER = "recomputeYields";
  private static final String AFTER_MEMBER = "afterIsin";
  private static final Pattern ISIN_SHAPE = Pattern.compile("[A-Za-z0-9]{12}");

  private final Function<@Nullable Isin, RecomputeProgress> recompute;

  /** Used by Lambda: starts the application context without a web server. */
  public YieldRecomputeHandler() {
    this(
        new SpringApplicationBuilder(DataProcessingApplication.class)
                .web(WebApplicationType.NONE)
                .run()
                .getBean(RecomputeStoredYields.class)
            ::run);
  }

  /** Creates a handler that runs the given recompute. */
  YieldRecomputeHandler(Function<@Nullable Isin, RecomputeProgress> recompute) {
    this.recompute = recompute;
  }

  @Override
  public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
    RecomputeProgress progress = recompute.apply(afterIsinOf(event));
    Map<String, Object> answer = new LinkedHashMap<>();
    answer.put("done", progress.done());
    answer.put("nextIsin", progress.nextIsin() == null ? null : progress.nextIsin().value());
    answer.put("isins", progress.isins());
    answer.put("summaries", progress.summaries());
    answer.put("outcomes", progress.counts().byOutcome());
    return answer;
  }

  /**
   * Reads the starting point from the event.
   *
   * @throws IllegalArgumentException with no value in its message, if the event has any other shape
   */
  static @Nullable Isin afterIsinOf(@Nullable Map<String, Object> event) {
    if (event != null
        && event.size() == 1
        && event.get(EVENT_MEMBER) instanceof Map<?, ?> inner
        && inner.size() == 1
        && inner.containsKey(AFTER_MEMBER)) {
      Object after = inner.get(AFTER_MEMBER);
      if (after == null) {
        return null;
      }
      if (after instanceof String text && ISIN_SHAPE.matcher(text).matches()) {
        return Isin.of(text);
      }
    }
    throw new IllegalArgumentException("Invalid recompute event");
  }
}
