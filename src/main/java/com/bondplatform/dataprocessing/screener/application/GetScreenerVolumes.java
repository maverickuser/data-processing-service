package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.screener.domain.DatedVolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.LiquidityStatistics;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.TradingChart;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
import com.bondplatform.dataprocessing.screener.domain.VolumeRange;
import com.bondplatform.dataprocessing.screener.domain.VolumeRead;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.screener.domain.VolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.VolumeWindow;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Answers a bond's or its issuer's traded volume over a period ending on the copy's anchor date or
 * over chosen days, in day, week or month bars (LLD section 20.13, decision 0015), with the
 * window's liquidity statistics (decision 0016) and, for day bars, its trading chart (decision
 * 0045) from the same read.
 */
public class GetScreenerVolumes {

  private final ScreenerCopyHolder holder;
  private final VolumeSource source;

  /** Creates the use case. */
  public GetScreenerVolumes(ScreenerCopyHolder holder, VolumeSource source) {
    this.holder = holder;
    this.source = source;
  }

  /**
   * Returns the volume series of a bond or its issuer.
   *
   * @param isin the bond
   * @param scope the bond alone, or every bond of the copy with its issuer name
   * @param window the period or the chosen days
   * @param bucket the bar length
   * @param range the reader's size range, which the chart marks, or {@code null} without one
   * @return the series, or empty when the bond is not in the copy
   * @throws IssuerNotOnRecordException for {@code ISSUER} when the bond has no issuer name
   * @throws ScreenerCopyUnavailableException when the copy is due and its load fails
   * @throws org.springframework.dao.DataAccessException when the read fails
   */
  public Optional<DatedVolumeSeries> find(
      Isin isin,
      VolumeScope scope,
      VolumeWindow window,
      VolumeBucket bucket,
      @Nullable VolumeRange range) {
    ScreenerCopy copy = holder.current().copy();
    Optional<ScreenerBond> row =
        copy.rows().stream().filter(bond -> bond.isin().equals(isin)).findFirst();
    return row.map(bond -> series(copy, bond, scope, window, bucket, range));
  }

  private DatedVolumeSeries series(
      ScreenerCopy copy,
      ScreenerBond bond,
      VolumeScope scope,
      VolumeWindow window,
      VolumeBucket bucket,
      @Nullable VolumeRange range) {
    Set<Isin> isins = bonds(copy, bond, scope);
    // A copy with rows always has an anchor date
    LocalDate anchor = Objects.requireNonNull(copy.anchorDate());
    VolumeWindow.Days days = window.days(anchor);
    boolean daily = bucket == VolumeBucket.DAY;
    // Only the chart of a single bond shows its price and yield, so no other request reads them
    Isin detailed = daily && scope == VolumeScope.BOND ? bond.isin() : null;
    VolumeRead read = source.read(isins, days.first().minusDays(1), days.last(), detailed);
    DailyVolumes volumes = read.volumes();
    return new DatedVolumeSeries(
        anchor,
        copy.asOfDate(),
        scope,
        window.period(),
        bucket,
        days.first(),
        days.last(),
        isins.size(),
        VolumeSeries.of(volumes, bucket),
        LiquidityStatistics.of(volumes),
        daily ? TradingChart.of(volumes, read.trades(), scope, range) : null);
  }

  private static Set<Isin> bonds(ScreenerCopy copy, ScreenerBond bond, VolumeScope scope) {
    if (scope == VolumeScope.BOND) {
      return Set.of(bond.isin());
    }
    String issuer = bond.issuerName();
    if (issuer == null) {
      throw new IssuerNotOnRecordException();
    }
    return copy.rows().stream()
        .filter(row -> Objects.equals(row.issuerName(), issuer))
        .map(ScreenerBond::isin)
        .collect(Collectors.toUnmodifiableSet());
  }
}
