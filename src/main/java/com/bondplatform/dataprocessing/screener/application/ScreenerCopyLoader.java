package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilder;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Loads a new screener copy (LLD section 20.9): reads the raw values through {@link ScreenerSource}
 * and builds every row with {@link ScreenerRowBuilder}. Nothing calls it while the application
 * starts, so no copy is ever part of a SnapStart snapshot (LLD section 23.1).
 */
public class ScreenerCopyLoader {

  private final ScreenerSource source;
  private final ScreenerRowBuilder rowBuilder;
  private final Clock clock;

  /** Creates the loader. */
  public ScreenerCopyLoader(ScreenerSource source, ScreenerRowBuilder rowBuilder, Clock clock) {
    this.source = source;
    this.rowBuilder = rowBuilder;
    this.clock = clock;
  }

  /**
   * Loads a copy. Its load time is the injected clock's instant when the load starts, and its as-of
   * date that instant's date in {@code Asia/Kolkata}.
   *
   * @return the new copy; without any BSE summary it has no anchor date and no rows
   * @throws org.springframework.dao.DataAccessException when the source fails; no copy is built
   */
  public ScreenerCopy load() {
    Instant loadedAt = clock.instant();
    LocalDate asOfDate = ScreenerCopy.asOfDateAt(loadedAt);
    ScreenerLoad load = source.load(asOfDate);
    List<ScreenerBond> rows =
        load.securities().stream()
            .map(
                security ->
                    rowBuilder.build(security, load.currentRatingsOf(security.isin()), asOfDate))
            .toList();
    return new ScreenerCopy(rows, load.anchorDate(), asOfDate, loadedAt);
  }
}
