package com.bondplatform.dataprocessing.screener.application;

import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.ANCHOR;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.AS_OF;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.copy;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.isin;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.mixedRows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.application.ScreenerRows.SettableHolder;
import com.bondplatform.dataprocessing.screener.domain.BondPosition;
import com.bondplatform.dataprocessing.screener.domain.RatingGrade;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBondMatcher;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import com.bondplatform.dataprocessing.screener.domain.SortOrder;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.TransientDataAccessResourceException;

/**
 * Task D-4b1, decision 0025 (LLD sections 20.11 and 20.14): the position use case reads the copy
 * once and places a bond with the list's matcher and comparator at the copy's as-of date, with the
 * copy's dates; a bond outside the copy is empty.
 */
class GetScreenerBondPositionTest {

  private static final List<ScreenerBond> ROWS = mixedRows(1, 90, 7);

  /** Rows whose lead grade is {@code AA}, so some rows match and some do not. */
  private static final ScreenerFilters AA_ONLY = withGrades(Set.of(RatingGrade.AA));

  static Stream<Arguments> sortsAndOrders() {
    List<Arguments> cases = new ArrayList<>();
    for (ScreenerSort sort : ScreenerSort.values()) {
      for (SortOrder order : SortOrder.values()) {
        cases.add(Arguments.of(sort, order));
      }
    }
    return cases.stream();
  }

  @ParameterizedTest
  @MethodSource("sortsAndOrders")
  void everyBondStandsWhereTheSortedFilteredListPutsIt(ScreenerSort sort, SortOrder order) {
    GetScreenerBondPosition useCase = new GetScreenerBondPosition(new SettableHolder(copy(ROWS)));
    List<ScreenerBond> list =
        new ArrayList<>(ROWS.stream().filter(new ScreenerBondMatcher(AA_ONLY, AS_OF)).toList());
    list.sort(sort.comparator(order, VolumePeriod.TWELVE_MONTHS));
    assertThat(list).hasSizeBetween(2, ROWS.size() - 1);

    for (ScreenerBond bond : ROWS) {
      BondPosition position =
          useCase
              .find(bond.isin(), AA_ONLY, sort, order, VolumePeriod.TWELVE_MONTHS)
              .orElseThrow()
              .position();
      int index = list.indexOf(bond);
      assertThat(position.total()).isEqualTo(list.size());
      if (index < 0) {
        assertThat(position.position()).isNull();
        assertThat(position.previous()).isNull();
        assertThat(position.next()).isNull();
      } else {
        assertThat(position.position()).isEqualTo(index + 1);
        assertThat(position.previous()).isEqualTo(index == 0 ? null : list.get(index - 1));
        assertThat(position.next())
            .isEqualTo(index == list.size() - 1 ? null : list.get(index + 1));
      }
    }
  }

  @Test
  void carriesTheCopysDatesAndReadsTheCopyOnce() {
    SettableHolder holder = new SettableHolder(copy(ROWS));
    GetScreenerBondPosition useCase = new GetScreenerBondPosition(holder);

    DatedBondPosition found =
        useCase
            .find(
                ROWS.getFirst().isin(),
                ScreenerFilters.NONE,
                ScreenerSort.RATING,
                SortOrder.ASC,
                VolumePeriod.ONE_MONTH)
            .orElseThrow();

    assertThat(found.latestTradeDate()).isEqualTo(ANCHOR);
    assertThat(found.asOfDate()).isEqualTo(AS_OF);
    assertThat(found.position().total()).isEqualTo(ROWS.size());
    assertThat(holder.calls).hasValue(1);
  }

  @Test
  void bondOutsideTheCopyIsEmpty() {
    GetScreenerBondPosition useCase = new GetScreenerBondPosition(new SettableHolder(copy(ROWS)));

    assertThat(
            useCase.find(
                Isin.of(isin(9_999)),
                ScreenerFilters.NONE,
                ScreenerSort.RATING,
                SortOrder.ASC,
                VolumePeriod.ONE_MONTH))
        .isEmpty();
  }

  @Test
  void failedCopyLoadReachesTheCaller() {
    SettableHolder holder = new SettableHolder(copy(ROWS));
    holder.fail(
        new ScreenerCopyUnavailableException(new TransientDataAccessResourceException("x")));
    GetScreenerBondPosition useCase = new GetScreenerBondPosition(holder);

    assertThatThrownBy(
            () ->
                useCase.find(
                    ROWS.getFirst().isin(),
                    ScreenerFilters.NONE,
                    ScreenerSort.RATING,
                    SortOrder.ASC,
                    VolumePeriod.ONE_MONTH))
        .isInstanceOf(ScreenerCopyUnavailableException.class);
  }

  private static ScreenerFilters withGrades(Set<RatingGrade> grades) {
    ScreenerFilters none = ScreenerFilters.NONE;
    return new ScreenerFilters(
        none.query(),
        none.issuers(),
        grades,
        none.ratingAgencies(),
        none.couponRange(),
        none.maturityRange(),
        none.includeMatured(),
        none.issuerTypes(),
        none.backings(),
        none.repaymentPriorities(),
        none.interestFrequencies(),
        none.structures(),
        none.hideDefaults(),
        none.priceRange(),
        none.creditEnhancedOnly(),
        none.industries(),
        none.industryNotKnown(),
        none.taxTreatments(),
        none.sharesListed());
  }
}
