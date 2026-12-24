package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test cases U-YLD-19 and U-YLD-17 (calculation version 2): the {@code basis} section of {@code
 * golden.json} (a half-yearly and an annual bond in its final period on {@code CLEAN} and {@code
 * DIRTY}, cumulative bonds with a stale past interest entry and with a large final interest on
 * {@code ACCRETED}) goes through {@link BondYieldCalculator} and matches QuantLib and pyxirr; and
 * on the stale-entry fixtures {@link AccrualTimeline#accruedAt} equals the calculator's accrued
 * interest at every settlement date (D-2a1 review finding R2).
 */
class PriceBasisGoldenTest {

  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  private static List<JsonNode> cases() throws IOException {
    try (InputStream in =
        Objects.requireNonNull(
            PriceBasisGoldenTest.class.getResourceAsStream("/fixtures/yield/golden.json"))) {
      List<JsonNode> cases = new ArrayList<>();
      JsonMapper.builder().build().readTree(in).get("basis").forEach(cases::add);
      return cases;
    }
  }

  private static List<JsonNode> realBonds() throws IOException {
    try (InputStream in =
        Objects.requireNonNull(
            PriceBasisGoldenTest.class.getResourceAsStream("/fixtures/yield/real-bonds.json"))) {
      List<JsonNode> bonds = new ArrayList<>();
      JsonMapper.builder().build().readTree(in).forEach(bonds::add);
      return bonds;
    }
  }

  @Test
  void everyBasisCaseMatchesTheOracles() throws IOException {
    List<JsonNode> cases = cases();
    for (JsonNode bond : cases) {
      BondYieldRecord stored =
          calculator.calculate(
              RealBondsTest.pricesOf(bond),
              RealBondsTest.inputsOf(bond),
              RealBondsTest.decisionOf(bond));
      RealBondsTest.assertComputed(bond, stored);
    }
    assertThat(cases).hasSize(7);
  }

  @Test
  void dirtyPriceIsTheCleanPriceAndTheAccruedInterestOnEveryCase() throws IOException {
    for (JsonNode bond : cases()) {
      BondYieldRecord stored =
          calculator.calculate(
              RealBondsTest.pricesOf(bond),
              RealBondsTest.inputsOf(bond),
              RealBondsTest.decisionOf(bond));
      assertThat(Objects.requireNonNull(stored.cleanPrice()).add(stored.accruedInterest()))
          .as(bond.get("isin").asString())
          .isEqualByComparingTo(stored.dirtyPrice());
    }
  }

  @Test
  void accruedAtEqualsTheCalculatorsOnTheStaleEntryFixtures() throws IOException {
    List<JsonNode> fixtures = new ArrayList<>();
    for (JsonNode bond : cases()) {
      if (bond.get("basis").asString().equals("ACCRETED")) {
        fixtures.add(bond);
      }
    }
    realBonds().stream()
        .filter(bond -> bond.get("isin").asString().equals("INE039A09OG1"))
        .forEach(fixtures::add);
    int compared = 0;
    for (JsonNode bond : fixtures) {
      YieldInputs inputs = RealBondsTest.inputsOf(bond);
      AccrualTimeline timeline = AccrualTimeline.of(inputs);
      BigDecimal face = new BigDecimal(bond.get("faceValue").asString());
      LocalDate redemption = LocalDate.parse(bond.get("redemption").asString());
      for (LocalDate trade = redemption.minusYears(9);
          trade.isBefore(redemption);
          trade = trade.plusDays(1)) {
        YieldPrices prices =
            new YieldPrices(
                RealBondsTest.pricesOf(bond).isin(),
                trade,
                "BSE",
                new BigDecimal(bond.get("closePrice").asString()),
                face,
                null,
                null);
        LocalDate settlement = SettlementDate.of(trade);
        BigDecimal accrued =
            calculator
                .calculate(prices, inputs, PriceBasisDecision.cleanDefault())
                .accruedInterest();
        assertThat(timeline.buildsAt(settlement, face))
            .as("%s builds at %s", bond.get("isin").asString(), settlement)
            .isEqualTo(accrued != null);
        if (accrued != null) {
          assertThat(timeline.accruedAt(settlement, face).orElse(BigDecimal.ZERO))
              .as("%s accrued at %s", bond.get("isin").asString(), settlement)
              .isEqualByComparingTo(accrued);
          assertThat(
                  YieldCashFlows.build(inputs, prices, settlement).cumulative()
                      == timeline.cumulativeAt(settlement))
              .as("%s cumulative at %s", bond.get("isin").asString(), settlement)
              .isTrue();
          compared++;
        }
      }
    }
    assertThat(compared).isGreaterThan(2_000);
  }
}
