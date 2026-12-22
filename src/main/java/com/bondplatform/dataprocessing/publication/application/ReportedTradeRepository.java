package com.bondplatform.dataprocessing.publication.application;

import com.bondplatform.dataprocessing.publication.domain.ReportedTradeSummary;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** Stores BSE's reported trades of the securities this service tracks (LLD section 26.1). */
public interface ReportedTradeRepository {

  /**
   * Locks the listed securities that exist, in ISIN order, until the transaction ends.
   *
   * @return the ISINs that have a security, in ISIN order; the others are untracked
   */
  List<Isin> lockTracked(Collection<Isin> isins);

  /**
   * Inserts each summary, or replaces the stored one with the same security, trade date and
   * exchange, every value included, {@code null} too; the creation time of a replaced row is kept.
   * Every security must exist.
   *
   * @param recordedAt stored as the creation time of new rows and the update time of all
   */
  void upsertAll(Collection<ReportedTradeSummary> summaries, Instant recordedAt);
}
