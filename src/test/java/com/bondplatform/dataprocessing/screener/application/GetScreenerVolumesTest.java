package com.bondplatform.dataprocessing.screener.application;

import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.ANCHOR;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.AS_OF;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.copy;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.isin;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.application.ScreenerRows.SettableHolder;
import com.bondplatform.dataprocessing.screener.domain.DailyTrade;
import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.screener.domain.DatedVolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.LiquidityStatistics;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.TradingChart;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.VolumeRange;
import com.bondplatform.dataprocessing.screener.domain.VolumeRead;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.screener.domain.VolumeWindow;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Test cases U-SCR-21 and U-SCR-84, decisions 0015, 0016 and 0045: the volume series use case
 * chooses the bonds from the copy, reads the window that ends on the copy's anchor date once (LLD
 * section 20.13), and gives the statistics of the same daily volumes.
 */
class GetScreenerVolumesTest {

  private record Read(
      Set<Isin> isins, LocalDate fromExclusive, LocalDate to, @Nullable Isin detailed) {}

  private static final DailyTrade TRADE =
      new DailyTrade(
          new BigDecimal("101.2500"),
          BigInteger.valueOf(7),
          new BigDecimal("2530000.50"),
          YieldFigure.shown(new BigDecimal("0.081234567890")),
          null,
          null);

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
                VolumeBucket.DAY,
                null)
            .orElseThrow();

    assertThat(reads)
        .containsExactly(
            new Read(Set.of(bond.isin()), ANCHOR.minusDays(5), ANCHOR.minusDays(1), bond.isin()));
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
                VolumeBucket.DAY,
                null)
            .orElseThrow();

    LocalDate fromExclusive = VolumePeriod.ONE_MONTH.windowStartExclusive(ANCHOR);
    assertThat(reads)
        .containsExactly(new Read(Set.of(bond.isin()), fromExclusive, ANCHOR, bond.isin()));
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
                VolumeBucket.MONTH,
                null)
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
                    VolumeBucket.DAY,
                    null))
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
                VolumeBucket.DAY,
                null))
        .isEmpty();
    assertThat(reads).isEmpty();
  }

  /** U-SCR-84, decision 0045: a bond's day bars ask for its trades and chart them. */
  @Test
  void dayBarsOfBondAskForItsTradesAndCarryTheChart() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, null, null, 0);

    TradingChart chart =
        Objects.requireNonNull(
            find(
                    bond,
                    VolumeScope.BOND,
                    VolumeBucket.DAY,
                    new VolumeRange(BigInteger.TWO, BigInteger.TWO))
                .chart());

    assertThat(reads).extracting(Read::detailed).containsExactly(bond.isin());
    assertThat(chart.days()).hasSize(4);
    assertThat(chart.days().getLast().closePrice()).isEqualTo(TRADE.closePrice());
    assertThat(chart.days().getLast().numberOfTrades()).isEqualTo(TRADE.numberOfTrades());
    assertThat(chart.days().getLast().turnover()).isEqualTo(TRADE.turnover());
    assertThat(chart.sizeFilter()).isEqualTo(new TradingChart.SizeFilter(1, 2));
  }

  /** U-SCR-84: an issuer's day bars have a chart without prices, so no trades are asked for. */
  @Test
  void dayBarsOfAnIssuerCarryTheChartWithoutAskingForTrades() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, null, null, 0);

    TradingChart chart =
        Objects.requireNonNull(find(bond, VolumeScope.ISSUER, VolumeBucket.DAY, null).chart());

    assertThat(reads).extracting(Read::detailed).containsOnlyNulls().hasSize(1);
    assertThat(chart.hasTrade()).isTrue();
    assertThat(chart.days()).allSatisfy(day -> assertThat(day.closePrice()).isNull());
    assertThat(chart.sizeFilter()).isNull();
  }

  /** U-SCR-84: week and month bars have no chart, and no trades are asked for. */
  @ParameterizedTest
  @EnumSource(names = {"WEEK", "MONTH"})
  void longerBarsHaveNoChartAndAskForNoTrades(VolumeBucket bucket) {
    ScreenerBond bond = row(isin(1), "Acme", null, null, null, null, 0);

    for (VolumeScope scope : VolumeScope.values()) {
      assertThat(find(bond, scope, bucket, null).chart()).as(scope.name()).isNull();
    }

    assertThat(reads).extracting(Read::detailed).containsOnlyNulls().hasSize(2);
  }

  private DatedVolumeSeries find(
      ScreenerBond bond, VolumeScope scope, VolumeBucket bucket, @Nullable VolumeRange range) {
    return useCase(List.of(bond))
        .find(bond.isin(), scope, VolumeWindow.of(VolumePeriod.ONE_MONTH), bucket, range)
        .orElseThrow();
  }

  private GetScreenerVolumes useCase(List<ScreenerBond> rows) {
    return new GetScreenerVolumes(
        new SettableHolder(copy(rows)),
        (isins, fromExclusive, to, detailed) -> {
          reads.add(new Read(isins, fromExclusive, to, detailed));
          // Market days before the first trade are not counted; the gap after it is
          return new VolumeRead(
              new DailyVolumes(
                  List.of(to.minusDays(3), to.minusDays(2), to.minusDays(1), to),
                  Map.of(to.minusDays(2), BigInteger.TWO, to, BigInteger.valueOf(3))),
              detailed == null ? Map.of() : Map.of(to, TRADE));
        });
  }
}
