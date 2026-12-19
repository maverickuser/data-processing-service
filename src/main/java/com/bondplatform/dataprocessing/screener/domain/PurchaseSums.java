package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What buying a number of bonds at the last close price costs and pays back, exact and never
 * rounded (LLD section 20.12, decision 0016, AC-2), so the site does no arithmetic. A matured bond
 * keeps its sums (owner answer G2-Q1).
 *
 * @param youPay the close price times the quantity, or {@code null} without a close price
 * @param youReceive the total of the listed payments for the quantity, or {@code null} when it is
 *     unknown or no payment is listed
 * @param youEarn {@code youReceive} less {@code youPay}, negative when less comes back, or {@code
 *     null} when either is unknown
 * @param youGetBack how {@code youReceive} compares with {@code youPay}, or {@code null} when
 *     {@code youEarn} is unknown
 */
public record PurchaseSums(
    @Nullable BigDecimal youPay,
    @Nullable BigDecimal youReceive,
    @Nullable BigDecimal youEarn,
    @Nullable GetBack youGetBack) {

  /**
   * Works out the sums for the table's quantity. Never throws.
   *
   * @param closePrice the last close price of one bond, or {@code null}
   * @param table the bond's future payments for the quantity
   * @return the sums
   */
  public static PurchaseSums of(@Nullable BigDecimal closePrice, CashFlowTable table) {
    BigDecimal youPay =
        closePrice == null ? null : closePrice.multiply(BigDecimal.valueOf(table.quantity()));
    // No future payment on record is an unknown total, not a total of 0 (owner answer G2-OQ-2)
    BigDecimal youReceive = table.payments().isEmpty() ? null : table.totalForQuantity().total();
    if (youPay == null || youReceive == null) {
      return new PurchaseSums(youPay, youReceive, null, null);
    }
    BigDecimal youEarn = youReceive.subtract(youPay);
    return new PurchaseSums(youPay, youReceive, youEarn, GetBack.of(youEarn));
  }

  /** How the money received compares with the money paid. */
  public enum Comparison {
    /** More comes back than is paid. */
    MORE,
    /** Less comes back than is paid. */
    LESS,
    /** As much comes back as is paid. */
    SAME
  }

  /**
   * The comparison and the size of the difference, so the site neither compares nor negates.
   *
   * @param comparedWithYouPay whether more, less or the same comes back
   * @param by the absolute difference; never negative
   */
  public record GetBack(Comparison comparedWithYouPay, BigDecimal by) {

    /**
     * Checks the difference.
     *
     * @throws IllegalArgumentException when {@code by} is negative
     */
    public GetBack {
      Objects.requireNonNull(comparedWithYouPay, "comparedWithYouPay");
      if (by.signum() < 0) {
        throw new IllegalArgumentException("The difference is never negative");
      }
    }

    /** Returns the comparison for a difference, received less paid. */
    static GetBack of(BigDecimal youEarn) {
      Comparison comparison =
          switch (youEarn.signum()) {
            case 1 -> Comparison.MORE;
            case -1 -> Comparison.LESS;
            default -> Comparison.SAME;
          };
      return new GetBack(comparison, youEarn.abs());
    }
  }
}
