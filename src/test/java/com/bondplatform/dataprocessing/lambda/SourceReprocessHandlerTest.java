package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.admission.application.ReadmissionBatch;
import com.bondplatform.dataprocessing.admission.application.ReadmissionCounts;
import com.bondplatform.dataprocessing.admission.application.ReadmitStoredJobs;
import com.bondplatform.dataprocessing.admission.application.RefetchList;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.admission.domain.ReprocessLabel;
import com.bondplatform.dataprocessing.admission.domain.ReprocessStopReason;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;

/** U-ADM-07, the handler's input cases and answer (decision 0026, LLD 25.5 and 25.6). */
class SourceReprocessHandlerTest {

  private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
  private static final String SECRET = "secret-label-7";

  private final ReadmitStoredJobs readmit = mock(ReadmitStoredJobs.class);
  private final RefetchList refetch = mock(RefetchList.class);
  private final SourceReprocessHandler handler =
      new SourceReprocessHandler(readmit, refetch, Clock.fixed(NOW, ZoneOffset.UTC));
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(SourceReprocessHandler.class);

  @BeforeEach
  void attach() {
    log.start();
    logger.addAppender(log);
  }

  @AfterEach
  void detach() {
    logger.detachAppender(log);
  }

  private static Map<String, Object> reprocess(
      @Nullable Object dataset, @Nullable Object label, @Nullable Object afterGroup) {
    Map<String, Object> inner = new HashMap<>();
    inner.put("dataset", dataset);
    inner.put("label", label);
    inner.put("afterGroup", afterGroup);
    return Map.of("reprocessSources", inner);
  }

  private static Map<String, Object> refetchFrom(@Nullable Object afterIsin) {
    Map<String, Object> inner = new HashMap<>();
    inner.put("afterIsin", afterIsin);
    return Map.of("listRefetch", inner);
  }

  private Map<String, Object> handle(@Nullable Map<String, Object> event) {
    return handler.handleRequest(event, new FixedLambdaContext());
  }

  @Test
  void reprocessPassesTheFourMinuteDeadlineAndAnswersEveryCount() {
    when(readmit.readmit(any(), any(), any(), any()))
        .thenReturn(
            new ReadmissionBatch(
                false,
                new OrderingGroup("isin:INE000000A01"),
                ReprocessStopReason.TIME_BUDGET,
                new ReadmissionCounts(1, 2, 3, 4),
                5,
                6));

    Map<String, Object> answer = handle(reprocess("NSDL", SECRET, "isin:INE000000A00"));

    verify(readmit)
        .readmit(
            ReprocessDataset.NSDL,
            new ReprocessLabel(SECRET),
            new OrderingGroup("isin:INE000000A00"),
            NOW.plus(Duration.ofMinutes(4)));
    assertThat(answer)
        .containsExactly(
            Map.entry("done", false),
            Map.entry("nextGroup", "isin:INE000000A01"),
            Map.entry("stopReason", "TIME_BUDGET"),
            Map.entry("admitted", 1),
            Map.entry("alreadyAdmitted", 2),
            Map.entry("previouslyFailed", 3),
            Map.entry("skipped", 4),
            Map.entry("unsent", 5),
            Map.entry("delivered", 6));
    assertThat(log.list).hasSize(1);
    assertThat(log.list.get(0).getFormattedMessage())
        .isEqualTo(
            "Reprocess batch, mode=reprocessSources, dataset=NSDL, admitted=1, alreadyAdmitted=2,"
                + " previouslyFailed=3, skipped=4, unsent=5, delivered=6, done=false,"
                + " stopReason=TIME_BUDGET, durationMs=0")
        .doesNotContain(SECRET, "INE000000A01");
  }

  @Test
  void finishedReprocessAnswersNullCursorAndReason() {
    when(readmit.readmit(any(), any(), any(), any()))
        .thenReturn(new ReadmissionBatch(true, null, null, ReadmissionCounts.NONE, 0, 0));

    Map<String, Object> answer = handle(reprocess("BSE", "a", "trade-date:2026-12-01"));

    verify(readmit)
        .readmit(
            ReprocessDataset.BSE,
            new ReprocessLabel("a"),
            new OrderingGroup("trade-date:2026-12-01"),
            NOW.plus(Duration.ofMinutes(4)));
    assertThat(answer).containsEntry("done", true);
    assertThat(answer).containsEntry("nextGroup", null).containsEntry("stopReason", null);
  }

  @Test
  void nullCursorStartsAtTheFirstGroup() {
    when(readmit.readmit(any(), any(), any(), any()))
        .thenReturn(new ReadmissionBatch(true, null, null, ReadmissionCounts.NONE, 0, 0));

    handle(reprocess("BSE", "a", null));

    verify(readmit)
        .readmit(ReprocessDataset.BSE, new ReprocessLabel("a"), null, NOW.plusSeconds(240));
  }

