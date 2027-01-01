package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/**
 * The scale of a trading chart's volume bars: capped, so one exceptional day does not flatten the
 * others (LLD section 20.13, rule 2). The cap and the typical (median) units are {@code null}
 * without a traded day; the ranks are 1 to 3 for the above-cap days with the most units.
 */
record ChartVolumeScale(
    @Nullable BigInteger cap, @Nullable BigInteger typical, Map<LocalDate, Integer> topRanks) {

  private static final int CAP_PERCENTILE = 95;
  private static final int TYPICAL_PERCENTILE = 50;
  private static final int RANKED_DAYS = 3;
  private static final Comparator<Entry<LocalDate, BigInteger>> LARGEST_THEN_LATEST =
      Entry.<LocalDate, BigInteger>comparingByValue()
          .thenComparing(Entry.comparingByKey())
          .reversed();

  /** Works out the scale from the units of each traded day, all above 0. */
  static ChartVolumeScale of(Map<LocalDate, BigInteger> tradedUnits) {
    if (tradedUnits.isEmpty()) {
      return new ChartVolumeScale(null, null, Map.of());
    }
    List<BigInteger> ascending = tradedUnits.values().stream().sorted().toList();
    BigInteger cap = VolumeSeries.nearestRank(ascending, CAP_PERCENTILE);
    List<LocalDate> largest =
        tradedUnits.entrySet().stream()
            .filter(day -> day.getValue().compareTo(cap) > 0)
            .sorted(LARGEST_THEN_LATEST)
            .limit(RANKED_DAYS)
            .map(Entry::getKey)
            .toList();
    Map<LocalDate, Integer> ranks =
        IntStream.range(0, largest.size())
            .boxed()
            .collect(Collectors.toUnmodifiableMap(largest::get, index -> index + 1));
    return new ChartVolumeScale(
        cap, VolumeSeries.nearestRank(ascending, TYPICAL_PERCENTILE), ranks);
  }

  /** The height of a day's bar as a percentage of a full one; 0 for a day without units. */
  BigDecimal barHeightPercent(BigInteger units) {
    return cap == null
        ? MarketDayAxis.ZERO_PERCENT
        : MarketDayAxis.percentOf(new BigDecimal(units.min(cap)), new BigDecimal(cap));
  }

  /** Whether a day's units are more than a full bar shows. */
  boolean isAboveCap(BigInteger units) {
    return cap != null && units.compareTo(cap) > 0;
  }
}
