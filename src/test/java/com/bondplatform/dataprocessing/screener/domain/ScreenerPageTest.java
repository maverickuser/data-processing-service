package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerBondFixture.bond;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.domain.ScreenerPosition.AfterBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerPosition.AfterGroup;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Acceptance AC-3 and AC-11: keyset pages of rows and of issuer groups over a copy's rows (LLD
 * section 20.7). Each walk carries the position between pages as text, as a page token does.
 */
class ScreenerPageTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-30");
  private static final VolumePeriod PERIOD = VolumePeriod.ONE_MONTH;

  @ParameterizedTest
  @EnumSource(ScreenerSort.class)
  void walkingRowPagesReturnsEveryMatchingRowOnceInComparatorOrder(ScreenerSort sort) {
    List<ScreenerBond> rows = mixedRows(1_234);
    for (SortOrder order : SortOrder.values()) {
      List<ScreenerBond> expected =
          new ArrayList<>(rows.stream().filter(ScreenerPageTest::isNotSeventh).toList());
      expected.sort(sort.comparator(order, PERIOD));

      assertThat(walkRows(rows, ScreenerPageTest::isNotSeventh, sort, order))
          .containsExactlyElementsOf(expected);
    }
  }

  @ParameterizedTest
  @EnumSource(ScreenerSort.class)
  void walkingGroupPagesReturnsEveryGroupOnceInComparatorOrder(ScreenerSort sort) {
    List<ScreenerBond> rows = mixedRows(1_234);
    for (SortOrder order : SortOrder.values()) {
      List<IssuerGroup> expected =
          new ArrayList<>(
              IssuerGroup.groupByIssuer(
                  rows.stream().filter(ScreenerPageTest::isNotSeventh).toList(), PERIOD));
      expected.sort(sort.groupComparator(order));

      List<IssuerGroup> walked = walkGroups(rows, ScreenerPageTest::isNotSeventh, sort, order);

      assertThat(walked).containsExactlyElementsOf(expected);
      assertThat(walked).hasSizeGreaterThan(2 * ScreenerPage.SIZE);
    }
  }

  @Test
  void pagesRowsEqualOnEveryKeyButIsinByIsin() {
    List<ScreenerBond> rows = new ArrayList<>();
    for (int i = 0; i < 120; i++) {
      rows.add(bond(String.format("INE%09d", i)).rated("CRISIL", "CRISIL AA").coupon("8").build());
    }
    Collections.shuffle(rows, new Random(3L));

    ScreenerPage first =
        ScreenerPage.ofRows(rows, row -> true, ScreenerSort.RATING, SortOrder.ASC, PERIOD, null);
    AfterBond after = decodeRow(first.next(), ScreenerSort.RATING);
    ScreenerPage second =
        ScreenerPage.ofRows(rows, row -> true, ScreenerSort.RATING, SortOrder.ASC, PERIOD, after);
    ScreenerPage third =
        ScreenerPage.ofRows(
            rows,
            row -> true,
            ScreenerSort.RATING,
            SortOrder.ASC,
            PERIOD,
            decodeRow(second.next(), ScreenerSort.RATING));

    assertThat(first.items()).hasSize(50);
    assertThat(first.items().getLast().isin().value()).isEqualTo("INE000000049");
    assertThat(second.items()).hasSize(50);
    assertThat(second.items().getFirst().isin().value()).isEqualTo("INE000000050");
    assertThat(third.items()).hasSize(20);
    assertThat(third.next()).isNull();
  }

  /**
   * Test case U-SCR-30: paging 120 rows by yield, with ties on the value, rows with a stored but
   * out-of-range value and rows with none, in both orders: every row once, available yields in
   * value order, every unavailable row last, positions carried as text across pages.
   */
  @ParameterizedTest
  @EnumSource(SortOrder.class)
  void pagingOver120RowsByYieldRepeatsAndSkipsNone(SortOrder order) {
    List<ScreenerBond> rows = new ArrayList<>();
    for (int i = 0; i < 120; i++) {
      ScreenerBondFixture row = bond(String.format("INE%09d", i));
      if (i % 4 == 3) {
        row.noYield(YieldReason.NO_CASH_FLOWS);
      } else if (i % 11 == 0) {
        row.outOfRangeYield("0.600000000000");
      } else {
        row.ytm("0.0" + (i % 7) + "500000000");
      }
      rows.add(row.build());
    }
    Collections.shuffle(rows, new Random(5L));
    List<ScreenerBond> expected = new ArrayList<>(rows);
    expected.sort(ScreenerSort.YTM.comparator(order, PERIOD));

    List<ScreenerBond> walked = walkRows(rows, row -> true, ScreenerSort.YTM, order);

    assertThat(walked).containsExactlyElementsOf(expected);
    assertThat(walked).hasSize(120).doesNotHaveDuplicates();
    List<ScreenerBond> available = walked.stream().filter(r -> r.shownYield() != null).toList();
    assertThat(walked.subList(available.size(), 120)).allMatch(r -> r.shownYield() == null);
    assertThat(available)
        .extracting(ScreenerBond::shownYield)
        .isSortedAccordingTo(
            order == SortOrder.DESC
                ? java.util.Comparator.<java.math.BigDecimal>reverseOrder()
                : java.util.Comparator.<java.math.BigDecimal>naturalOrder());
  }

  @Test
  void endsWithoutNextPositionWhenRowsFillTheLastPageExactly() {
    List<ScreenerBond> rows = mixedRows(100);

    ScreenerPage first =
        ScreenerPage.ofRows(rows, row -> true, ScreenerSort.ISSUER, SortOrder.ASC, PERIOD, null);
    ScreenerPage second =
        ScreenerPage.ofRows(
            rows,
            row -> true,
            ScreenerSort.ISSUER,
            SortOrder.ASC,
            PERIOD,
            decodeRow(first.next(), ScreenerSort.ISSUER));

    assertThat(first.items()).hasSize(50);
    assertThat(first.groups()).isNull();
    assertThat(second.items()).hasSize(50);
    assertThat(second.next()).isNull();
  }

  @Test
  void returnsAnEmptyPageWhenNothingMatches() {
    ScreenerPage rows =
        ScreenerPage.ofRows(
            mixedRows(10), row -> false, ScreenerSort.RATING, SortOrder.ASC, PERIOD, null);
    ScreenerPage groups =
        ScreenerPage.ofGroups(
            List.of(), row -> true, ScreenerSort.RATING, SortOrder.ASC, PERIOD, null);

    assertThat(rows.items()).isEmpty();
    assertThat(rows.next()).isNull();
    assertThat(groups.items()).isEmpty();
    assertThat(groups.groups()).isEmpty();
    assertThat(groups.next()).isNull();
  }

  @Test
  void continuesByPositionAcrossReloadWithoutRepeatingOrShiftingUnchangedRows() {
    List<ScreenerBond> before = mixedRows(300);
    ScreenerSort sort = ScreenerSort.COUPON;
    SortOrder order = SortOrder.DESC;
    List<ScreenerBond> sortedBefore = new ArrayList<>(before);
    sortedBefore.sort(sort.comparator(order, PERIOD));
    ScreenerPage first = ScreenerPage.ofRows(before, row -> true, sort, order, PERIOD, null);
    AfterBond position = decodeRow(first.next(), sort);

    // The reload removes a row on the next page and adds one that sorts before the boundary
    ScreenerBond removed = sortedBefore.get(60);
    ScreenerBond added = bond("INE999999999").coupon("99").build();
    List<ScreenerBond> after = new ArrayList<>(before);
    after.remove(removed);
    after.add(added);
    ScreenerPage second = ScreenerPage.ofRows(after, row -> true, sort, order, PERIOD, position);

    List<ScreenerBond> expected = new ArrayList<>(sortedBefore.subList(50, 101));
    expected.remove(removed);
    assertThat(second.items()).containsExactlyElementsOf(expected);
    assertThat(second.items()).doesNotContainAnyElementsOf(first.items()).doesNotContain(added);
  }

  @Test
  void expandsOneGroupThroughTheMatcher() {
    List<ScreenerBond> rows = mixedRows(500);
    IssuerGroupKey key =
        IssuerGroupKey.decode(new IssuerGroupKey("ISSUER 3").encode()).orElseThrow();
    IssuerGroupKey unnamed = IssuerGroupKey.decode("n").orElseThrow();

    List<ScreenerBond> expansion = walkRows(rows, key::matches, ScreenerSort.RATING, SortOrder.ASC);
    List<ScreenerBond> unnamedExpansion =
        walkRows(rows, unnamed::matches, ScreenerSort.RATING, SortOrder.ASC);

    assertThat(expansion).isNotEmpty().allMatch(row -> "ISSUER 3".equals(row.issuerName()));
    assertThat(expansion).hasSize((int) rows.stream().filter(key::matches).count());
    assertThat(unnamedExpansion).isNotEmpty().allMatch(row -> row.issuerName() == null);
  }

  @Test
  void refusesPositionOfAnotherSort() {
    ScreenerBond row = bond("INE000000001").build();
    AfterBond afterRow = AfterBond.after(row, ScreenerSort.COUPON, PERIOD);
    AfterGroup afterGroup =
        AfterGroup.after(
            IssuerGroup.groupByIssuer(List.of(row), PERIOD).getFirst(), ScreenerSort.PRICE);

    assertThatThrownBy(
            () ->
                ScreenerPage.ofRows(
                    List.of(row), r -> true, ScreenerSort.RATING, SortOrder.ASC, PERIOD, afterRow))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                ScreenerPage.ofGroups(
                    List.of(row),
                    r -> true,
                    ScreenerSort.RATING,
                    SortOrder.ASC,
                    PERIOD,
                    afterGroup))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static List<ScreenerBond> walkRows(
      List<ScreenerBond> rows,
      Predicate<ScreenerBond> matcher,
      ScreenerSort sort,
      SortOrder order) {
    List<ScreenerBond> walked = new ArrayList<>();
    AfterBond after = null;
    do {
      ScreenerPage page = ScreenerPage.ofRows(rows, matcher, sort, order, PERIOD, after);
      assertThat(page.items()).hasSizeLessThanOrEqualTo(ScreenerPage.SIZE);
      assertThat(page.groups()).isNull();
      if (page.next() != null) {
        assertThat(page.items()).hasSize(ScreenerPage.SIZE);
      }
      walked.addAll(page.items());
      after = page.next() == null ? null : decodeRow(page.next(), sort);
    } while (after != null);
    return walked;
  }

  private static List<IssuerGroup> walkGroups(
      List<ScreenerBond> rows,
      Predicate<ScreenerBond> matcher,
      ScreenerSort sort,
      SortOrder order) {
    List<IssuerGroup> walked = new ArrayList<>();
    AfterGroup after = null;
    do {
      ScreenerPage page = ScreenerPage.ofGroups(rows, matcher, sort, order, PERIOD, after);
      List<IssuerGroup> groups = page.groups();
      assertThat(page.items()).isEmpty();
      assertThat(groups).isNotNull().hasSizeLessThanOrEqualTo(ScreenerPage.SIZE);
      walked.addAll(groups == null ? List.of() : groups);
      ScreenerPosition next = page.next();
      after =
          next == null
              ? null
              : ScreenerPosition.decodeAfterGroup(next.encode(), sort).orElseThrow();
    } while (after != null);
    return walked;
  }

  private static AfterBond decodeRow(@Nullable ScreenerPosition position, ScreenerSort sort) {
    assertThat(position).isNotNull();
    return ScreenerPosition.decodeAfterBond(position == null ? "" : position.encode(), sort)
        .orElseThrow();
  }

  private static boolean isNotSeventh(ScreenerBond row) {
    return !row.isin().value().endsWith("7");
  }

  /** Rows with many ties and unknown values, so pages start inside them. */
  private static List<ScreenerBond> mixedRows(int count) {
    Random random = new Random(20261130L);
    String[] ratings = {"CRISIL AAA", "CRISIL AA-", "CARE BB", "CARE D", "WITHDRAWN"};
    List<ScreenerBond> rows = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      ScreenerBondFixture row =
          bond(String.format("INE%09d", i))
              .coupon(random.nextInt(3) == 0 ? null : Integer.toString(random.nextInt(4) + 6))
              .price(random.nextInt(3) == 0 ? null : Integer.toString(random.nextInt(5) + 98))
              .issuer(random.nextInt(10) == 0 ? null : "ISSUER " + random.nextInt(150))
              .redeems(random.nextInt(3) == 0 ? null : AS_OF.plusMonths(random.nextInt(6)), AS_OF)
              .volume(PERIOD, random.nextInt(3));
      if (random.nextInt(4) != 0) {
        row.rated("CRISIL", ratings[random.nextInt(ratings.length)]);
      }
      int yieldKind = random.nextInt(5);
      if (yieldKind < 3) {
        row.ytm("0.0" + random.nextInt(40) + "000000000");
      } else if (yieldKind == 3) {
        row.outOfRangeYield("0.600000000000");
      }
      rows.add(row.build());
    }
    Collections.shuffle(rows, random);
    return rows;
  }
}
