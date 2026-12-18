package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerBondFixture.bond;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Test case U-SCR-19, decision 0014: the trading table of LLD section 20.12. */
class TradingSummaryTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-30");

  @Test
  void sumsTheIssuersBondsMaturedOnesIncludedForEachPeriodInOrder() {
    ScreenerBond own =
        bond("INE000000001")
            .issuer("Acme")
            .volume(VolumePeriod.ONE_WEEK, 2)
            .volume(VolumePeriod.ONE_MONTH, 5)
            .volume(VolumePeriod.THREE_MONTHS, 9)
            .volume(VolumePeriod.SIX_MONTHS, 20)
            .build();
    ScreenerBond sibling =
        bond("INE000000002")
            .issuer("Acme")
            .redeems(AS_OF.minusDays(3), AS_OF)
            .volume(VolumePeriod.ONE_WEEK, 1)
            .volume(VolumePeriod.SIX_MONTHS, 4)
            .build();
    ScreenerBond other =
        bond("INE000000003").issuer("ACME").volume(VolumePeriod.ONE_WEEK, 50).build();

    TradingSummary summary = TradingSummary.of(own, List.of(own, sibling, other));

    assertThat(summary.issuerBondCount()).isEqualTo(2);
    assertThat(summary.periods())
        .extracting(TradingSummary.PeriodVolume::period)
        .containsExactly(
            VolumePeriod.ONE_WEEK,
            VolumePeriod.ONE_MONTH,
            VolumePeriod.THREE_MONTHS,
            VolumePeriod.SIX_MONTHS);
    assertThat(summary.periods())
        .extracting(TradingSummary.PeriodVolume::bond)
        .containsExactly(big(2), big(5), big(9), big(20));
    assertThat(summary.periods())
        .extracting(TradingSummary.PeriodVolume::issuer)
        .containsExactly(big(3), big(5), big(9), big(24));
  }

  @Test
  void bondWithoutIssuerNameHasNoIssuerVolumeOrCount() {
    ScreenerBond unnamed =
        bond("INE000000004").issuer(null).volume(VolumePeriod.ONE_WEEK, 7).build();
    ScreenerBond alsoUnnamed =
        bond("INE000000005").issuer(null).volume(VolumePeriod.ONE_WEEK, 7).build();

    TradingSummary summary = TradingSummary.of(unnamed, List.of(unnamed, alsoUnnamed));

    assertThat(summary.issuerBondCount()).isNull();
    assertThat(summary.periods().getFirst().bond()).isEqualTo(big(7));
    assertThat(summary.periods()).allSatisfy(period -> assertThat(period.issuer()).isNull());
  }

  private static BigInteger big(long value) {
    return BigInteger.valueOf(value);
  }
}
