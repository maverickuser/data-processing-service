package com.bondplatform.dataprocessing.screener.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.domain.CurrentRatingRow;
import com.bondplatform.dataprocessing.screener.domain.InterestSchedule;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.RatingGrade;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilder;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSecurityRow;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.QueryTimeoutException;

/**
 * Test case U-SCR-06: the as-of date is the {@code Asia/Kolkata} date of the injected clock when
 * the copy loads, and the copy is built from one load (LLD sections 20.6 and 20.9).
 */
class ScreenerCopyLoaderTest {

  private static final LocalDate ANCHOR = LocalDate.parse("2026-11-27");
  private static final Isin RATED = Isin.of("INE000000A01");
  private static final Isin UNRATED = Isin.of("INE000000B01");

  private final List<LocalDate> requestedAsOfDates = new ArrayList<>();

  @ParameterizedTest(name = "{0} -> {1}")
  @CsvSource({
    "2026-11-28T18:29:59Z, 2026-11-28",
    "2026-11-28T18:30:00Z, 2026-11-29",
    "2026-11-27T18:30:00Z, 2026-11-28",
    "2026-12-31T18:30:00Z, 2027-01-01"
  })
  void theAsOfDateIsTheKolkataDateOfTheClockAtLoad(Instant now, LocalDate asOfDate) {
    ScreenerCopy copy = loader(load(), now).load();

    assertThat(copy.asOfDate()).isEqualTo(asOfDate);
    assertThat(copy.loadedAt()).isEqualTo(now);
    assertThat(requestedAsOfDates).containsExactly(asOfDate);
    assertThat(ScreenerCopy.asOfDateAt(now)).isEqualTo(asOfDate);
  }

  @Test
  void buildsEveryRowWithItsOwnRatingsAndTheAnchor() {
    ScreenerCopy copy = loader(load(), Instant.parse("2026-11-28T06:00:00Z")).load();

    assertThat(copy.anchor()).contains(ANCHOR);
    assertThat(copy.rows()).extracting(bond -> bond.isin()).containsExactly(RATED, UNRATED);
    assertThat(copy.rows().get(0).grade()).isEqualTo(RatingGrade.AA);
    assertThat(copy.rows().get(1).grade()).isEqualTo(RatingGrade.UNRATED);
    assertThat(copy.rows().get(1).ratings()).isEmpty();
  }

  @Test
  void withoutAnAnchorTheCopyIsEmpty() {
    ScreenerCopy copy =
        loader(ScreenerLoad.NO_ANCHOR, Instant.parse("2026-11-28T06:00:00Z")).load();

    assertThat(copy.anchor()).isEmpty();
    assertThat(copy.anchorDate()).isNull();
    assertThat(copy.rows()).isEmpty();
  }

  @Test
  void failingSourceBuildsNoCopy() {
    ScreenerSource failing =
        asOfDate -> {
          throw new QueryTimeoutException("statement timeout");
        };
    ScreenerCopyLoader loader =
        new ScreenerCopyLoader(
            failing,
            new ScreenerRowBuilder(NoYieldFallbacks::explain),
            Clock.fixed(Instant.parse("2026-11-28T06:00:00Z"), ZoneOffset.UTC));

    assertThatThrownBy(loader::load).isInstanceOf(QueryTimeoutException.class);
  }

  private ScreenerCopyLoader loader(ScreenerLoad load, Instant now) {
    ScreenerSource source =
        asOfDate -> {
          requestedAsOfDates.add(asOfDate);
          return load;
        };
    return new ScreenerCopyLoader(
        source,
        new ScreenerRowBuilder(NoYieldFallbacks::explain),
        Clock.fixed(now, ZoneOffset.UTC));
  }

  private static ScreenerLoad load() {
    CurrentRatingRow rating =
        new CurrentRatingRow("CRISIL", "AA+", null, null, Instant.parse("2026-01-01T00:00:00Z"));
    return new ScreenerLoad(
        ANCHOR, List.of(security(RATED), security(UNRATED)), Map.of(RATED, List.of(rating)));
  }

  static ScreenerSecurityRow security(Isin isin) {
    Map<VolumePeriod, BigInteger> volumes = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      volumes.put(period, BigInteger.ZERO);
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
