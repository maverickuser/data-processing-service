package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import org.jspecify.annotations.Nullable;

/**
 * What is stored of one bond's trading on one trade date, the input of a {@link TradingChart}'s
 * price and yield (LLD section 20.13, decision 0045). A value that was not recorded is {@code
 * null}, never 0.
 *
 * @param closePrice the close price as traded, or {@code null}
 * @param numberOfTrades the number of trades, or {@code null}
 * @param turnover the turnover in rupees, or {@code null}
 * @param xirr the stored yield to maturity with its reason, or {@link YieldReason#NOT_YET_COMPUTED}
 *     exactly when the date has no yield record
 * @param priceBasis how the close price is quoted, or {@code null} without a record and on a record
 *     that holds none
 * @param priceBasisSource how the basis was decided, or {@code null} exactly when {@code
 *     priceBasis} is
 */
public record DailyTrade(
    @Nullable BigDecimal closePrice,
    @Nullable BigInteger numberOfTrades,
    @Nullable BigDecimal turnover,
    YieldFigure xirr,
    @Nullable PriceBasis priceBasis,
    @Nullable PriceBasisSource priceBasisSource) {

  /**
   * Drops an unpaired basis, as {@link BondYield} does, and any basis of a date without a yield
   * record, so one bad stored row never fails a whole chart.
   */
  public DailyTrade {
    if (priceBasis == null
        || priceBasisSource == null
        || xirr.reason() == YieldReason.NOT_YET_COMPUTED) {
      priceBasis = null;
      priceBasisSource = null;
    }
  }

  /**
   * Returns the values of a traded date of which nothing else is stored.
   *
   * @return a trade whose yield is {@link YieldReason#NOT_YET_COMPUTED} and every other value
   *     {@code null}
   */
  static DailyTrade notRecorded() {
    return new DailyTrade(
        null, null, null, YieldFigure.absent(YieldReason.NOT_YET_COMPUTED), null, null);
  }

  /** Returns whether the date has a yield record, whether or not its yield is shown. */
  boolean hasYieldRecord() {
    return xirr.reason() != YieldReason.NOT_YET_COMPUTED;
  }
}
