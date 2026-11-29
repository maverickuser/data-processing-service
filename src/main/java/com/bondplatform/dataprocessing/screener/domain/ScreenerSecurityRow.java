package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import org.jspecify.annotations.Nullable;

/**
 * One universe security as loaded for the screener copy (LLD section 20.9, first load statement):
 * its stored scalar values, its latest BSE summary and its traded-volume sums.
 *
 * @param isin the security
 * @param issuerName the issuer name as stored
 * @param bseScripCode the {@code security_code} of the latest BSE summary, as stored
 * @param lastTrade the latest BSE summary
 * @param tradedVolumes the traded-volume sums of every period
 */
public record ScreenerSecurityRow(
    Isin isin,
    @Nullable String issuerName,
    @Nullable String bseScripCode,
    LastTrade lastTrade,
    TradedVolumes tradedVolumes) {}
