package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerBondFixture.bond;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Test case U-SCR-03, group comparators: the 12 sort × order orders of issuer groups (LLD section
 * 20.7), unknown values last and the unnamed group last.
 */
class ScreenerSortGroupTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-30");

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("everySortAndOrder")
  void putsUnknownValuesLastAndBreaksTiesByIssuerNameWithTheUnnamedGroupLast(
      ScreenerSort sort, SortOrder order, List<IssuerGroup> expected) {
    List<IssuerGroup> shuffled = new ArrayList<>(expected);
    Collections.shuffle(shuffled, new Random(11L));
    shuffled.sort(sort.groupComparator(order));

    assertThat(shuffled).containsExactlyElementsOf(expected);
  }

  static Stream<Arguments> everySortAndOrder() {
    IssuerGroup aaa = group("B").rating(Notch.AAA).build();
    IssuerGroup aaaToo = group("C").rating(Notch.AAA).build();
    IssuerGroup bbb = group("A").rating(Notch.BBB).build();
    IssuerGroup unratedNamed = group("A2").build();
    IssuerGroup unratedUnnamed = group(null).build();

    IssuerGroup highCoupon = group("A").coupon("7", "11.5").build();
    IssuerGroup highCouponToo = group("B").coupon("11.50", "11.50").build();
    IssuerGroup lowCoupon = group("C").coupon("6", "8").build();
    IssuerGroup unknownCoupon = group("D").build();
    IssuerGroup unnamedCoupon = group(null).coupon("2", "9").build();

    IssuerGroup soon = group("Z").redeems(AS_OF.plusDays(10), AS_OF.plusYears(9)).build();
    IssuerGroup late = group("A").redeems(AS_OF.plusYears(2), AS_OF.plusYears(2)).build();
    IssuerGroup undated = group("B").build();
    IssuerGroup undatedUnnamed = group(null).build();

    IssuerGroup cheap = group("Y").price("98").build();
    IssuerGroup dear = group("X").price("1010").build();
    IssuerGroup dearToo = group(null).price("1010.00").build();
    IssuerGroup unpriced = group("A").build();

    // Code-point order, with a supplementary character after U+FF21
    IssuerGroup upper = group("Zeta").build();
    IssuerGroup lower = group("alpha").build();
    IssuerGroup fullWidth = group("Ａ").build();
    IssuerGroup emoji = group("😀").build();
    IssuerGroup unnamed = group(null).build();

    IssuerGroup quiet = group("B").volume(0).build();
    IssuerGroup quietToo = group("C").volume(0).build();
    IssuerGroup busy = group("A").volume(900).build();
    IssuerGroup busyUnnamed = group(null).volume(900).build();

    // A group's yield is its highest shown yield; a group with none is unavailable
    IssuerGroup highest = group("B").ytm("0.0950").build();
    IssuerGroup highestToo = group(null).ytm("0.095").build();
    IssuerGroup middle = group("C").ytm("0.081").build();
    IssuerGroup lowest = group("A").ytm("-0.002").build();
    IssuerGroup noYield = group("A2").build();
    IssuerGroup noYieldUnnamed = group(null).build();

    return Stream.of(
        Arguments.of(
            ScreenerSort.YTM,
            SortOrder.DESC,
            List.of(highest, highestToo, middle, lowest, noYield, noYieldUnnamed)),
        Arguments.of(
            ScreenerSort.YTM,
            SortOrder.ASC,
            List.of(lowest, middle, highest, highestToo, noYield, noYieldUnnamed)),
        Arguments.of(
            ScreenerSort.RATING,
            SortOrder.ASC,
            List.of(aaa, aaaToo, bbb, unratedNamed, unratedUnnamed)),
        Arguments.of(
            ScreenerSort.RATING,
            SortOrder.DESC,
            List.of(bbb, aaa, aaaToo, unratedNamed, unratedUnnamed)),
        Arguments.of(
            ScreenerSort.COUPON,
            SortOrder.DESC,
            List.of(highCoupon, highCouponToo, unnamedCoupon, lowCoupon, unknownCoupon)),
        Arguments.of(
            ScreenerSort.COUPON,
            SortOrder.ASC,
            List.of(lowCoupon, unnamedCoupon, highCoupon, highCouponToo, unknownCoupon)),
        Arguments.of(
            ScreenerSort.MATURITY, SortOrder.ASC, List.of(soon, late, undated, undatedUnnamed)),
        Arguments.of(
            ScreenerSort.MATURITY, SortOrder.DESC, List.of(late, soon, undated, undatedUnnamed)),
        Arguments.of(ScreenerSort.PRICE, SortOrder.ASC, List.of(cheap, dear, dearToo, unpriced)),
        Arguments.of(ScreenerSort.PRICE, SortOrder.DESC, List.of(dear, dearToo, cheap, unpriced)),
        Arguments.of(
            ScreenerSort.ISSUER, SortOrder.ASC, List.of(upper, lower, fullWidth, emoji, unnamed)),
        Arguments.of(
            ScreenerSort.ISSUER, SortOrder.DESC, List.of(emoji, fullWidth, lower, upper, unnamed)),
        Arguments.of(
            ScreenerSort.VOLUME, SortOrder.DESC, List.of(busy, busyUnnamed, quiet, quietToo)),
        Arguments.of(
            ScreenerSort.VOLUME, SortOrder.ASC, List.of(quiet, quietToo, busy, busyUnnamed)));
  }

  @Test
  void ordersGroupsBuiltFromRowsByTheirGroupSortValues() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001").issuer("ALPHA").rated("CARE", "CARE BB").coupon("12").build(),
            bond("INE000000002").issuer("ALPHA").rated("CRISIL", "CRISIL AA").coupon("7").build(),
            bond("INE000000003").issuer("BETA").rated("ICRA", "ICRA AA+").coupon("8").build(),
            bond("INE000000004").issuer(null).rated("CRISIL", "CRISIL AAA").coupon("6").build());
    List<IssuerGroup> groups =
        new ArrayList<>(IssuerGroup.groupByIssuer(rows, VolumePeriod.ONE_MONTH));

    groups.sort(ScreenerSort.RATING.groupComparator(SortOrder.ASC));
    assertThat(groups).extracting(IssuerGroup::issuerName).containsExactly(null, "BETA", "ALPHA");

    groups.sort(ScreenerSort.COUPON.groupComparator(SortOrder.DESC));
    assertThat(groups).extracting(IssuerGroup::issuerName).containsExactly("ALPHA", "BETA", null);
  }

  @Test
  void groupsOfRowsTakeTheirHighestShownYieldAndIgnoreUnavailableOnes() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001").issuer("ALPHA").ytm("0.07").build(),
            bond("INE000000002").issuer("ALPHA").ytm("0.09").build(),
            bond("INE000000003").issuer("ALPHA").outOfRangeYield("0.7").build(),
            bond("INE000000004").issuer("BETA").ytm("0.08").build(),
            bond("INE000000005").issuer("GAMMA").noYield(YieldReason.NO_PRICE).build(),
            bond("INE000000006").issuer("DELTA").outOfRangeYield("0.7").build());
    List<IssuerGroup> groups =
        new ArrayList<>(IssuerGroup.groupByIssuer(rows, VolumePeriod.ONE_MONTH));

    groups.sort(ScreenerSort.YTM.groupComparator(SortOrder.DESC));

    assertThat(groups)
        .extracting(IssuerGroup::issuerName)
        .containsExactly("ALPHA", "BETA", "DELTA", "GAMMA");
    assertThat(groups.getFirst().highestYield()).isEqualByComparingTo("0.09");
    assertThat(groups.get(2).highestYield()).isNull();
  }

  /** A total order over many groups: never equal and antisymmetric. */
  @ParameterizedTest
  @EnumSource(ScreenerSort.class)
  void isTotalOverManyGroups(ScreenerSort sort) {
    Random random = new Random(20261130L);
    List<ScreenerBond> rows = new ArrayList<>();
    for (int i = 0; i < 2_000; i++) {
      ScreenerBondFixture row =
          bond(String.format("INE%09d", i))
              .issuer(random.nextInt(20) == 0 ? null : "ISSUER " + random.nextInt(400))
              .coupon(random.nextInt(4) == 0 ? null : Integer.toString(random.nextInt(16)))
              .price(random.nextInt(4) == 0 ? null : Integer.toString(random.nextInt(50)))
              .redeems(random.nextInt(4) == 0 ? null : AS_OF.plusDays(random.nextInt(400)), AS_OF)
              .volume(VolumePeriod.ONE_MONTH, random.nextInt(3));
      if (random.nextInt(3) == 0) {
        row.ytm("0.0" + random.nextInt(10) + "0000000000");
      }
      if (random.nextInt(3) != 0) {
        row.rated("CRISIL", random.nextBoolean() ? "CRISIL AAA" : "CARE D");
      }
      rows.add(row.build());
    }
    List<IssuerGroup> groups =
        new ArrayList<>(IssuerGroup.groupByIssuer(rows, VolumePeriod.ONE_MONTH));
    for (SortOrder order : SortOrder.values()) {
      Comparator<IssuerGroup> comparator = sort.groupComparator(order);
      groups.sort(comparator);
      for (int i = 1; i < groups.size(); i++) {
        assertThat(comparator.compare(groups.get(i - 1), groups.get(i))).isNegative();
        assertThat(comparator.compare(groups.get(i), groups.get(i - 1))).isPositive();
      }
    }
  }

  private static GroupFixture group(@Nullable String issuerName) {
    return new GroupFixture(issuerName);
  }

  /** Builds an issuer group with chosen sort values; every other value is unknown. */
  private static final class GroupFixture {
    private final @Nullable String issuerName;
    private @Nullable Notch rating;
    private @Nullable BigDecimal couponMin;
    private @Nullable BigDecimal couponMax;
    private @Nullable LocalDate earliest;
    private @Nullable LocalDate latest;
    private @Nullable BigDecimal lowestPrice;
    private @Nullable BigDecimal highestYield;
    private BigInteger volume = BigInteger.ZERO;

    GroupFixture(@Nullable String issuerName) {
      this.issuerName = issuerName;
    }

    GroupFixture rating(Notch notch) {
      rating = notch;
      return this;
    }

    GroupFixture coupon(String min, String max) {
      couponMin = new BigDecimal(min);
      couponMax = new BigDecimal(max);
      return this;
    }

    GroupFixture redeems(LocalDate first, LocalDate last) {
      earliest = first;
      latest = last;
      return this;
    }

    GroupFixture price(String price) {
      lowestPrice = new BigDecimal(price);
      return this;
    }

    GroupFixture ytm(String value) {
      highestYield = new BigDecimal(value);
      return this;
    }

    GroupFixture volume(long units) {
      volume = BigInteger.valueOf(units);
      return this;
    }

    IssuerGroup build() {
      return new IssuerGroup(
          issuerName,
          2,
          rating,
          rating,
          couponMin,
          couponMax,
          earliest,
          latest,
          lowestPrice,
          highestYield,
          volume,
          IssuerType.NOT_KNOWN,
          0,
          null);
    }
  }
}
