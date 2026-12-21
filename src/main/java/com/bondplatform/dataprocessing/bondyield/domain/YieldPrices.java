package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * One daily market summary's key and prices, exact as stored (LLD section 24.1). Prices are clean,
 * per bond, in the unit of {@code faceValue}.
 *
 * @param isin the security
 * @param tradeDate the trade date
 * @param exchangeName the exchange, {@code BSE} for a summary that gets a yield
 * @param closePrice the {@code close_price}, or {@code null}
 * @param faceValue the {@code face_value}, the outstanding face value, or {@code null}
 * @param tradedVolume the {@code traded_volume}, or {@code null}
 * @param turnover the {@code turnover}, or {@code null}
 */
public record YieldPrices(
    Isin isin,
    LocalDate tradeDate,
    String exchangeName,
    @Nullable BigDecimal closePrice,
    @Nullable BigDecimal faceValue,
    @Nullable BigInteger tradedVolume,
    @Nullable BigDecimal turnover) {}
