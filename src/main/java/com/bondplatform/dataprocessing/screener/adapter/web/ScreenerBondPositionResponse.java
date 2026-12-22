package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.application.DatedBondPosition;
import com.bondplatform.dataprocessing.screener.domain.BondPosition;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The body of {@code GET /v1/screener/bonds/{isin}/position} (LLD section 20.14, decision 0025):
 * every property present; {@code position}, {@code previous} and {@code next} are {@code null} for
 * a bond outside the list, and a neighbour is {@code null} at either end.
 */
record ScreenerBondPositionResponse(
    @Nullable LocalDate latestTradeDate,
    LocalDate asOfDate,
    String isin,
    @Nullable Integer position,
    int total,
    @Nullable Neighbour previous,
    @Nullable Neighbour next) {

  /** Maps a bond's position in one copy. */
  static ScreenerBondPositionResponse of(Isin isin, DatedBondPosition dated) {
    BondPosition position = dated.position();
    return new ScreenerBondPositionResponse(
        dated.latestTradeDate(),
        dated.asOfDate(),
        isin.value(),
        position.position(),
        position.total(),
        Neighbour.of(position.previous()),
        Neighbour.of(position.next()));
  }

  /** The bond before or after, as the site links to it. */
  record Neighbour(String isin, @Nullable String issuerName) {

    static @Nullable Neighbour of(@Nullable ScreenerBond bond) {
      return bond == null ? null : new Neighbour(bond.isin().value(), bond.issuerName());
    }
  }
}
