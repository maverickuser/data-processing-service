package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.bondyield.application.RecomputeProgress;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** U-YLD-12: the recompute entry point's event and answer. */
class YieldRecomputeHandlerTest {

  private final List<@Nullable Isin> started = new ArrayList<>();
  private final YieldRecomputeHandler handler =
      new YieldRecomputeHandler(
          after -> {
            started.add(after);
            return new RecomputeProgress(
                false,
                Isin.of("INE000000002"),
                2,
                5,
                YieldCounts.of(List.of("AVAILABLE", "NO_PRICE")));
          });

  private static Map<String, Object> event(@Nullable Object afterIsin) {
    Map<String, Object> inner = new HashMap<>();
    inner.put("afterIsin", afterIsin);
    return Map.of("recomputeYields", inner);
  }

  @Test
  void nullAfterIsinStartsAtTheBeginningAndAnswersTheProgress() {
    Map<String, Object> answer = handler.handleRequest(event(null), new FixedLambdaContext());

    assertThat(started).containsExactly((Isin) null);
    assertThat(answer)
        .containsEntry("done", false)
        .containsEntry("nextIsin", "INE000000002")
        .containsEntry("isins", 2)
        .containsEntry("summaries", 5)
        .containsEntry("outcomes", Map.of("AVAILABLE", 1, "NO_PRICE", 1));
    assertThat(answer.keySet())
        .containsExactly("done", "nextIsin", "isins", "summaries", "outcomes");
  }

  @Test
  void anIsinResumesFromIt() {
    handler.handleRequest(event("ine000000001"), new FixedLambdaContext());

    assertThat(started).containsExactly(Isin.of("INE000000001"));
  }

  @Test
  void progressWithNoNextIsinAnswersNull() {
    YieldRecomputeHandler empty =
        new YieldRecomputeHandler(
            after -> new RecomputeProgress(true, null, 0, 0, YieldCounts.none()));

    assertThat(empty.handleRequest(event(null), new FixedLambdaContext()))
        .containsEntry("done", true)
        .containsEntry("nextIsin", null);
  }

  @Test
  void anyOtherShapeFailsNamingNoValue() {
    Map<String, Object> twoMembers = new HashMap<>(event(null));
    twoMembers.put("extra", "SECRET-VALUE");
    Map<String, Object> extraInner =
        Map.of("recomputeYields", Map.of("afterIsin", "INE000000001", "x", "SECRET"));
    List<Map<String, Object>> invalid =
        List.of(
            Map.of(),
            twoMembers,
            extraInner,
            Map.of("other", "SECRET-VALUE"),
            Map.of("recomputeYields", "SECRET-VALUE"),
            Map.of("recomputeYields", Map.of()),
            Map.of("recomputeYields", Map.of("other", "SECRET-VALUE")),
            event("SECRET-VALUE"),
            event("INE00000000"),
            event("INE0000000012"),
            event("INE00000000-"),
            event(12));
    for (Map<String, Object> bad : invalid) {
      assertThatThrownBy(() -> handler.handleRequest(bad, new FixedLambdaContext()))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Invalid recompute event");
    }
    assertThat(started).isEmpty();
    assertThatThrownBy(() -> YieldRecomputeHandler.afterIsinOf(null))
        .hasMessage("Invalid recompute event");
    assertThat(Collections.emptyList()).isEmpty();
  }

  @Test
  void failureOfTheRunFailsTheInvocation() {
    YieldRecomputeHandler failing =
        new YieldRecomputeHandler(
            after -> {
              throw new IllegalStateException("database");
            });

    assertThatThrownBy(() -> failing.handleRequest(event(null), new FixedLambdaContext()))
        .isInstanceOf(IllegalStateException.class);
  }
}
