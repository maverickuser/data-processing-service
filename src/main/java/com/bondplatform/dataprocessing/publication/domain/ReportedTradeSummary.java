package com.bondplatform.dataprocessing.publication.domain;

import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One security's reported over-the-counter trading on one exchange on one day: a row of BSE's
 * {@code icdm} file (LLD sections 26.1 and 26.3).
 *
 * <p>The security, trade date and exchange identify it. Publishing it replaces the stored row
 * entirely, so a {@code null} here clears what was stored before. Prices are per 100 of face value
 * and clean; the coupon rate and the yield are in percent; the turnover is in rupees lakh.
 *
 * @param source the canonical row this summary was mapped from
 */
public record ReportedTradeSummary(
    Isin isin,
    TradeDate tradeDate,
    ExchangeName exchangeName,
    @Nullable String securityCode,
    @Nullable BigDecimal couponRate,
    @Nullable LocalDate maturityDate,
    @Nullable BigDecimal lastTradedPrice,
    @Nullable BigDecimal weightedAveragePrice,
    @Nullable BigDecimal weightedAverageYield,
    @Nullable BigDecimal turnoverLakh,
    @Nullable BigDecimal faceValue,
    SourceReference source) {

  /** Rejects a summary without its identity or its source. */
  public ReportedTradeSummary {
    Objects.requireNonNull(isin, "isin");
    Objects.requireNonNull(tradeDate, "tradeDate");
    Objects.requireNonNull(exchangeName, "exchangeName");
    Objects.requireNonNull(source, "source");
  }
}
