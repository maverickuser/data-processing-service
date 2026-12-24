package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Test case U-YLD-02 (AC-6): the invariants of migration V15 refused by the constructor, so a
 * defect becomes a {@code CALCULATION_ERROR} record and never a database error (LLD section 22.1).
 */
class BondYieldRecordTest {
  private static final YieldFigure SHOWN = YieldFigure.shown(new BigDecimal("0.1"));

  private static BondYieldRecord record(
      int version,
      @Nullable String clean,
      @Nullable String accrued,
      @Nullable String dirty,
      @Nullable String vwap,
      YieldFigure xirr,
      YieldFigure street,
      YieldFigure vwapYield) {
    return new BondYieldRecord(
        Isin.of("INE000000001"),
        LocalDate.parse("2026-10-01"),
        "BSE",
        version,
        LocalDate.parse("2026-10-02"),
        clean == null ? null : new BigDecimal(clean),
        accrued == null ? null : new BigDecimal(accrued),
        dirty == null ? null : new BigDecimal(dirty),
        vwap == null ? null : new BigDecimal(vwap),
        StreetCompounding.QUARTERLY,
        xirr,
        street,
        vwapYield,
        version >= 2 ? PriceBasis.CLEAN : null,
        version >= 2 ? PriceBasisSource.DEFAULT : null);
  }

  private static BondYieldRecord withFigures(
      YieldFigure xirr, YieldFigure street, YieldFigure vwapYield) {
    return record(1, "100.00", "1.50", "101.50", "100.10", xirr, street, vwapYield);
  }

