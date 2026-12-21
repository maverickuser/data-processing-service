package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test case U-SCR-23, decision 0016: what buying a number of bonds costs and pays back (LLD section
 * 20.12, AC-2 with owner answers G2-OQ-2 and G2-Q1), exact and never rounded.
 */
class PurchaseSumsTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-12-18");
  private static final Instant RECORDED = Instant.parse("2026-01-01T00:00:00Z");

  @Test
  void youPayIsTheClosePriceTimesTheQuantityExactly() {
    PurchaseSums one = PurchaseSums.of(new BigDecimal("1012.3456789"), table("1100", 1));
    PurchaseSums many = PurchaseSums.of(new BigDecimal("1012.3456789"), table("1100", 10_000));

    assertThat(one.youPay()).isEqualTo(new BigDecimal("1012.3456789"));
    assertThat(many.youPay()).isEqualTo(new BigDecimal("10123456.7890000"));
    assertThat(many.youReceive()).isEqualTo(new BigDecimal("11000000"));
    assertThat(many.youEarn()).isEqualByComparingTo("876543.211");
  }

  @ParameterizedTest
  @CsvSource({
    "1000.50, 1100.75, 100.25, MORE, 100.25",
    "1100.75, 1000.50, -100.25, LESS, 100.25",
    "1000.50, 1000.50, 0.00, SAME, 0.00",
    // SAME by sign, whatever the scales of the price and the total
    "1000.00, 1000, 0.00, SAME, 0.00"
  })
  void youEarnIsTheDifferenceAndYouGetBackItsDirectionAndSize(
      String closePrice,
      String total,
      String youEarn,
      PurchaseSums.Comparison comparison,
      String by) {
    PurchaseSums sums = PurchaseSums.of(new BigDecimal(closePrice), table(total, 1));

    assertThat(sums.youReceive()).isEqualTo(new BigDecimal(total));
    assertThat(sums.youEarn()).isEqualTo(new BigDecimal(youEarn));
    assertThat(sums.youGetBack())
        .isEqualTo(new PurchaseSums.GetBack(comparison, new BigDecimal(by)));
  }

  @Test
  void noClosePriceLeavesOnlyYouReceive() {
    PurchaseSums sums = PurchaseSums.of(null, table("1100", 2));

    assertThat(sums).isEqualTo(new PurchaseSums(null, new BigDecimal("2200"), null, null));
  }

  @Test
  void unknownTotalLeavesOnlyYouPay() {
    PurchaseSums sums = PurchaseSums.of(new BigDecimal("990"), table(null, 1));

    assertThat(sums).isEqualTo(new PurchaseSums(new BigDecimal("990"), null, null, null));
  }

  /** Owner answer G2-OQ-2: no future payment on record is an unknown total, not one of 0. */
  @Test
  void emptyTableLeavesOnlyYouPay() {
    CashFlowTable empty = CashFlowScheduler.schedule(List.of(), null, AS_OF, 3);

    PurchaseSums sums = PurchaseSums.of(new BigDecimal("990"), empty);

    assertThat(sums).isEqualTo(new PurchaseSums(new BigDecimal("2970"), null, null, null));
  }

  /** Owner answer G2-Q1: a matured bond's sums are still worked out from what is still listed. */
  @Test
  void maturedBondWithPaymentStillListedKeepsItsSums() {
    PurchaseSums sums = PurchaseSums.of(new BigDecimal("1000"), table("1000", 1));

    assertThat(sums.youGetBack())
        .isEqualTo(new PurchaseSums.GetBack(PurchaseSums.Comparison.SAME, BigDecimal.ZERO));
  }

  @Test
  void refusesNegativeDifference() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> new PurchaseSums.GetBack(PurchaseSums.Comparison.LESS, new BigDecimal("-1")));
  }

  /** A table of one future payment with the given amount per bond. */
  private static CashFlowTable table(@Nullable String amount, int quantity) {
    StoredCashFlow flow =
        new StoredCashFlow(
            "Interest",
            AS_OF.plusDays(1),
            null,
            amount == null ? null : new BigDecimal(amount),
            null,
            RECORDED);
    return CashFlowScheduler.schedule(List.of(flow), null, AS_OF, quantity);
  }
}
