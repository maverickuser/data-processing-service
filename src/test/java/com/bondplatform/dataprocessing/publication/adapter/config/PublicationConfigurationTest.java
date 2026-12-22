package com.bondplatform.dataprocessing.publication.adapter.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bondplatform.dataprocessing.job.application.JobCompletion;
import com.bondplatform.dataprocessing.publication.application.PriceBasisReviewer;
import com.bondplatform.dataprocessing.publication.application.ReportedTradeRepository;
import java.time.Clock;
import org.junit.jupiter.api.Test;

class PublicationConfigurationTest {

  @Test
  void createsTheReportedTradesPublicationWithoutReadingAnything() {
    ReportedTradeRepository trades = mock(ReportedTradeRepository.class);
    PriceBasisReviewer reviewer = mock(PriceBasisReviewer.class);
    Clock clock = mock(Clock.class);

    assertThat(
            new PublicationConfiguration()
                .publishReportedTrades(trades, reviewer, mock(JobCompletion.class), clock))
        .isNotNull();
    verifyNoInteractions(trades, reviewer, clock);
  }
}
