package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The trading table of the bond details (LLD section 20.12, decision 0014): bonds traded over 1
 * week, 1, 3 and 6 months, for the bond and for all of its issuer's bonds in the copy.
 *
 * @param issuerBondCount the copy's rows with the bond's issuer name, the bond included; {@code
 *     null} when the bond has no issuer name
 * @param periods one entry per period of {@link #PERIODS}, in that order
 */
public record TradingSummary(@Nullable Integer issuerBondCount, List<PeriodVolume> periods) {

  /** The periods of the table. */
  public static final List<VolumePeriod> PERIODS =
      List.of(
          VolumePeriod.ONE_WEEK,
          VolumePeriod.ONE_MONTH,
          VolumePeriod.THREE_MONTHS,
          VolumePeriod.SIX_MONTHS);

  /** Keeps an unmodifiable copy of the periods. */
  public TradingSummary {
    periods = List.copyOf(periods);
  }

  /**
   * Sums a bond's and its issuer's volumes over a copy's rows. Matured rows count: they traded in
   * the window. Rows without an issuer name have no issuer volume.
   *
   * @param bond the bond's row
   * @param rows every row of the copy that holds it
   * @return the table
   */
  public static TradingSummary of(ScreenerBond bond, List<ScreenerBond> rows) {
    String issuerName = bond.issuerName();
    List<ScreenerBond> issuerRows =
        issuerName == null
            ? List.of()
            : rows.stream().filter(row -> issuerName.equals(row.issuerName())).toList();
    List<PeriodVolume> periods = new ArrayList<>(PERIODS.size());
    for (VolumePeriod period : PERIODS) {
      BigInteger issuer =
          issuerName == null
              ? null
              : issuerRows.stream()
                  .map(row -> row.tradedVolume(period))
                  .reduce(BigInteger.ZERO, BigInteger::add);
      periods.add(new PeriodVolume(period, bond.tradedVolume(period), issuer));
    }
    return new TradingSummary(issuerName == null ? null : issuerRows.size(), periods);
  }

  /**
   * One period's volumes, in bond units.
   *
   * @param period the period
   * @param bond the bond's volume
   * @param issuer the sum over the issuer's bonds, or {@code null} without an issuer name
   */
  public record PeriodVolume(VolumePeriod period, BigInteger bond, @Nullable BigInteger issuer) {
    /** Requires the bond's volume. */
    public PeriodVolume {
      Objects.requireNonNull(bond);
    }
  }
}
