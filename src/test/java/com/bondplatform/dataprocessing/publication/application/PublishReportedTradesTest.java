package com.bondplatform.dataprocessing.publication.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.job.application.JobCompletion;
import com.bondplatform.dataprocessing.job.domain.ClaimedJob;
import com.bondplatform.dataprocessing.job.domain.JobOutcome;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts.Decision;
import com.bondplatform.dataprocessing.publication.domain.ReportedTradeSummary;
import com.bondplatform.dataprocessing.publication.domain.SourceReference;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** U-YLD-24, the publication part: locks, untracked rows, review, completion, failure. */
class PublishReportedTradesTest {

  private static final Instant NOW = Instant.parse("2026-10-01T15:00:00.123456789Z");
  private static final Instant STORED = Instant.parse("2026-10-01T15:00:00.123456Z");
  private static final JobOutcome OUTCOME =
      new JobOutcome(JobStatus.COMPLETED, "{\"sourceRecords\":3}", 0);
  private static final Isin ALPHA = Isin.of("INE090A08UF5");
  private static final Isin BETA = Isin.of("INE261F08EI9");
  private static final Isin UNTRACKED = Isin.of("INE530L07AS4");

  private final ReportedTradeRepository trades = mock(ReportedTradeRepository.class);
  private final PriceBasisReviewer reviewer = mock(PriceBasisReviewer.class);
  private final JobCompletion completion = mock(JobCompletion.class);
  private final ClaimedJob job = mock(ClaimedJob.class, RETURNS_DEEP_STUBS);
  private final PublishReportedTrades publish =
      new PublishReportedTrades(trades, reviewer, completion, Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void publishesTrackedRowsReviewsThemAndFinishesTheJobInOrder() {
    PriceBasisCounts review =
        new PriceBasisCounts(Map.of(new Decision("CLEAN", "DEFAULT"), 2), Map.of("NEW", 2), 0);
    when(trades.lockTracked(any())).thenReturn(List.of(ALPHA, BETA));
    when(reviewer.reviewFor(List.of(ALPHA, BETA), STORED))
        .thenReturn(new YieldWrite(YieldCounts.none().withBasis(review), 0));

    PublishedReportedTrades published =
        publish.publish(job, List.of(row(BETA), row(UNTRACKED), row(ALPHA)), OUTCOME);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<Isin>> locked = ArgumentCaptor.forClass(Collection.class);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<ReportedTradeSummary>> upserted =
        ArgumentCaptor.forClass(Collection.class);
    InOrder order = inOrder(trades, reviewer, completion);
    order.verify(trades).lockTracked(locked.capture());
    order.verify(trades).upsertAll(upserted.capture(), eq(STORED));
    order.verify(reviewer).reviewFor(List.of(ALPHA, BETA), STORED);
    order.verify(completion).complete(job, OUTCOME);
    assertThat(locked.getValue()).containsExactly(BETA, UNTRACKED, ALPHA);
    assertThat(upserted.getValue())
        .extracting(ReportedTradeSummary::isin)
        .containsExactly(BETA, ALPHA);
    assertThat(published)
        .isEqualTo(
            new PublishedReportedTrades(
                2, 1, new YieldWrite(YieldCounts.none().withBasis(review), 0), 0));
  }

  @Test
  void fileWithoutTrackedIsinsStoresNothingAndStillCompletes() {
    when(trades.lockTracked(any())).thenReturn(List.of());
    when(reviewer.reviewFor(List.of(), STORED)).thenReturn(YieldWrite.NONE);

    PublishedReportedTrades published = publish.publish(job, List.of(row(UNTRACKED)), OUTCOME);

    verify(trades).upsertAll(List.of(), STORED);
    verify(completion).complete(job, OUTCOME);
    assertThat(published.rows()).isZero();
    assertThat(published.untracked()).isOne();
  }

  @Test
  void databaseFailureInTheUpsertReviewsNothingAndDoesNotFinishTheJob() {
    when(trades.lockTracked(any())).thenReturn(List.of(ALPHA));
    doThrow(new IllegalStateException("injected")).when(trades).upsertAll(anyList(), any());

    assertThatThrownBy(() -> publish.publish(job, List.of(row(ALPHA)), OUTCOME))
        .isInstanceOf(IllegalStateException.class);

    verifyNoInteractions(reviewer, completion);
  }

  @Test
  void failureInTheReviewDoesNotFinishTheJob() {
    when(trades.lockTracked(any())).thenReturn(List.of(ALPHA));
    when(reviewer.reviewFor(any(), any())).thenThrow(new IllegalStateException("injected"));

    assertThatThrownBy(() -> publish.publish(job, List.of(row(ALPHA)), OUTCOME))
        .isInstanceOf(IllegalStateException.class);

    verifyNoInteractions(completion);
  }

  private static ReportedTradeSummary row(Isin isin) {
    return new ReportedTradeSummary(
        isin,
        TradeDate.parseIso("2026-10-01"),
        ExchangeName.of("BSE"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        new SourceReference(
            JobId.parse("0b6f0a52-6b1e-4d0c-9f43-2f3a5d1c7e10"), "BSE_icdm01102026.csv", "2"));
  }
}
