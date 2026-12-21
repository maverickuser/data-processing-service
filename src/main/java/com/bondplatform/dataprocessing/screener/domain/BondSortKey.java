package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The values the row sorts of {@link ScreenerSort} read. A row and a page position after a row both
 * have them, so one comparator orders rows and finds the rows after a position.
 */
interface BondSortKey {

  /** Returns the lead rating's notch, or {@code null} when unrated. */
  @Nullable Notch leadNotch();

  /** Returns the coupon in percentage points, or {@code null} when not known. */
  @Nullable BigDecimal couponRate();

  /** Returns the redemption date, or {@code null} when not known. */
  @Nullable LocalDate redemptionDate();

  /** Returns the latest close price, or {@code null} when not known. */
  @Nullable BigDecimal closePrice();

  /** Returns the shown yield to maturity, or {@code null} when it has none. */
  @Nullable BigDecimal shownYield();

  /** Returns the issuer name, or {@code null} when not known. */
  @Nullable String issuerName();

  /** Returns the traded volume of one period, in bond units. */
  BigInteger tradedVolume(VolumePeriod period);

  /** Returns the ISIN, the last tie-break of every sort. */
  Isin isin();
}