  @Test
  void listRefetchAnswersThePage() {
    when(refetch.page(Isin.of("INE000000A01")))
        .thenReturn(
            new RefetchList.Page(
                false,
                Isin.of("INE000000C01"),
                List.of(Isin.of("INE000000B01"), Isin.of("INE000000C01"))));

    Map<String, Object> answer = handle(refetchFrom("INE000000A01"));

    assertThat(answer)
        .containsExactly(
            Map.entry("done", false),
            Map.entry("nextIsin", "INE000000C01"),
            Map.entry("isins", List.of("INE000000B01", "INE000000C01")));
    assertThat(log.list.get(0).getFormattedMessage())
        .isEqualTo("Reprocess batch, mode=listRefetch, isins=2, done=false, durationMs=0");
  }

  @Test
  void listRefetchFromTheStartAnswersNullWhenDone() {
    when(refetch.page(null)).thenReturn(new RefetchList.Page(true, null, List.of()));

    assertThat(handle(refetchFrom(null)))
        .containsEntry("done", true)
        .containsEntry("nextIsin", null)
        .containsEntry("isins", List.of());
  }

  @Test
  void eventWithoutExactlyOneKnownMemberFails() {
    Map<String, Object> two = new HashMap<>(reprocess("BSE", "a", null));
    two.put("listRefetch", Map.of());
    for (Map<String, Object> event :
        List.<Map<String, Object>>of(Map.of(), two, Map.of(SECRET, 1))) {
      assertThatIllegalArgumentException()
          .isThrownBy(() -> handle(event))
          .withMessage("A reprocess event has exactly one member, reprocessSources or listRefetch");
    }
    assertThatIllegalArgumentException().isThrownBy(() -> handle(null));
    verifyNoInteractions(readmit, refetch);
  }

