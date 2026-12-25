package com.bondplatform.dataprocessing.screener.application;

import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.copy;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.isin;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.mixedRows;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.withReason;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.application.ScreenerRows.SettableHolder;
import com.bondplatform.dataprocessing.screener.domain.BondPosition;
import com.bondplatform.dataprocessing.screener.domain.CouponRange;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroup;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroupKey;
import com.bondplatform.dataprocessing.screener.domain.MaturityRange;
import com.bondplatform.dataprocessing.screener.domain.PriceRange;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBondMatcher;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import com.bondplatform.dataprocessing.screener.domain.SortOrder;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Test case U-SCR-45 (decision 0036): a bond too close to maturity is in no list page, group, count
 * or position, and every other yield reason stays listed.
 */
class TooCloseToMaturityListTest {

  private static final VolumePeriod PERIOD = VolumePeriod.ONE_MONTH;

  private static final ScreenerFilters EVERYTHING = filters(true);

  /** Every third row is too close to maturity. */
  private final List<ScreenerBond> rows = everyThirdTooClose(mixedRows(0, 240, 20261225L));

  private final List<String> listed =
      rows.stream().filter(row -> !tooClose(row)).map(row -> row.isin().value()).toList();

  private final ListScreenerBonds useCase = new ListScreenerBonds(new SettableHolder(copy(rows)));

  @ParameterizedTest
  @EnumSource(YieldReason.class)
  void onlyTheTooCloseReasonLeavesRowOutWhateverTheFilters(YieldReason reason) {
    ScreenerBond bond =
        withReason(ScreenerRows.row(isin(1), "A", null, null, null, null, 0), reason);
    boolean expected = reason != YieldReason.TOO_CLOSE_TO_MATURITY;

    for (ScreenerFilters filters : List.of(filters(false), EVERYTHING)) {
      assertThat(new ScreenerBondMatcher(filters, ScreenerRows.AS_OF).test(bond))
          .isEqualTo(expected);
    }
  }

  @ParameterizedTest
  @EnumSource(ScreenerSort.class)
  void rowPagesStayFullAndReturnEveryOtherRowOnce(ScreenerSort sort) {
    List<ScreenerBondList> pages = walk(sort, false, null);

    assertThat(pages).hasSize((listed.size() + 49) / 50);
    assertThat(pages.subList(0, pages.size() - 1))
        .allSatisfy(page -> assertThat(page.items()).hasSize(50));
    assertThat(
            pages.stream()
                .flatMap(page -> page.items().stream())
                .map(row -> row.isin().value())
                .toList())
        .containsExactlyInAnyOrderElementsOf(listed);
  }

  @Test
  void groupsAndExpansionsAggregateOnlyTheListedRows() {
    List<IssuerGroup> groups = new ArrayList<>();
    for (ScreenerBondList page : walk(ScreenerSort.ISSUER, true, null)) {
      if (page.groups() != null) {
        groups.addAll(page.groups());
      }
    }

    assertThat(groups.stream().mapToInt(IssuerGroup::bondCount).sum()).isEqualTo(listed.size());
    IssuerGroup group = groups.getFirst();
    assertThat(walk(ScreenerSort.RATING, false, new IssuerGroupKey(group.issuerName())))
        .flatExtracting(ScreenerBondList::items)
        .hasSize(group.bondCount())
        .noneMatch(TooCloseToMaturityListTest::tooClose);
  }

  @Test
  void facetsAndPositionCountTheListedRowsOnly() {
    ScreenerFacets facets = ScreenerFacets.of(rows, EVERYTHING, ScreenerRows.AS_OF, null);
    ScreenerBondMatcher matcher = new ScreenerBondMatcher(EVERYTHING, ScreenerRows.AS_OF);
    ScreenerBond excluded =
        rows.stream().filter(TooCloseToMaturityListTest::tooClose).findFirst().orElseThrow();

    assertThat(facets.totals().matching()).isEqualTo(listed.size());
    assertThat(facets.priceHistogram())
        .isEqualTo(
            ScreenerFacets.of(
                    rows.stream().filter(row -> !tooClose(row)).toList(),
                    EVERYTHING,
                    ScreenerRows.AS_OF,
                    null)
                .priceHistogram());
    BondPosition position =
        BondPosition.of(
            rows, matcher, ScreenerSort.RATING.comparator(SortOrder.ASC, PERIOD), excluded.isin());
    assertThat(position).isEqualTo(new BondPosition(null, listed.size(), null, null));
  }

  private List<ScreenerBondList> walk(
      ScreenerSort sort, boolean grouped, @Nullable IssuerGroupKey group) {
    List<ScreenerBondList> pages = new ArrayList<>();
    String token = null;
    do {
      ScreenerBondList page =
          useCase.list(EVERYTHING, sort, SortOrder.ASC, PERIOD, grouped, group, token);
      pages.add(page);
      token = page.nextToken();
    } while (token != null);
    return pages;
  }

  private static boolean tooClose(ScreenerBond row) {
    return row.yieldToMaturity().reason() == YieldReason.TOO_CLOSE_TO_MATURITY;
  }

  private static List<ScreenerBond> everyThirdTooClose(List<ScreenerBond> rows) {
    List<ScreenerBond> changed = new ArrayList<>(rows);
    for (int index = 0; index < changed.size(); index += 3) {
      changed.set(index, withReason(changed.get(index), YieldReason.TOO_CLOSE_TO_MATURITY));
    }
    return changed;
  }

  private static ScreenerFilters filters(boolean includeMatured) {
    return new ScreenerFilters(
        null,
        Set.of(),
        Set.of(),
        Set.of(),
        CouponRange.WHOLE,
        MaturityRange.WHOLE,
        includeMatured,
        Set.of(),
        Set.of(),
        Set.of(),
        Set.of(),
        Set.of(),
        false,
        PriceRange.WHOLE,
        false,
        Set.of(),
        false,
        Set.of(),
        Set.of());
  }
}
