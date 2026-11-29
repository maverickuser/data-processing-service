package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * A row's latest BSE daily market summary, its fields carried as stored (LLD section 20.6). A null
 * stored value stays null; no earlier summary fills it.
 *
 * @param tradeDate the summary's trade date, the row's last price date
 * @param closePrice the close price of one bond, in the unit of {@code faceValue}, as stored
 * @param faceValue the face value, as stored
 * @param tradedVolume the volume traded that day in bond units, as stored
 */
public record LastTrade(
    LocalDate tradeDate,
    @Nullable BigDecimal closePrice,
    @Nullable BigDecimal faceValue,
    @Nullable BigInteger tradedVolume) {}
