package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerBondFixture.bond;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.ScreenerPosition.AfterBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerPosition.AfterGroup;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Acceptance AC-3 and the failure mode of task D10: the keyset position of a screener page (LLD
 * section 20.7) round-trips as text, and malformed text decodes to empty.
 */
class ScreenerPositionTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-30");

  private static final ScreenerBond KNOWN =
      bond("INE831R08076")
          .issuer("Société: A\nB 😀 3:4")
          .rated("CRISIL", "CRISIL AA+")
          .coupon("8.940")
          .redeems(AS_OF.plusYears(2), AS_OF)
          .price("101.5000")
          .ytm("0.081234567890")
          .volume(VolumePeriod.ONE_MONTH, 12_345)
          .build();

  private static final ScreenerBond UNKNOWN =
      bond("INE000000009").issuer(null).coupon(null).redeems(null, AS_OF).price(null).build();

  @ParameterizedTest
  @EnumSource(ScreenerSort.class)
  void roundTripsThePositionAfterRowForEverySort(ScreenerSort sort) {
    for (ScreenerBond row : List.of(KNOWN, UNKNOWN)) {
      AfterBond position = AfterBond.after(row, sort, VolumePeriod.ONE_MONTH);

      assertThat(ScreenerPosition.decodeAfterBond(position.encode(), sort)).contains(position);
      assertThat(position.sort()).isEqualTo(sort);
      assertThat(position.isin()).isEqualTo(row.isin());
    }
  }

  @Test
  void keepsTheSortValuesTheSortReadsOnly() {
    AfterBond rating = AfterBond.after(KNOWN, ScreenerSort.RATING, VolumePeriod.ONE_MONTH);
    assertThat(rating.leadNotch()).isEqualTo(Notch.AA_PLUS);
    assertThat(rating.couponRate()).isEqualByComparingTo("8.94");
    assertThat(rating.redemptionDate()).isNull();
    assertThat(rating.closePrice()).isNull();
    assertThat(rating.issuerName()).isNull();
    assertThat(rating.encode()).isEqualTo("3:AA+5:8.94012:INE831R08076");

    AfterBond yield = AfterBond.after(KNOWN, ScreenerSort.YTM, VolumePeriod.ONE_MONTH);
    assertThat(yield.shownYield()).isEqualTo(new BigDecimal("0.081234567890"));
    assertThat(yield.couponRate()).isNull();
    assertThat(yield.encode()).isEqualTo("14:0.08123456789012:INE831R08076");
    assertThat(AfterBond.after(UNKNOWN, ScreenerSort.YTM, VolumePeriod.ONE_MONTH).encode())
        .isEqualTo("-12:INE000000009");

    AfterBond volume = AfterBond.after(KNOWN, ScreenerSort.VOLUME, VolumePeriod.ONE_MONTH);
    assertThat(volume.tradedVolume(VolumePeriod.ONE_DAY)).isEqualTo(BigInteger.valueOf(12_345));
    assertThat(volume.couponRate()).isNull();

    AfterBond unrated = AfterBond.after(UNKNOWN, ScreenerSort.RATING, VolumePeriod.ONE_MONTH);
    assertThat(unrated.encode()).isEqualTo("--12:INE000000009");
  }

  @ParameterizedTest
  @EnumSource(ScreenerSort.class)
  void roundTripsThePositionAfterGroupForEverySort(ScreenerSort sort) {
    List<ScreenerBond> rows =
        List.of(
            KNOWN,
            UNKNOWN,
            bond("INE000000002").issuer("ISSUER").build(),
            bond("INE000000003").issuer("").build());
    for (IssuerGroup group : IssuerGroup.groupByIssuer(rows, VolumePeriod.ONE_MONTH)) {
      AfterGroup position = AfterGroup.after(group, sort);

      assertThat(ScreenerPosition.decodeAfterGroup(position.encode(), sort)).contains(position);
      assertThat(position.issuerName()).isEqualTo(group.issuerName());
    }
  }

  @Test
  void keepsTheGroupSortValueAndIssuerName() {
    IssuerGroup group =
        IssuerGroup.groupByIssuer(List.of(KNOWN), VolumePeriod.ONE_MONTH).getFirst();

    assertThat(AfterGroup.after(group, ScreenerSort.RATING).encode())
        .isEqualTo("3:AA+19:Société: A\nB 😀 3:4");
    assertThat(AfterGroup.after(group, ScreenerSort.ISSUER).encode())
        .isEqualTo("19:Société: A\nB 😀 3:4");
    assertThat(AfterGroup.after(group, ScreenerSort.VOLUME).tradedVolume())
        .isEqualTo(BigInteger.valueOf(12_345));
    assertThat(AfterGroup.after(group, ScreenerSort.MATURITY).earliestRedemption())
        .isEqualTo(AS_OF.plusYears(2));
    assertThat(AfterGroup.after(group, ScreenerSort.PRICE).lowestPrice())
        .isEqualByComparingTo("101.5");
    assertThat(AfterGroup.after(group, ScreenerSort.YTM).highestYield())
        .isEqualByComparingTo("0.08123456789");
    assertThat(AfterGroup.after(group, ScreenerSort.YTM).encode())
        .isEqualTo("14:0.08123456789019:Société: A\nB 😀 3:4");
    assertThat(AfterGroup.after(group, ScreenerSort.COUPON).couponMax())
        .isEqualByComparingTo("8.94");
  }

  /** A tiny or negative yield is written as a plain decimal, never with an exponent. */
  @Test
  void writesYieldAsPlainDecimal() {
    ScreenerBond tiny = bond("INE000000001").ytm("0.000000000001").build();
    ScreenerBond negative = bond("INE000000002").ytm("-0.012300000000").build();

    AfterBond tinyPosition = AfterBond.after(tiny, ScreenerSort.YTM, VolumePeriod.ONE_MONTH);
    AfterBond negativePosition =
        AfterBond.after(negative, ScreenerSort.YTM, VolumePeriod.ONE_MONTH);

    assertThat(tinyPosition.encode()).isEqualTo("14:0.00000000000112:INE000000001");
    assertThat(ScreenerPosition.decodeAfterBond(tinyPosition.encode(), ScreenerSort.YTM))
        .contains(tinyPosition);
    assertThat(ScreenerPosition.decodeAfterBond(negativePosition.encode(), ScreenerSort.YTM))
        .contains(negativePosition);
    assertThat(ScreenerPosition.decodeAfterBond("1:E12:INE000000001", ScreenerSort.YTM)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "YTM|''",
        "YTM|14:0.08123456789012:INE831R08076-",
        "YTM|3:abc12:INE831R08076",
        "YTM|12:INE831R08076",
        "RATING|''",
        "RATING|garbage",
        "RATING|3:AA+5:8.940",
        "RATING|3:AA+5:8.94012:INE831R08076-",
        "RATING|2:AX5:8.94012:INE831R08076",
        "RATING|3:AA+3:abc12:INE831R08076",
        "RATING|3:AA+5:8.940-",
        "RATING|3:AA+5:8.94012:ine831r08076",
        "RATING|3:AA+5:8.94099:INE831R08076",
        "RATING|3:AA+5:8.940x:INE831R08076",
        "RATING|3:AA+5:8.94012345:INE831R08076",
        "RATING|:AA+5:8.94012:INE831R08076",
        "COUPON|3:AA+5:8.94012:INE831R08076",
        "MATURITY|10:2026-02-3012:INE831R08076",
        "MATURITY|5:today12:INE831R08076",
        "PRICE|1:-12:INE831R08076",
        "ISSUER|12:INE831R08076",
        "VOLUME|-12:INE831R08076",
        "VOLUME|3:1.512:INE831R08076",
        "VOLUME|2:1012:   "
      })
  void decodesMalformedRowPositionsToEmpty(ScreenerSort sort, String text) {
    assertThat(ScreenerPosition.decodeAfterBond(text, sort)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "RATING|''",
        "RATING|3:AA+",
        "RATING|3:ZZZ1:X",
        "RATING|3:AA+1:X1:Y",
        "COUPON|1:x1:X",
        "MATURITY|1:x1:X",
        "PRICE|1:x1:X",
        "ISSUER|1:X1:Y",
        "ISSUER|5:X",
        "VOLUME|-1:X",
        "VOLUME|1:x1:X"
      })
  void decodesMalformedGroupPositionsToEmpty(ScreenerSort sort, String text) {
    assertThat(ScreenerPosition.decodeAfterGroup(text, sort)).isEmpty();
  }

  @Test
  void acceptsAnyDecimalSpellingAndComparesItByValue() {
    AfterBond position =
        ScreenerPosition.decodeAfterBond("4:8.9412:INE831R08076", ScreenerSort.COUPON)
            .orElseThrow();
    // The comparator compares decimals with compareTo, so 8.94 and 8.940 are the same value
    assertThat(
            ScreenerSort.COUPON
                .keyComparator(SortOrder.DESC, VolumePeriod.ONE_MONTH)
                .compare(KNOWN, position))
        .isZero();
  }
}