  @Test
  void memberThatIsNotAnObjectFails() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> handle(Map.of("listRefetch", SECRET)))
        .withMessage("listRefetch must be an object");
  }

  @Test
  void missingMemberIsNamed() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> handle(Map.of("reprocessSources", Map.of("dataset", "BSE", "label", "a"))))
        .withMessage("reprocessSources.afterGroup is missing");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> handle(Map.of("listRefetch", Map.of())))
        .withMessage("listRefetch.afterIsin is missing");
  }

  @Test
  void unknownMemberFailsWithoutRepeatingIt() {
    Map<String, Object> inner = new HashMap<>();
    inner.put("afterIsin", null);
    inner.put(SECRET, "x");

    assertThatIllegalArgumentException()
        .isThrownBy(() -> handle(Map.of("listRefetch", inner)))
        .withMessage("listRefetch has an unknown member");
  }

  @ParameterizedTest
  @ValueSource(strings = {"bse", "NSE", "BSE ", ""})
  void datasetOtherThanBseOrNsdlFails(String dataset) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> handle(reprocess(dataset, "a", null)))
        .withMessage("reprocessSources.dataset must be BSE or NSDL");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "Upper", "with:colon", "under_score", "a%", SECRET + SECRET + SECRET})
  void labelOutsideItsFormFailsWithoutRepeatingIt(String label) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> handle(reprocess("NSDL", label, null)))
        .withMessage("reprocessSources.label must be 1 to 40 characters of a-z, 0-9 and -");
  }

  @Test
  void labelThatIsNotTextFails() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> handle(reprocess("NSDL", 7, null)))
        .withMessageStartingWith("reprocessSources.label");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "isin:ine000000a01",
        "isin:INE000000A0",
        "trade-date:2026-12-01",
        "INE000000A01",
        "isin:INE000000A01 "
      })
  void nsdlCursorOutsideItsGroupFormFails(String cursor) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> handle(reprocess("NSDL", "a", cursor)))
        .withMessage(
            "reprocessSources.afterGroup must be null or an ordering group of the dataset");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "trade-date:2026-02-30",
        "trade-date:26-12-01",
        "isin:INE000000A01",
        "trade-date:"
      })
  void bseCursorOutsideItsGroupFormFails(String cursor) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> handle(reprocess("BSE", "a", cursor)))
        .withMessage(
            "reprocessSources.afterGroup must be null or an ordering group of the dataset");
  }

  @Test
  void cursorThatIsNotTextFails() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> handle(reprocess("BSE", "a", 5)))
        .withMessageStartingWith("reprocessSources.afterGroup");
  }

  @ParameterizedTest
  @ValueSource(strings = {"ine000000a01", "INE000000A0", "INE000000A011"})
  void afterIsinOutsideItsFormFails(String isin) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> handle(refetchFrom(isin)))
        .withMessage("listRefetch.afterIsin must be null or an ISIN");
  }

  @Test
  void programmingErrorFailsTheInvocationAndLogsOnlyItsType() {
    when(readmit.readmit(any(), any(), any(), any()))
        .thenThrow(new IllegalStateException("A reprocess identity is held by another job"));

    assertThatThrownBy(() -> handle(reprocess("NSDL", SECRET, null)))
        .isExactlyInstanceOf(SourceReprocessHandler.ReprocessBatchFailed.class)
        .hasMessage("Reprocess batch failed, exceptionClass=java.lang.IllegalStateException")
        .hasNoCause();

    assertThat(log.list).hasSize(1);
    assertThat(log.list.get(0).getFormattedMessage())
        .isEqualTo(
            "Reprocess batch failed, mode=reprocessSources,"
                + " exceptionClass=java.lang.IllegalStateException")
        .doesNotContain(SECRET, "reprocess:");
  }

  // R1 (review of #162): an IllegalArgumentException from inside the work, after the input was
  // accepted, is a failed batch, not invalid input: it logs the WARN and its message never leaves.
  @Test
  void illegalArgumentAfterTheInputWasAcceptedFailsTheBatch() {
    when(readmit.readmit(any(), any(), any(), any()))
        .thenThrow(new IllegalArgumentException("bad row for reprocess:" + SECRET + ":job"));

    assertThatThrownBy(() -> handle(reprocess("BSE", SECRET, null)))
        .isExactlyInstanceOf(SourceReprocessHandler.ReprocessBatchFailed.class)
        .hasMessage("Reprocess batch failed, exceptionClass=java.lang.IllegalArgumentException")
        .hasNoCause();

    assertThat(log.list)
        .singleElement()
        .satisfies(
            line -> {
              assertThat(line.getLevel()).isEqualTo(Level.WARN);
              assertThat(line.getFormattedMessage())
                  .isEqualTo(
                      "Reprocess batch failed, mode=reprocessSources,"
                          + " exceptionClass=java.lang.IllegalArgumentException");
            });
  }

  // R2 (review of #162): a database failure's message, SQL and key never reach the log or the
  // runtime's error report, which prints the thrown exception's message, stack trace and causes.
  @Test
  void databaseFailureRethrowsOnlyItsType() {
    String detail =
        "ERROR: duplicate key value violates unique constraint; Key (idempotency_key)=(reprocess:"
            + SECRET
            + ":trade-date:2026-10-01) already exists; SQL [insert into ingestion_requests ...]";
    when(readmit.readmit(any(), any(), any(), any()))
        .thenThrow(new DataIntegrityViolationException(detail, new SQLException(detail)));

    Throwable thrown = catchThrowable(() -> handle(reprocess("BSE", SECRET, null)));

    assertThat(thrown)
        .isExactlyInstanceOf(SourceReprocessHandler.ReprocessBatchFailed.class)
        .hasNoCause()
        .hasMessage(
            "Reprocess batch failed,"
                + " exceptionClass=org.springframework.dao.DataIntegrityViolationException");
    StringWriter report = new StringWriter();
    thrown.printStackTrace(new PrintWriter(report));
    assertThat(report.toString()).doesNotContain(SECRET, "reprocess:", "SQL", "Key (");
    assertThat(log.list).hasSize(1);
    assertThat(log.list.get(0).getFormattedMessage()).doesNotContain(SECRET, "reprocess:", "SQL");
    assertThat(log.list.get(0).getThrowableProxy()).isNull();
  }

  @Test
  void refetchFailureFailsTheBatchOfItsMode() {
    when(refetch.page(any())).thenThrow(new IllegalArgumentException("INE000000A01"));

    assertThatThrownBy(() -> handle(refetchFrom(null)))
        .isExactlyInstanceOf(SourceReprocessHandler.ReprocessBatchFailed.class)
        .hasMessageNotContaining("INE000000A01");

    assertThat(log.list.get(0).getFormattedMessage())
        .isEqualTo(
            "Reprocess batch failed, mode=listRefetch,"
                + " exceptionClass=java.lang.IllegalArgumentException");
  }

  @Test
  void invalidInputLogsNothing() {
    assertThatIllegalArgumentException().isThrownBy(() -> handle(reprocess("X", SECRET, null)));
    assertThatIllegalArgumentException().isThrownBy(() -> handle(refetchFrom("x")));

    assertThat(log.list).isEmpty();
    verifyNoInteractions(readmit, refetch);
  }
}
