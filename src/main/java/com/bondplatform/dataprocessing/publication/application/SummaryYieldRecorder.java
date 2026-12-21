package com.bondplatform.dataprocessing.publication.application;

import com.bondplatform.dataprocessing.publication.domain.DailyMarketSummary;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import java.time.Instant;
import java.util.List;

/**
 * What the bhavcopy publication hands its accepted summaries to, in its own transaction (LLD
 * sections 24.1 and 24.7). Declared here so that {@code publication} names no {@code bondyield}
 * type; {@code bondyield} implements it.
 */
public interface SummaryYieldRecorder {

  /**
   * Records one yield record for every BSE summary in the list. A database failure propagates and
   * fails the caller's transaction; a defect in one bond's calculation does not.
   *
   * @param summaries the accepted summaries of the file, any exchange
   * @param now the transaction's time, stored as the records' {@code computed_at}
   * @return the number of records written per headline outcome
   */
  YieldCounts recordFor(List<DailyMarketSummary> summaries, Instant now);
}