  private static void assertRejected(Runnable creation) {
    assertThatThrownBy(creation::run).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void acceptsConsistentRecord() {
    BondYieldRecord stored = withFigures(SHOWN, SHOWN, SHOWN);

    assertThat(stored.dirtyPrice()).isEqualByComparingTo("101.50");
    assertThat(stored.calculationVersion()).isEqualTo(1);
  }

  @Test
  void acceptsMissingPricesAndOutOfRangeValues() {
    BondYieldRecord stored =
        record(
            1,
            null,
            null,
            null,
            null,
            YieldFigure.absent(YieldReason.NO_PRICE),
            YieldFigure.absent(YieldReason.IRREGULAR_SCHEDULE),
            YieldFigure.outOfRange(new BigDecimal("0.6")));

    assertThat(stored.vwapYield().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
  }

  @Test
  void acceptsDirtyPriceWithoutCleanPriceOrAccruedInterest() {
    assertThat(record(1, null, "1.50", "101.50", null, SHOWN, SHOWN, SHOWN)).isNotNull();
    assertThat(record(1, "100.00", null, "101.50", null, SHOWN, SHOWN, SHOWN)).isNotNull();
  }

  @Test
  void acceptsCleanPriceBeyondPaiseBecauseV15HasNoScaleCheckOnIt() {
    BondYieldRecord stored = record(1, "100.125", "1.50", "101.625", null, SHOWN, SHOWN, SHOWN);

    assertThat(stored.cleanPrice()).isEqualByComparingTo("100.125");
  }

  @Test
  void rejectsVersionBelowOne() {
    assertRejected(() -> record(0, "100.00", "1.50", "101.50", null, SHOWN, SHOWN, SHOWN));
  }

  @Test
  void rejectsNegativeCleanPrice() {
    assertRejected(() -> record(1, "-1.00", "1.50", "0.50", null, SHOWN, SHOWN, SHOWN));
  }

  @Test
  void rejectsAccruedInterestBeyondPaise() {
    assertRejected(() -> record(1, "100.00", "1.505", "101.505", null, SHOWN, SHOWN, SHOWN));
  }

  @Test
  void acceptsNegativeAccruedInterestOfAnExInterestTrade() {
    assertThat(record(1, "100.00", "-0.82", "99.18", null, SHOWN, SHOWN, SHOWN)).isNotNull();
  }

  @Test
  void rejectsVwapPriceBeyondPaiseOrNegative() {
    assertRejected(() -> record(1, null, null, null, "100.001", SHOWN, SHOWN, SHOWN));
    assertRejected(() -> record(1, null, null, null, "-0.01", SHOWN, SHOWN, SHOWN));
  }

  @Test
  void rejectsDirtyPriceThatIsNotCleanPlusAccrued() {
    assertRejected(() -> record(1, "100.00", "1.50", "101.51", null, SHOWN, SHOWN, SHOWN));
  }

  @Test
  void rejectsReasonTheColumnDoesNotAllow() {
    YieldFigure irregular = YieldFigure.absent(YieldReason.IRREGULAR_SCHEDULE);
    YieldFigure notYet = YieldFigure.absent(YieldReason.NOT_YET_COMPUTED);

    assertRejected(() -> withFigures(irregular, SHOWN, SHOWN));
    assertRejected(() -> withFigures(SHOWN, SHOWN, irregular));
    assertRejected(() -> withFigures(notYet, SHOWN, SHOWN));
    assertRejected(() -> withFigures(SHOWN, notYet, SHOWN));
    assertRejected(() -> withFigures(SHOWN, SHOWN, notYet));
  }

  @Test
  void failedRecordHasEveryFigureAsCalculationError() {
    YieldPrices prices = YieldFixtures.prices("100.00", "100.00");

    BondYieldRecord failed =
        BondYieldRecord.failed(
            prices, LocalDate.parse("2026-10-02"), PriceBasisDecision.cleanDefault());

    assertThat(failed.isin()).isEqualTo(prices.isin());
    assertThat(failed.tradeDate()).isEqualTo(prices.tradeDate());
    assertThat(failed.exchangeName()).isEqualTo("BSE");
    assertThat(failed.settlementDate()).isEqualTo(LocalDate.parse("2026-10-02"));
    assertThat(failed.calculationVersion()).isEqualTo(3).isEqualTo(BondYieldCalculator.VERSION);
    // U-YLD-31: a failed record carries no version 3 flag
    assertThat(failed.partialAsFinal()).isFalse();
    assertThat(failed.scaledAmounts()).isFalse();
    assertThat(failed.lowRedemptionTotal()).isFalse();
    assertThat(failed.priceBasis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(failed.priceBasisSource()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(failed.cleanPrice()).isNull();
    assertThat(failed.streetYieldCompounding()).isNull();
    for (YieldFigure figure :
        new YieldFigure[] {failed.xirr(), failed.streetYield(), failed.vwapYield()}) {
      assertThat(figure).isEqualTo(YieldFigure.absent(YieldReason.CALCULATION_ERROR));
    }
  }

  private static BondYieldRecord withBasis(
      int version, @Nullable PriceBasis basis, @Nullable PriceBasisSource source) {
    return new BondYieldRecord(
        Isin.of("INE000000001"),
        LocalDate.parse("2026-10-01"),
        "BSE",
        version,
        LocalDate.parse("2026-10-02"),
        null,
        null,
        null,
        null,
        null,
        SHOWN,
        SHOWN,
        SHOWN,
        basis,
        source);
  }

  @Test
  void priceBasisIsSetWithItsSourceFromVersionTwoOnAndNeverBefore() {
    assertThat(withBasis(2, PriceBasis.DIRTY, PriceBasisSource.SOURCE).priceBasis())
        .isEqualTo(PriceBasis.DIRTY);
    assertThat(withBasis(1, null, null).priceBasis()).isNull();
    assertRejected(() -> withBasis(2, null, null));
    assertRejected(() -> withBasis(2, PriceBasis.CLEAN, null));
    assertRejected(() -> withBasis(2, null, PriceBasisSource.DEFAULT));
    assertRejected(() -> withBasis(1, PriceBasis.CLEAN, PriceBasisSource.DEFAULT));
  }

  @Test
  void dirtyRecordWithoutCleanPriceIsAccepted() {
    BondYieldRecord stored =
        new BondYieldRecord(
            Isin.of("INE000000001"),
            LocalDate.parse("2026-10-01"),
            "BSE",
            2,
            LocalDate.parse("2026-10-02"),
            null,
            new BigDecimal("2.15"),
            new BigDecimal("2.00"),
            null,
            null,
            YieldFigure.absent(YieldReason.OUT_OF_RANGE),
            YieldFigure.absent(YieldReason.OUT_OF_RANGE),
            YieldFigure.absent(YieldReason.NO_PRICE),
            PriceBasis.DIRTY,
            PriceBasisSource.SOURCE);

    assertThat(stored.cleanPrice()).isNull();
  }
}
