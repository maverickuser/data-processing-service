package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.domain.BondYield;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.YieldCompounding;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The {@code yieldToMaturity} of one bond's details (LLD section 20.12, decision 0020): the stored
 * record of its last trade date, or {@link YieldReason#NOT_YET_COMPUTED} everywhere without one. It
 * is never {@code null} as a whole; every property is present.
 *
 * @param status {@code AVAILABLE} exactly when the headline yield has no reason
 * @param reason the reason of {@code xirr}, or {@code null}
 * @param priceDate the last trade date the record belongs to, or {@code null} without a trade
 * @param priceAgeDays the details' {@code lastTradeAgeDays}, or {@code null}
 * @param settlementDate the settlement date, or {@code null}
 * @param cleanPrice the close price used, or {@code null}
 * @param accruedInterest the accrued interest, negative when ex-interest, or {@code null}
 * @param dirtyPrice the clean price plus the accrued interest, or {@code null}
 * @param vwapPrice the volume-weighted price, or {@code null}
 * @param streetYieldCompounding how the street yield compounds, or {@code null}
 * @param priceBasis how the close price is quoted, or {@code null}
 * @param priceBasisSource how the basis was decided, or {@code null}
 * @param xirr the headline yield
 * @param streetYield the street yield
 * @param vwapYield the yield at the volume-weighted price
 * @param calculationVersion the version that stored the record, or {@code null}
 * @param computedAt when it was stored, or {@code null}
 */
record BondYieldResponse(
    Status status,
    @Nullable YieldReason reason,
    @Nullable LocalDate priceDate,
    @Nullable Long priceAgeDays,
    @Nullable LocalDate settlementDate,
    @Nullable BigDecimal cleanPrice,
    @Nullable BigDecimal accruedInterest,
    @Nullable BigDecimal dirtyPrice,
    @Nullable BigDecimal vwapPrice,
    @Nullable YieldCompounding streetYieldCompounding,
    @Nullable PriceBasis priceBasis,
    @Nullable PriceBasisSource priceBasisSource,
    YieldFigureResponse xirr,
    YieldFigureResponse streetYield,
    YieldFigureResponse vwapYield,
    @Nullable Integer calculationVersion,
    @Nullable Instant computedAt) {

  /** Whether the headline yield has a shown value. */
  enum Status {
    AVAILABLE,
    UNAVAILABLE
  }

  /**
   * Maps a bond's yield record.
   *
   * @param stored the stored record, or its absence as {@link BondYield#notYetComputed()}
   * @param priceDate the bond's last trade date, which the record belongs to
   * @param priceAgeDays the bond's {@code lastTradeAgeDays}
   */
  static BondYieldResponse of(
      BondYield stored, @Nullable LocalDate priceDate, @Nullable Long priceAgeDays) {
    YieldFigureResponse xirr = YieldFigureResponse.of(stored.xirr());
    return new BondYieldResponse(
        stored.available() ? Status.AVAILABLE : Status.UNAVAILABLE,
        xirr.reason(),
        priceDate,
        priceAgeDays,
        stored.settlementDate(),
        stored.cleanPrice(),
        stored.accruedInterest(),
        stored.dirtyPrice(),
        stored.vwapPrice(),
        stored.streetYieldCompounding(),
        stored.priceBasis(),
        stored.priceBasisSource(),
        xirr,
        YieldFigureResponse.of(stored.streetYield()),
        YieldFigureResponse.of(stored.vwapYield()),
        stored.calculationVersion(),
        stored.computedAt());
  }
}
