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
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Test case U-SCR-21, decision 0015: the volume series use case chooses the bonds from the copy and
 * reads the window that ends on the copy's anchor date (LLD section 20.13).
 */
class GetScreenerVolumesTest {

  private record Read(Set<Isin> isins, LocalDate fromExclusive, LocalDate to) {}

  private final List<Read> reads = new ArrayList<>();

  @Test
  void bondScopeReadsTheBondAloneOverTheWindowEndingOnTheAnchorDate() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, null, null, 0);
    ScreenerBond sibling = row(isin(2), "Acme", null, null, null, null, 0);

    DatedVolumeSeries series =
        useCase(List.of(bond, sibling))
            .find(bond.isin(), VolumeScope.BOND, VolumePeriod.ONE_MONTH, VolumeBucket.DAY)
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
  }

  @Test
  void issuerScopeReadsEveryBondOfTheCopyWithTheSameIssuerName() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, null, null, 0);
    ScreenerBond sibling = row(isin(2), "Acme", null, null, null, null, 0);
    ScreenerBond other = row(isin(3), "Other", null, null, null, null, 0);

    DatedVolumeSeries series =
        useCase(List.of(bond, sibling, other))
            .find(bond.isin(), VolumeScope.ISSUER, VolumePeriod.TWELVE_MONTHS, VolumeBucket.MONTH)
            .orElseThrow();

    assertThat(reads.getFirst().isins()).containsExactlyInAnyOrder(bond.isin(), sibling.isin());
    assertThat(series.bondCount()).isEqualTo(2);
  }

  @Test
  void issuerScopeOfNamelessBondIsRefusedBeforeAnyRead() {
    ScreenerBond nameless = row(isin(4), null, null, null, null, null, 0);
    GetScreenerVolumes useCase = useCase(List.of(nameless));

    assertThatThrownBy(
            () ->
                useCase.find(
                    nameless.isin(), VolumeScope.ISSUER, VolumePeriod.ONE_MONTH, VolumeBucket.DAY))
        .isInstanceOf(IssuerNotOnRecordException.class)
        .hasMessage("The bond has no issuer name on record");
    assertThat(reads).isEmpty();
  }

  @Test
  void bondOutsideTheCopyHasNoSeriesAndNothingIsRead() {
    GetScreenerVolumes useCase = useCase(List.of(row(isin(1), "Acme", null, null, null, null, 0)));

    assertThat(
            useCase.find(
                Isin.of(isin(9)), VolumeScope.BOND, VolumePeriod.ONE_MONTH, VolumeBucket.DAY))
        .isEmpty();
    assertThat(reads).isEmpty();
  }

  private GetScreenerVolumes useCase(List<ScreenerBond> rows) {
    return new GetScreenerVolumes(
        new SettableHolder(copy(rows)),
        (isins, fromExclusive, to) -> {
          reads.add(new Read(isins, fromExclusive, to));
          return new DailyVolumes(List.of(to), Map.of(to, BigInteger.valueOf(5)));
        });
  }
}
