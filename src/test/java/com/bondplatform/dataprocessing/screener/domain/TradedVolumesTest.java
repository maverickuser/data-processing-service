package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Test case U-SCR-13: a row's traded-volume sums, exact and complete (LLD section 20.6). */
class TradedVolumesTest {

  @Test
  void keepsEachPeriodsSumExactly() {
    Map<VolumePeriod, BigInteger> sums = allPeriods(BigInteger.ZERO);
    BigInteger large = new BigInteger("123456789012345678901234567890");
    sums.put(VolumePeriod.TWELVE_MONTHS, large);

    TradedVolumes volumes = new TradedVolumes(sums);

    assertThat(volumes.forPeriod(VolumePeriod.TWELVE_MONTHS)).isEqualTo(large);
    assertThat(volumes.forPeriod(VolumePeriod.ONE_DAY)).isEqualTo(BigInteger.ZERO);
  }

  @Test
  void isNotChangedByTheCallersMapAndIsUnmodifiable() {
    Map<VolumePeriod, BigInteger> sums = allPeriods(BigInteger.ONE);
    TradedVolumes volumes = new TradedVolumes(sums);

    sums.put(VolumePeriod.ONE_WEEK, BigInteger.TEN);

    assertThat(volumes.forPeriod(VolumePeriod.ONE_WEEK)).isEqualTo(BigInteger.ONE);
    assertThatThrownBy(() -> volumes.byPeriod().put(VolumePeriod.ONE_WEEK, BigInteger.TEN))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void rejectsMissingPeriod() {
    Map<VolumePeriod, BigInteger> sums = allPeriods(BigInteger.ONE);
    sums.remove(VolumePeriod.SEVEN_MONTHS);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> new TradedVolumes(sums))
        .withMessage("Traded volumes must have a sum for every period");
  }

  @Test
  void rejectsNegativeSum() {
    Map<VolumePeriod, BigInteger> sums = allPeriods(BigInteger.ONE);
    sums.put(VolumePeriod.ONE_MONTH, BigInteger.valueOf(-1));

    assertThatIllegalArgumentException()
        .isThrownBy(() -> new TradedVolumes(sums))
        .withMessage("Traded volumes must not be negative");
  }

  private static Map<VolumePeriod, BigInteger> allPeriods(BigInteger sum) {
    Map<VolumePeriod, BigInteger> sums = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      sums.put(period, sum);
    }
    return sums;
  }
}
