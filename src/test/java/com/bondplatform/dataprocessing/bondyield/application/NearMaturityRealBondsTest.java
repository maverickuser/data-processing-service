package com.bondplatform.dataprocessing.bondyield.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test case U-YLD-37 (AC-3) of decision 0032 on the two bonds the decision names, from their stored
 * schedules and closes in {@code real-bonds.json}: the calculation alone gives the figure that was
 * shown, and the write path's calculation shows none.
 */
class NearMaturityRealBondsTest {

  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  @ParameterizedTest
  @CsvSource({"INE08XP07449, 27, 0.3326", "INE681R08125, 43, 0.0048"})
  void namedBondShowsNoFigureWhileItsCalculationIsUnchanged(String isin, int days, String xirr)
      throws IOException {
    JsonNode bond = fixture(isin);
    YieldPrices prices =
        new YieldPrices(
            Isin.of(isin),
            LocalDate.parse(bond.get("tradeDate").asString()),
            "BSE",
            new BigDecimal(bond.get("closePrice").asString()),
            new BigDecimal(bond.get("faceValue").asString()),
            null,
            null);
    YieldInputs inputs = inputsOf(bond);

    BondYieldRecord before =
        calculator.calculate(prices, inputs, PriceBasisDecision.cleanDefault());
    BondYieldRecord written =
        new ContainedCalculation(calculator)
            .calculate(List.of(prices), Map.of(prices.isin(), inputs), Map.of())
            .getFirst();

    assertThat(before.settlementDate().plusDays(days)).isEqualTo(before.finalRedemptionDate());
    assertThat(Objects.requireNonNull(before.xirr().value()).setScale(4, RoundingMode.HALF_EVEN))
        .isEqualByComparingTo(xirr);
    assertThat(written.xirr().reason()).isEqualTo(YieldReason.TOO_CLOSE_TO_MATURITY);
    assertThat(written.xirr().value()).isEqualTo(before.xirr().value());
    assertThat(written.streetYield().reason()).isEqualTo(YieldReason.TOO_CLOSE_TO_MATURITY);
    assertThat(written.streetYield().value()).isEqualTo(before.streetYield().value());
    // no traded volume in the fixture, so the VWAP figure keeps its own data reason
    assertThat(written.vwapYield().reason()).isEqualTo(YieldReason.NO_PRICE);
  }

  private static JsonNode fixture(String isin) throws IOException {
    try (InputStream in =
        Objects.requireNonNull(
            NearMaturityRealBondsTest.class.getResourceAsStream(
                "/fixtures/yield/real-bonds.json"))) {
      for (JsonNode bond : JsonMapper.builder().build().readTree(in)) {
        if (bond.get("isin").asString().equals(isin)) {
          return bond;
        }
      }
      throw new IllegalStateException("No fixture for " + isin);
    }
  }

  private static YieldInputs inputsOf(JsonNode bond) {
    List<StoredCashFlow> flows = new ArrayList<>();
    for (JsonNode flow : bond.get("cashFlows")) {
      flows.add(
          new StoredCashFlow(
              flow.get(0).asString(),
              LocalDate.parse(flow.get(2).asString()),
              LocalDate.parse(flow.get(1).asString()),
              new BigDecimal(flow.get(3).asString()),
              null,
              Instant.parse("2026-09-01T00:00:00Z")));
    }
    return new YieldInputs(
        flows,
        LocalDate.parse(bond.get("allotment").asString()),
        LocalDate.parse(bond.get("redemption").asString()),
        new BigDecimal(bond.get("couponRate").asString()));
  }
}
