package com.bondplatform.dataprocessing.screener.application;

import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.ANCHOR;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.AS_OF;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.copy;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.isin;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.mixedRows;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.application.ScreenerRows.SettableHolder;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * AC-14 for the facets: the counts are taken over the holder's copy with its as-of date, and the
 * response carries that copy's {@code latestTradeDate} and as-of date (LLD section 20.8).
 */
class GetScreenerFacetsTest {

  /** Mixed rows and one that is 5 whole months from the as-of date but 6 from the anchor. */
  private final List<ScreenerBond> rows =
      Stream.concat(
              mixedRows(0, 500, 11L).stream(),
              Stream.of(
                  row(isin(900), "EDGE", null, null, null, AS_OF.plusMonths(6).minusDays(1), 0)))
          .toList();

  private final SettableHolder holder = new SettableHolder(copy(rows));
  private final GetScreenerFacets useCase = new GetScreenerFacets(holder);

  @Test
  void countsOverTheCopyWithItsAsOfDateAndCarriesItsDates() {
    DatedScreenerFacets facets = useCase.facets(ScreenerFilters.NONE, "ISSUER 1");

    assertThat(facets.latestTradeDate()).isEqualTo(ANCHOR);
    assertThat(facets.asOfDate()).isEqualTo(AS_OF);
    assertThat(facets.facets())
        .isEqualTo(ScreenerFacets.of(rows, ScreenerFilters.NONE, AS_OF, "ISSUER 1"))
        // The maturity bins move with the as-of date, so another date would not count the same
        .isNotEqualTo(ScreenerFacets.of(rows, ScreenerFilters.NONE, ANCHOR, "ISSUER 1"));
  }

  @Test
  void copyWithoutAnchorHasNoLatestTradeDate() {
    holder.serve(new ScreenerCopy(List.of(), null, AS_OF, Instant.parse("2026-11-30T03:00:00Z")));

    DatedScreenerFacets facets = useCase.facets(ScreenerFilters.NONE, null);

    assertThat(facets.latestTradeDate()).isNull();
    assertThat(facets.facets().totals().matching()).isZero();
  }

  @Test
  void passesOnTheHoldersFailure() {
    ScreenerCopyUnavailableException failure =
        new ScreenerCopyUnavailableException(new DataAccessResourceFailureException("down"));
    holder.fail(failure);

    assertThatThrownBy(() -> useCase.facets(ScreenerFilters.NONE, null)).isSameAs(failure);
  }
}
