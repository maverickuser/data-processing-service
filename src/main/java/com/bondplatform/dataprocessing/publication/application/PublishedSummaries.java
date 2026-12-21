package com.bondplatform.dataprocessing.publication.application;

import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.Set;

/**
 * What {@link PublishDailyMarketSummaries#publish} returns once its transaction has committed.
 *
 * @param created the ISINs whose securities the publication created; their details are already
 *     requested, as are those of the existing securities asked for again
 * @param yields what the yield step wrote, for the metric the caller records
 */
public record PublishedSummaries(Set<Isin> created, YieldWrite yields) {

  /** Copies the set. */
  public PublishedSummaries {
    created = Set.copyOf(created);
  }
}
