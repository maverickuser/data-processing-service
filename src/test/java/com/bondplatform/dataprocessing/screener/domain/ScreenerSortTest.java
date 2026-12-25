package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerBondFixture.bond;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Test case U-SCR-03 and acceptance AC-1 and AC-10: the 12 sort × order comparators of LLD section
 * 20.7.
 */
class ScreenerSortTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-30");

  @ParameterizedTest
  @CsvSource({
    "rating, RATING, ASC",
    "coupon, COUPON, DESC",
    "maturity, MATURITY, ASC",
    "price, PRICE, ASC",
    "issuer, ISSUER, ASC",
    "volume, VOLUME, DESC",
    "ytm, YTM, DESC"
  })
  void hasWireNameAndDefaultOrder(String wireName, ScreenerSort sort, SortOrder defaultOrder) {
    assertThat(ScreenerSort.forWireName(wireName)).contains(sort);
    assertThat(sort.wireName()).isEqualTo(wireName);
    assertThat(sort.defaultOrder()).isEqualTo(defaultOrder);
  }

  @Test
  void rejectsUnknownWireNames() {
    assertThat(ScreenerSort.forWireName("Rating")).isEmpty();
    assertThat(ScreenerSort.forWireName("yield")).isEmpty();
    assertThat(SortOrder.forWireName("ASC")).isEmpty();
    assertThat(SortOrder.forWireName("asc")).contains(SortOrder.ASC);
    assertThat(SortOrder.forWireName("desc")).contains(SortOrder.DESC);
    assertThat(SortOrder.DESC.wireName()).isEqualTo("desc");
  }

  @Test
  void defaultOrderIsBestRatedFirstThenCouponDescendingThenIsin() {
    List<ScreenerBond> expected =
        List.of(
            bond("INE000000002").rated("CRISIL", "CRISIL AAA").coupon("9").build(),
            bond("INE000000001").rated("CRISIL", "CRISIL AAA").coupon("8").build(),
            bond("INE000000003").rated("CRISIL", "CRISIL AAA").coupon("8.00").build(),
            bond("INE000000000").rated("CRISIL", "CRISIL AAA").coupon(null).build(),
            bond("INE000000009").rated("CRISIL", "CRISIL AA+").coupon("12").build(),
            bond("INE000000008").rated("CARE", "CARE D").coupon("14").build(),
            bond("INE000000006").rated("ICRA", "WITHDRAWN").coupon("15").build(),
            bond("INE000000007").coupon(null).build());

    assertThat(sorted(expected, ScreenerSort.RATING, SortOrder.ASC))
        .containsExactlyElementsOf(expected);
  }

  @Test
  void ratingDescendingPutsWorstFirstAndUnratedStillLastWithTheSameTieBreak() {
    List<ScreenerBond> expected =
        List.of(
            bond("INE000000008").rated("CARE", "CARE D").coupon("14").build(),
            bond("INE000000009").rated("CRISIL", "CRISIL AA+").coupon("12").build(),
            bond("INE000000002").rated("CRISIL", "CRISIL AAA").coupon("9").build(),
            bond("INE000000001").rated("CRISIL", "CRISIL AAA").coupon("8").build(),
            bond("INE000000000").rated("CRISIL", "CRISIL AAA").coupon(null).build(),
            bond("INE000000006").coupon("15").build(),
            bond("INE000000007").coupon(null).build());

    assertThat(sorted(expected, ScreenerSort.RATING, SortOrder.DESC))
        .containsExactlyElementsOf(expected);
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("everySortAndOrder")
  void putsUnknownValuesLastAndBreaksTiesByIsin(
      ScreenerSort sort, SortOrder order, List<ScreenerBond> expected) {
    assertThat(sorted(expected, sort, order)).containsExactlyElementsOf(expected);
  }

  static Stream<Arguments> everySortAndOrder() {
    ScreenerBond sevenA = bond("INE00000000A").coupon("7").build();
    ScreenerBond sevenB = bond("INE00000000B").coupon("7.0").build();
    ScreenerBond nineQuarter = bond("INE00000000C").coupon("9.25").build();
    ScreenerBond unknownCoupon = bond("INE00000000D").coupon(null).build();
    ScreenerBond unknownCoupon2 = bond("INE00000000E").coupon(null).build();

    ScreenerBond soon = bond("INE00000001A").redeems(AS_OF.plusDays(1), AS_OF).build();
    ScreenerBond late = bond("INE00000001B").redeems(AS_OF.plusYears(5), AS_OF).build();
    ScreenerBond late2 = bond("INE00000001C").redeems(AS_OF.plusYears(5), AS_OF).build();
    ScreenerBond undated = bond("INE00000001D").redeems(null, AS_OF).build();

    ScreenerBond cheap = bond("INE00000002A").price("99.5").build();
    ScreenerBond dear = bond("INE00000002B").price("101000").build();
    ScreenerBond dear2 = bond("INE00000002C").price("101000.00").build();
    ScreenerBond unpriced = bond("INE00000002D").price(null).build();

    // Code-point order: uppercase before lowercase, and a supplementary character (U+1F600)
    // after U+FF21, which UTF-16 code-unit order would put first.
    ScreenerBond upper = bond("INE00000003A").issuer("Zeta").build();
    ScreenerBond lower = bond("INE00000003B").issuer("alpha").build();
    ScreenerBond fullWidth = bond("INE00000003C").issuer("Ａ").build();
    ScreenerBond emoji = bond("INE00000003D").issuer("😀").build();
    ScreenerBond prefix = bond("INE00000003E").issuer("Z").build();
    ScreenerBond nameless = bond("INE00000003F").issuer(null).build();

    ScreenerBond none = bond("INE00000004A").build();
    ScreenerBond none2 = bond("INE00000004B").build();
    ScreenerBond some = bond("INE00000004C").volume(VolumePeriod.ONE_MONTH, 14).build();
    ScreenerBond most = bond("INE00000004D").volume(VolumePeriod.ONE_MONTH, 1200).build();

    // Available yields by value; every reason, an out-of-range value included, is unavailable
    ScreenerBond lowYield = bond("INE00000006A").ytm("0.050000000000").build();
    ScreenerBond highYield = bond("INE00000006B").ytm("0.098700000000").build();
    ScreenerBond highYieldToo = bond("INE00000006C").ytm("0.098700000000").build();
    ScreenerBond negativeYield = bond("INE00000006D").ytm("-0.010000000000").build();
    ScreenerBond zeroYield = bond("INE00000006E").ytm("0.000000000000").build();
    ScreenerBond notYet = bond("INE00000006F").build();
    ScreenerBond matured = bond("INE00000006G").noYield(YieldReason.MATURED).build();
    ScreenerBond outOfRange = bond("INE00000006H").outOfRangeYield("0.600000000000").build();
    ScreenerBond failed = bond("INE00000006I").noYield(YieldReason.CALCULATION_ERROR).build();
    ScreenerBond tooClose = bond("INE00000006J").tooCloseYield("0.332600000000").build();
    // U-SCR-62 (decision 0038): a refused schedule has no yield, so it sorts last
    ScreenerBond refused =
        bond("INE00000006K").noYield(YieldReason.SCHEDULE_DIFFERS_FROM_TERMS).build();

    ScreenerBond aaa = bond("INE00000005A").rated("CRISIL", "CRISIL AAA").build();
    ScreenerBond bbbMinus = bond("INE00000005B").rated("CARE", "CARE BBB-").build();
    ScreenerBond unrated = bond("INE00000005C").build();
    ScreenerBond unrated2 = bond("INE00000005D").rated("ICRA", "[ICRA]A1+").build();

    return Stream.of(
        Arguments.of(
            ScreenerSort.COUPON,
            SortOrder.ASC,
            List.of(sevenA, sevenB, nineQuarter, unknownCoupon, unknownCoupon2)),
        Arguments.of(
            ScreenerSort.COUPON,
            SortOrder.DESC,
            List.of(nineQuarter, sevenA, sevenB, unknownCoupon, unknownCoupon2)),
        Arguments.of(ScreenerSort.MATURITY, SortOrder.ASC, List.of(soon, late, late2, undated)),
        Arguments.of(ScreenerSort.MATURITY, SortOrder.DESC, List.of(late, late2, soon, undated)),
        Arguments.of(ScreenerSort.PRICE, SortOrder.ASC, List.of(cheap, dear, dear2, unpriced)),
        Arguments.of(ScreenerSort.PRICE, SortOrder.DESC, List.of(dear, dear2, cheap, unpriced)),
        Arguments.of(
            ScreenerSort.ISSUER,
            SortOrder.ASC,
            List.of(prefix, upper, lower, fullWidth, emoji, nameless)),
        Arguments.of(
            ScreenerSort.ISSUER,
            SortOrder.DESC,
            List.of(emoji, fullWidth, lower, upper, prefix, nameless)),
        Arguments.of(ScreenerSort.VOLUME, SortOrder.ASC, List.of(none, none2, some, most)),
        Arguments.of(ScreenerSort.VOLUME, SortOrder.DESC, List.of(most, some, none, none2)),
        Arguments.of(
            ScreenerSort.YTM,
            SortOrder.DESC,
            List.of(
                highYield,
                highYieldToo,
                lowYield,
                zeroYield,
                negativeYield,
                notYet,
                matured,
                outOfRange,
                failed,
                tooClose,
                refused)),
        Arguments.of(
            ScreenerSort.YTM,
            SortOrder.ASC,
            List.of(
                negativeYield,
                zeroYield,
                lowYield,
                highYield,
                highYieldToo,
                notYet,
                matured,
                outOfRange,
                failed,
                tooClose,
                refused)),
        Arguments.of(ScreenerSort.RATING, SortOrder.ASC, List.of(aaa, bbbMinus, unrated, unrated2)),
        Arguments.of(
            ScreenerSort.RATING, SortOrder.DESC, List.of(bbbMinus, aaa, unrated, unrated2)));
  }

  @Test
  void volumeSortReadsTheRequestedPeriod() {
    ScreenerBond recent =
        bond("INE000000001")
            .volume(VolumePeriod.ONE_DAY, 50)
            .volume(VolumePeriod.TWELVE_MONTHS, 60)
            .build();
    ScreenerBond older =
        bond("INE000000002")
            .volume(VolumePeriod.ONE_DAY, 0)
            .volume(VolumePeriod.TWELVE_MONTHS, 900)
            .build();

    assertThat(
            sorted(
                List.of(recent, older), ScreenerSort.VOLUME, SortOrder.DESC, VolumePeriod.ONE_DAY))
        .containsExactly(recent, older);
    assertThat(
            sorted(
                List.of(recent, older),
                ScreenerSort.VOLUME,
                SortOrder.DESC,
                VolumePeriod.TWELVE_MONTHS))
        .containsExactly(older, recent);
  }

  /** A total order over a large mixed set: never equal, antisymmetric and consistent with sort. */
  @ParameterizedTest
  @EnumSource(ScreenerSort.class)
  void isTotalOverManyRows(ScreenerSort sort) {
    List<ScreenerBond> rows = mixedRows(2_000);
    for (SortOrder order : SortOrder.values()) {
      Comparator<ScreenerBond> comparator = sort.comparator(order, VolumePeriod.ONE_MONTH);
      List<ScreenerBond> sorted = new ArrayList<>(rows);
      sorted.sort(comparator);
      for (int i = 1; i < sorted.size(); i++) {
        ScreenerBond previous = sorted.get(i - 1);
        ScreenerBond next = sorted.get(i);
        assertThat(comparator.compare(previous, next)).isNegative();
        assertThat(comparator.compare(next, previous)).isPositive();
      }
    }
  }

  private static List<ScreenerBond> mixedRows(int count) {
    Random random = new Random(20261130L);
    String[] ratings = {"CRISIL AAA", "CRISIL AA-", "CARE BB", "CARE D", "WITHDRAWN"};
    List<ScreenerBond> rows = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      ScreenerBondFixture row =
          bond(String.format("INE%09d", i))
              .coupon(random.nextInt(4) == 0 ? null : (random.nextInt(64) / 4.0 + ""))
              .price(random.nextInt(4) == 0 ? null : Integer.toString(random.nextInt(50)))
              .issuer(random.nextInt(4) == 0 ? null : "ISSUER " + random.nextInt(30))
              .redeems(random.nextInt(4) == 0 ? null : AS_OF.plusDays(random.nextInt(400)), AS_OF)
              .volume(VolumePeriod.ONE_MONTH, random.nextInt(5));
      int yieldKind = random.nextInt(6);
      if (yieldKind < 3) {
        row.ytm("0.0" + random.nextInt(100) + "00000000");
      } else if (yieldKind == 3) {
        row.outOfRangeYield("0.600000000000");
      } else if (yieldKind == 4) {
        row.noYield(YieldReason.NO_PRICE);
      }
      if (random.nextInt(5) != 0) {
        row.rated("CRISIL", ratings[random.nextInt(ratings.length)]);
      }
      rows.add(row.build());
    }
    Collections.shuffle(rows, random);
    return rows;
  }

  private static List<ScreenerBond> sorted(
      List<ScreenerBond> expected, ScreenerSort sort, SortOrder order) {
    return sorted(expected, sort, order, VolumePeriod.ONE_MONTH);
  }

  private static List<ScreenerBond> sorted(
      List<ScreenerBond> rows, ScreenerSort sort, SortOrder order, VolumePeriod period) {
    List<ScreenerBond> shuffled = new ArrayList<>(rows);
    Collections.reverse(shuffled);
    Collections.shuffle(shuffled, new Random(7L));
    shuffled.sort(sort.comparator(order, period));
    return shuffled;
  }
}
