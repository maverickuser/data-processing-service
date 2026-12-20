package com.bondplatform.dataprocessing.screener.application;

import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.ANCHOR;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.AS_OF;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.copy;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.isin;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.application.ScreenerRows.SettableHolder;
import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.screener.domain.DatedVolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.LiquidityStatistics;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.screener.domain.VolumeWindow;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Test case U-SCR-21, decisions 0015 and 0016: the volume series use case chooses the bonds from
 * the copy, reads the window that ends on the copy's anchor date once (LLD section 20.13), and
 * gives the statistics of the same daily volumes.
 */
class GetScreenerVolumesTest {

  private record Read(Set<Isin> isins, LocalDate fromExclusive, LocalDate to) {}

  private final List<Read> reads = new ArrayList<>();

  @Test
  void chosenDaysAreTheWindowReadAndTheSeriesHasNoPeriod() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, null, null, 0);

    DatedVolumeSeries series =
        useCase(List.of(bond))
            .find(
                bond.isin(),
                VolumeScope.BOND,
                new VolumeWindow(null, ANCHOR.minusDays(4), ANCHOR.minusDays(1)),
                VolumeBucket.DAY)
            .orElseThrow();

    assertThat(reads)
        .containsExactly(new Read(Set.of(bond.isin()), ANCHOR.minusDays(5), ANCHOR.minusDays(1)));
    assertThat(series.period()).isNull();
    assertThat(series.firstDay()).isEqualTo(ANCHOR.minusDays(4));
    assertThat(series.lastDay()).isEqualTo(ANCHOR.minusDays(1));
  }

  @Test
  void bondScopeReadsTheBondAloneOverTheWindowEndingOnTheAnchorDate() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, null, null, 0);
    ScreenerBond sibling = row(isin(2), "Acme", null, null, null, null, 0);

    DatedVolumeSeries series =
        useCase(List.of(bond, sibling))
            .find(
                bond.isin(),
                VolumeScope.BOND,
                VolumeWindow.of(VolumePeriod.ONE_MONTH),
                VolumeBucket.DAY)
            .orElseThrow();

    LocalDate fromExclusive = VolumePeriod.ONE_MONTH.windowStartExclusive(ANCHOR);
    assertThat(reads).containsExactly(new Read(Set.of(bond.isin()), fromExclusive, ANCHOR));
    assertThat(series.latestTradeDate()).isEqualTo(ANCHOR);
    assertThat(series.asOfDate()).isEqualTo(AS_OF);
    assertThat(series.firstDay()).isEqualTo(fromExclusive.plusDays(1));
    assertThat(series.bondCount()).isEqualTo(1);
    assertThat(series.scope()).isEqualTo(VolumeScope.BOND);
    assertThat(series.period()).isEqualTo(VolumePeriod.ONE_MONTH);
    assertThat(series.bucket()).isEqualTo(VolumeBucket.DAY);
    assertThat(series.series().totalUnits()).isEqualTo(BigInteger.valueOf(5));
    assertThat(series.statistics())
        .isEqualTo(new LiquidityStatistics(ANCHOR.minusDays(2), 3, 2, 1, ANCHOR));
  }

  @Test
  void issuerScopeReadsEveryBondOfTheCopyWithTheSameIssuerName() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, null, null, 0);
    ScreenerBond sibling = row(isin(2), "Acme", null, null, null, null, 0);
    ScreenerBond other = row(isin(3), "Other", null, null, null, null, 0);

    DatedVolumeSeries series =
        useCase(List.of(bond, sibling, other))
            .find(
                bond.isin(),
                VolumeScope.ISSUER,
                VolumeWindow.of(VolumePeriod.TWELVE_MONTHS),
                VolumeBucket.MONTH)
            .orElseThrow();

    assertThat(reads).hasSize(1);
    assertThat(reads.getFirst().isins()).containsExactlyInAnyOrder(bond.isin(), sibling.isin());
    assertThat(series.bondCount()).isEqualTo(2);
    assertThat(series.statistics())
        .isEqualTo(new LiquidityStatistics(ANCHOR.minusDays(2), 3, 2, 1, ANCHOR));
  }

  @Test
  void issuerScopeOfNamelessBondIsRefusedBeforeAnyRead() {
    ScreenerBond nameless = row(isin(4), null, null, null, null, null, 0);
    GetScreenerVolumes useCase = useCase(List.of(nameless));

    assertThatThrownBy(
            () ->
                useCase.find(
                    nameless.isin(),
                    VolumeScope.ISSUER,
                    VolumeWindow.of(VolumePeriod.ONE_MONTH),
                    VolumeBucket.DAY))
        .isInstanceOf(IssuerNotOnRecordException.class)
        .hasMessage("The bond has no issuer name on record");
    assertThat(reads).isEmpty();
  }

  @Test
  void bondOutsideTheCopyHasNoSeriesAndNothingIsRead() {
    GetScreenerVolumes useCase = useCase(List.of(row(isin(1), "Acme", null, null, null, null, 0)));

    assertThat(
            useCase.find(
                Isin.of(isin(9)),
                VolumeScope.BOND,
                VolumeWindow.of(VolumePeriod.ONE_MONTH),
                VolumeBucket.DAY))
        .isEmpty();
    assertThat(reads).isEmpty();
  }

  private GetScreenerVolumes useCase(List<ScreenerBond> rows) {
    return new GetScreenerVolumes(
        new SettableHolder(copy(rows)),
        (isins, fromExclusive, to) -> {
          reads.add(new Read(isins, fromExclusive, to));
          // Market days before the first trade are not counted; the gap after it is
          return new DailyVolumes(
              List.of(to.minusDays(3), to.minusDays(2), to.minusDays(1), to),
              Map.of(to.minusDays(2), BigInteger.TWO, to, BigInteger.valueOf(3)));
        });
  }
}
