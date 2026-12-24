package com.bondplatform.dataprocessing.publication.application;

import com.bondplatform.dataprocessing.publication.domain.YieldWrite;

/**
 * What {@link PublishReportedTrades#publish} returns once its transaction has committed, for the
 * {@code Reported trades published} log line (LLD section 26.8).
 *
 * @param rows the rows published, one per tracked ISIN
 * @param untracked the accepted rows not published because their ISIN has no security
 * @param review what the price-basis review decided and recomputed, for the log line and the {@code
 *     icdm} metrics
 * @param durationMillis the milliseconds the publication took, 0 or more
 */
public record PublishedReportedTrades(
    int rows, int untracked, YieldWrite review, long durationMillis) {}
