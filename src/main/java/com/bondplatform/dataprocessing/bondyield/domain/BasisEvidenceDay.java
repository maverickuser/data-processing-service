package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One BSE summary of a bond's evidence window (LLD sections 26.4 and 26.5), as stored, with that
 * day's reported weighted average price if BSE reported one.
 *
 * @param tradeDate the trade date
 * @param closePrice the close price of one bond, or {@code null}
 * @param faceValue the face value of one bond, or {@code null}
 * @param tradedVolume the bonds traded, or {@code null}
 * @param numberOfTrades the trades, or {@code null}
 * @param weightedAveragePrice the reported weighted average price per ₹100 of face value, or {@code
 *     null} when none is stored for the day
 */
public record BasisEvidenceDay(
    LocalDate tradeDate,
    @Nullable BigDecimal closePrice,
    @Nullable BigDecimal faceValue,
    @Nullable BigInteger tradedVolume,
    @Nullable BigInteger numberOfTrades,
    @Nullable BigDecimal weightedAveragePrice) {

  /** Requires the trade date. */
  public BasisEvidenceDay {
    Objects.requireNonNull(tradeDate, "tradeDate");
  }
}
