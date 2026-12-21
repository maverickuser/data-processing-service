package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerBondFixture.bond;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Acceptance AC-11: issuer groups and their aggregates (LLD section 20.7). */
class IssuerGroupTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-30");

  @Test
  void aggregatesTheRowsOfOneIssuer() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001")
                .issuer("ALPHA")
                .rated("CRISIL", "CRISIL AA")
                .coupon("8.50")
                .redeems(AS_OF.plusYears(3), AS_OF)
                .price("1010")
                .volume(VolumePeriod.ONE_MONTH, 40)
                .volume(VolumePeriod.ONE_DAY, 1)
                .issuerType(IssuerType.NON_PSU)
                .build(),
            bond("INE000000002")
                .issuer("ALPHA")
                .rated("ICRA", "ICRA D")
                .coupon("10")
                .redeems(AS_OF.plusYears(1), AS_OF)
                .price("990.5")
                .volume(VolumePeriod.ONE_MONTH, 2)
                .issuerType(IssuerType.NON_PSU)
                .build(),
            bond("INE000000003")
                .issuer("ALPHA")
                .rated("CRISIL", "CRISIL AAA")
                .rated("ICRA", "ICRA D")
                .coupon(null)
                .redeems(null, AS_OF)
                .price(null)
                .issuerType(IssuerType.NON_PSU)
                .build(),
            bond("INE000000004").issuer("ALPHA").rated("CARE", "WITHDRAWN").build());

    IssuerGroup group = named(IssuerGroup.groupByIssuer(rows, VolumePeriod.ONE_MONTH), "ALPHA");

    assertThat(group.issuerName()).isEqualTo("ALPHA");
    assertThat(group.groupKey()).isEqualTo(new IssuerGroupKey("ALPHA"));
    assertThat(group.bondCount()).isEqualTo(4);
    assertThat(group.bestRating()).isEqualTo(Notch.AAA);
    assertThat(group.worstRating()).isEqualTo(Notch.D);
    assertThat(group.couponMin()).isEqualByComparingTo("8.5");
    assertThat(group.couponMax()).isEqualByComparingTo("10");
    assertThat(group.earliestRedemption()).isEqualTo(AS_OF.plusYears(1));
    assertThat(group.latestRedemption()).isEqualTo(AS_OF.plusYears(3));
    assertThat(group.lowestPrice()).isEqualByComparingTo("990.5");
    assertThat(group.tradedVolume()).isEqualTo(BigInteger.valueOf(42));
    // The fourth row's issuer type is NOT_KNOWN, so the rows differ
    assertThat(group.issuerType()).isEqualTo(IssuerType.NOT_KNOWN);
    assertThat(group.defaultOnRecordCount()).isEqualTo(2);
    assertThat(group.bond()).isNull();
  }

  @Test
  void keepsTheCommonIssuerTypeAndSumsTheRequestedPeriod() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001")
                .issuer("PSU BANK")
                .issuerType(IssuerType.GOVERNMENT_PSU)
                .volume(VolumePeriod.ONE_DAY, 3)
                .volume(VolumePeriod.TWELVE_MONTHS, 300)
                .build(),
            bond("INE000000002")
                .issuer("PSU BANK")
                .issuerType(IssuerType.GOVERNMENT_PSU)
                .volume(VolumePeriod.ONE_DAY, 4)
                .volume(VolumePeriod.TWELVE_MONTHS, 400)
                .build());

    IssuerGroup daily = IssuerGroup.groupByIssuer(rows, VolumePeriod.ONE_DAY).getFirst();
    IssuerGroup yearly = IssuerGroup.groupByIssuer(rows, VolumePeriod.TWELVE_MONTHS).getFirst();

    assertThat(daily.issuerType()).isEqualTo(IssuerType.GOVERNMENT_PSU);
    assertThat(daily.tradedVolume()).isEqualTo(BigInteger.valueOf(7));
    assertThat(yearly.tradedVolume()).isEqualTo(BigInteger.valueOf(700));
  }

  @Test
  void formsOneGroupPerIssuerAndOneForRowsWithoutName() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001").issuer("ALPHA").build(),
            bond("INE000000002").issuer(null).build(),
            bond("INE000000003").issuer("BETA").build(),
            bond("INE000000004").issuer("ALPHA").build(),
            bond("INE000000005").issuer(null).build(),
            bond("INE000000006").issuer("alpha").build());

    List<IssuerGroup> groups = IssuerGroup.groupByIssuer(rows, VolumePeriod.ONE_MONTH);

    assertThat(groups)
        .extracting(IssuerGroup::issuerName, IssuerGroup::bondCount)
        .containsExactlyInAnyOrder(
            tuple("ALPHA", 2), tuple(null, 2), tuple("BETA", 1), tuple("alpha", 1));
    assertThat(groups)
        .filteredOn(group -> group.issuerName() == null)
        .singleElement()
        .satisfies(group -> assertThat(group.groupKey().encode()).isEqualTo("n"));
  }

  @Test
  void carriesTheBondOnlyWhenTheGroupHasOne() {
    ScreenerBond single =
        bond("INE000000001").issuer("SOLO").rated("CARE", "CARE BBB-").coupon("9").build();
    ScreenerBond unrated = bond("INE000000002").issuer("NONE").coupon(null).build();

    List<IssuerGroup> groups =
        IssuerGroup.groupByIssuer(List.of(single, unrated), VolumePeriod.ONE_MONTH);

    IssuerGroup solo = named(groups, "SOLO");
    assertThat(solo.bond()).isEqualTo(single);
    assertThat(solo.bestRating()).isEqualTo(Notch.BBB_MINUS).isEqualTo(solo.worstRating());
    assertThat(solo.couponMin()).isEqualTo(solo.couponMax()).isEqualTo(new BigDecimal("9"));
    IssuerGroup none = named(groups, "NONE");
    assertThat(none.bestRating()).isNull();
    assertThat(none.worstRating()).isNull();
    assertThat(none.couponMin()).isNull();
    assertThat(none.couponMax()).isNull();
    assertThat(none.earliestRedemption()).isNull();
    assertThat(none.latestRedemption()).isNull();
    assertThat(none.lowestPrice()).isNull();
    assertThat(none.tradedVolume()).isZero();
    assertThat(none.defaultOnRecordCount()).isZero();
  }

  @Test
  void returnsNoGroupsForNoRows() {
    assertThat(IssuerGroup.groupByIssuer(List.of(), VolumePeriod.ONE_MONTH)).isEmpty();
  }

  @Test
  void rejectsInconsistentCounts() {
    ScreenerBond row = bond("INE000000001").build();

    assertThatThrownBy(() -> group(0, 0, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> group(2, 3, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> group(2, -1, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> group(1, 0, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> group(2, 0, row)).isInstanceOf(IllegalArgumentException.class);
    assertThat(group(1, 1, row).bond()).isEqualTo(row);
    assertThat(group(2, 2, null).bond()).isNull();
  }

  private static IssuerGroup group(int bondCount, int defaults, @Nullable ScreenerBond bond) {
    return new IssuerGroup(
        "ISSUER",
        bondCount,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        BigInteger.ZERO,
        IssuerType.NOT_KNOWN,
        defaults,
        bond);
  }

  private static IssuerGroup named(List<IssuerGroup> groups, String issuerName) {
    return groups.stream()
        .filter(group -> issuerName.equals(group.issuerName()))
        .findFirst()
        .orElseThrow();
  }
}
