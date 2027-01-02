package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Test case U-SCR-81 (price basis): the pair rules of {@link DailyTrade}. */
class DailyTradeTest {

  private static final YieldFigure SHOWN = YieldFigure.shown(new BigDecimal("0.07"));

  @Test
  void keepsThePairOfRecordWhoseYieldIsShownOrHidden() {
    for (YieldFigure xirr : new YieldFigure[] {SHOWN, YieldFigure.absent(YieldReason.MATURED)}) {
      DailyTrade trade = trade(xirr, PriceBasis.DIRTY, PriceBasisSource.INFERRED);

      assertThat(trade.hasYieldRecord()).isTrue();
      assertThat(trade.priceBasis()).isEqualTo(PriceBasis.DIRTY);
      assertThat(trade.priceBasisSource()).isEqualTo(PriceBasisSource.INFERRED);
    }
  }

  @Test
  void dropsAnUnpairedBasisAndKeepsTheRest() {
    DailyTrade none = trade(SHOWN, null, null);

    assertThat(trade(SHOWN, PriceBasis.CLEAN, null)).isEqualTo(none);
    assertThat(trade(SHOWN, null, PriceBasisSource.SOURCE)).isEqualTo(none);
    assertThat(none.closePrice()).isEqualTo(BigDecimal.TEN);
    assertThat(none.xirr()).isEqualTo(SHOWN);
  }

  @Test
  void dropsTheBasisOfDateWithoutYieldRecord() {
    YieldFigure noRecord = YieldFigure.absent(YieldReason.NOT_YET_COMPUTED);

    DailyTrade trade = trade(noRecord, PriceBasis.CLEAN, PriceBasisSource.SOURCE);

    assertThat(trade).isEqualTo(trade(noRecord, null, null));
    assertThat(trade.hasYieldRecord()).isFalse();
  }

  private static DailyTrade trade(
      YieldFigure xirr, @Nullable PriceBasis basis, @Nullable PriceBasisSource source) {
    return new DailyTrade(BigDecimal.TEN, null, null, xirr, basis, source);
  }
}
