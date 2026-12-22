package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerBondFixture.bond;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.domain.ScreenerPosition.AfterBond;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * U-SCR-38: a bond's position, the total and its neighbours equal those of the list that {@link
 * ScreenerPage} pages through, for every sort, both orders, several volume periods and filters,
 * over generated rows with many ties (LLD section 20.14, decision 0025).
 */
class BondPositionTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-12-21");
  private static final List<VolumePeriod> PERIODS =
      List.of(VolumePeriod.ONE_DAY, VolumePeriod.ONE_MONTH, VolumePeriod.TWELVE_MONTHS);

  @ParameterizedTest
  @EnumSource(ScreenerSort.class)
  void everyPlaceAndNeighbourEqualsThoseOfTheWalkedList(ScreenerSort sort) {
    for (long seed : new long[] {20261221L, 7L}) {
      List<ScreenerBond> rows = generatedRows(130, seed);
      Map<String, Predicate<ScreenerBond>> matchers =
          Map.of(
              "every row", row -> true,
              "no filter set", new ScreenerBondMatcher(ScreenerFilters.NONE, AS_OF),
              "every third ISIN left out", row -> row.isin().value().hashCode() % 3 != 0);
      for (SortOrder order : SortOrder.values()) {
        for (VolumePeriod period : PERIODS) {
          for (Predicate<ScreenerBond> matcher : matchers.values()) {
            assertPositionsMatchTheList(rows, matcher, sort, order, period);
          }
        }
      }
    }
  }

  @Test
  void theFirstRowHasNoPreviousAndTheLastNoNext() {
    ScreenerBond low = bond("INE000000001").coupon("9").build();
    ScreenerBond middle = bond("INE000000002").coupon("8").build();
    ScreenerBond high = bond("INE000000003").coupon("7").build();
    List<ScreenerBond> rows = List.of(middle, high, low);
    Comparator<ScreenerBond> byCoupon =
        ScreenerSort.COUPON.comparator(SortOrder.DESC, VolumePeriod.ONE_MONTH);

    assertThat(BondPosition.of(rows, row -> true, byCoupon, low.isin()))
        .isEqualTo(new BondPosition(1, 3, null, middle));
    assertThat(BondPosition.of(rows, row -> true, byCoupon, middle.isin()))
        .isEqualTo(new BondPosition(2, 3, low, high));
    assertThat(BondPosition.of(rows, row -> true, byCoupon, high.isin()))
        .isEqualTo(new BondPosition(3, 3, middle, null));
  }

  @Test
  void theOnlyMatchingBondHasNoNeighbours() {
    ScreenerBond only = bond("INE000000001").build();
    ScreenerBond other = bond("INE000000002").build();

    BondPosition position =
        BondPosition.of(
            List.of(other, only),
            row -> row.equals(only),
            ScreenerSort.ISSUER.comparator(SortOrder.ASC, VolumePeriod.ONE_MONTH),
            only.isin());

    assertThat(position).isEqualTo(new BondPosition(1, 1, null, null));
  }

  @Test
  void bondFailingTheFiltersHasNoPlaceButTheFullTotal() {
    ScreenerBond matured =
        bond("INE000000001").redeems(AS_OF.minusDays(1), AS_OF).coupon("9").build();
    ScreenerBond first = bond("INE000000002").redeems(AS_OF.plusYears(1), AS_OF).build();
    ScreenerBond second = bond("INE000000003").redeems(AS_OF.plusYears(2), AS_OF).build();

    BondPosition position =
        BondPosition.of(
            List.of(first, matured, second),
            new ScreenerBondMatcher(ScreenerFilters.NONE, AS_OF),
            ScreenerSort.MATURITY.comparator(SortOrder.ASC, VolumePeriod.ONE_MONTH),
            matured.isin());

    assertThat(position).isEqualTo(new BondPosition(null, 2, null, null));
  }

  @Test
  void refusesAnIsinThatIsNotAmongTheRows() {
    List<ScreenerBond> rows = List.of(bond("INE000000001").build());
    Comparator<ScreenerBond> comparator =
        ScreenerSort.RATING.comparator(SortOrder.ASC, VolumePeriod.ONE_MONTH);
    Isin absent = Isin.of("INE000000009");

    assertThatThrownBy(() -> BondPosition.of(rows, row -> true, comparator, absent))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("INE000000009");
    assertThatThrownBy(() -> BondPosition.of(List.of(), row -> true, comparator, absent))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAnInconsistentPosition() {
    ScreenerBond row = bond("INE000000001").build();

    assertThatThrownBy(() -> new BondPosition(null, -1, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new BondPosition(0, 1, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new BondPosition(2, 1, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new BondPosition(null, 2, row, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new BondPosition(null, 2, null, row))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new BondPosition(null, 0, null, null).total()).isZero();
  }

  private static void assertPositionsMatchTheList(
      List<ScreenerBond> rows,
      Predicate<ScreenerBond> matcher,
      ScreenerSort sort,
      SortOrder order,
      VolumePeriod period) {
    List<ScreenerBond> list = walkRows(rows, matcher, sort, order, period);
    Comparator<ScreenerBond> comparator = sort.comparator(order, period);
    String context = sort + " " + order + " " + period;
    for (ScreenerBond row : rows) {
      BondPosition actual = BondPosition.of(rows, matcher, comparator, row.isin());
      int index = list.indexOf(row);
      BondPosition expected =
          index < 0
              ? new BondPosition(null, list.size(), null, null)
              : new BondPosition(
                  index + 1,
                  list.size(),
                  index == 0 ? null : list.get(index - 1),
                  index == list.size() - 1 ? null : list.get(index + 1));
      assertThat(actual).as(context + " " + row.isin().value()).isEqualTo(expected);
    }
  }

  /** The whole list as the site pages through it, page by page from the list's own positions. */
  private static List<ScreenerBond> walkRows(
      List<ScreenerBond> rows,
      Predicate<ScreenerBond> matcher,
      ScreenerSort sort,
      SortOrder order,
      VolumePeriod period) {
    List<ScreenerBond> walked = new ArrayList<>();
    @Nullable AfterBond after = null;
    do {
      ScreenerPage page = ScreenerPage.ofRows(rows, matcher, sort, order, period, after);
      walked.addAll(page.items());
      after = page.next() instanceof AfterBond next ? next : null;
    } while (after != null);
    return walked;
  }

  /** Rows with few distinct sort values and many unknown ones, so most rows tie on their value. */
  private static List<ScreenerBond> generatedRows(int count, long seed) {
    Random random = new Random(seed);
    String[] ratings = {"CRISIL AAA", "CRISIL AA-", "CARE BB", "CARE D", "WITHDRAWN"};
    List<ScreenerBond> rows = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      ScreenerBondFixture row =
          bond(String.format("INE%09d", random.nextInt(1_000_000) * 1_000 + i))
              .coupon(random.nextInt(3) == 0 ? null : Integer.toString(random.nextInt(3) + 7))
              .price(random.nextInt(3) == 0 ? null : Integer.toString(random.nextInt(3) + 99))
              .issuer(random.nextInt(8) == 0 ? null : "ISSUER " + random.nextInt(6))
              .redeems(
                  random.nextInt(4) == 0 ? null : AS_OF.plusMonths(random.nextInt(5) - 1), AS_OF);
      for (VolumePeriod period : PERIODS) {
        row.volume(period, random.nextInt(3));
      }
      if (random.nextInt(4) != 0) {
        row.rated("CRISIL", ratings[random.nextInt(ratings.length)]);
      }
      int yieldKind = random.nextInt(5);
      if (yieldKind < 3) {
        row.ytm("0.0" + (random.nextInt(3) + 7) + "0000000000");
      } else if (yieldKind == 3) {
        row.outOfRangeYield("0.600000000000");
      }
      rows.add(row.build());
    }
    Collections.shuffle(rows, random);
    return rows;
  }
}
