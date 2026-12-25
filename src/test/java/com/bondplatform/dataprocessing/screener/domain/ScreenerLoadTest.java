package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The raw values of one screener load and the copy built from them (LLD section 20.9). */
class ScreenerLoadTest {

  private static final LocalDate ANCHOR = LocalDate.parse("2026-11-27");
  private static final Isin ISIN = Isin.of("INE000000A01");
  private static final CurrentRatingRow RATING =
      new CurrentRatingRow("ICRA", "A", null, null, Instant.parse("2026-01-01T00:00:00Z"));

  @Test
  void keepsUnmodifiableCopiesAndLooksUpRatingsByIsin() {
    List<ScreenerSecurityRow> securities = new ArrayList<>(List.of(security(ISIN)));
    List<CurrentRatingRow> ratings = new ArrayList<>(List.of(RATING));

    ScreenerLoad load = new ScreenerLoad(ANCHOR, securities, Map.of(ISIN, ratings));
    securities.clear();
    ratings.clear();

    assertThat(load.securities()).hasSize(1);
    assertThat(load.currentRatingsOf(ISIN)).containsExactly(RATING);
    assertThat(load.currentRatingsOf(Isin.of("INE000000B01"))).isEmpty();
    assertThat(load.anchorDate()).isEqualTo(ANCHOR);
    assertThat(ScreenerLoad.NO_ANCHOR.anchorDate()).isNull();
  }

  @Test
  void refusesRowsWithoutAnAnchor() {
    assertThatThrownBy(() -> new ScreenerLoad(null, List.of(security(ISIN)), Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ScreenerLoad(null, List.of(), Map.of(ISIN, List.of(RATING))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesTheSameSecurityTwice() {
    assertThatThrownBy(
            () -> new ScreenerLoad(ANCHOR, List.of(security(ISIN), security(ISIN)), Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void copyWithoutAnchorHasNoRows() {
    ScreenerBond bond =
        new ScreenerRowBuilder(NoYieldFallbacks::explain).build(security(ISIN), List.of(), ANCHOR);
    Instant loadedAt = Instant.parse("2026-11-28T06:00:00Z");
    List<ScreenerBond> rows = new ArrayList<>(List.of(bond));

    ScreenerCopy copy = new ScreenerCopy(rows, ANCHOR, ANCHOR, loadedAt);
    rows.clear();

    assertThat(copy.rows()).containsExactly(bond);
    assertThatThrownBy(() -> new ScreenerCopy(List.of(bond), null, ANCHOR, loadedAt))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new ScreenerCopy(List.of(), null, ANCHOR, loadedAt).anchor()).isEmpty();
  }

  private static ScreenerSecurityRow security(Isin isin) {
    Map<VolumePeriod, BigInteger> volumes = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      volumes.put(period, BigInteger.ONE);
    }
    return new ScreenerSecurityRow(
        isin,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        new LastTrade(ANCHOR, null, null, null),
        new TradedVolumes(volumes),
        InterestSchedule.NONE,
        null,
        false,
        null,
        null,
        List.of(),
        null,
        null,
        null,
        null);
  }
}
