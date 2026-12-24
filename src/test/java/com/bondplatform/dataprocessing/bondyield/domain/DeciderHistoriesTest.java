package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real histories of LLD section 26.4 (U-YLD-06 extended, U-YLD-21's replay): the stored 13 October
 * to 18 December 2026 BSE days of each bond of {@code decider/histories.json}, with that day's BSE
 * reported price, and its NSDL schedule, decided as a whole and replayed day by day.
 */
class DeciderHistoriesTest {

  private final PriceBasisDecider decider =
      new PriceBasisDecider(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));

  /** The decision each bond's whole history gives, as {@code basis/source clean:dirty points}. */
  private static final Map<String, String> DECIDED =
      Map.of(
          "INE020B07GX4", "DIRTY/INFERRED 0:0 12 1.0091 0.0504",
          "INE549K07EQ2", "CLEAN/INFERRED 0:0 8 0.0728 0.1057",
          "INE229U07186", "CLEAN/SOURCE 2:0 0 null null",
          "INE733E07JI1", "CLEAN/DEFAULT 0:0 12 0.8530 0.2057",
          "INE964R07192", "CLEAN/DEFAULT 0:0 35 0.5390 0.3213");

  @Test
  void eachWholeHistoryGivesItsRecordedDecision() throws IOException {
    Map<String, JsonNode> bonds = histories();
    assertThat(bonds.keySet()).containsExactlyInAnyOrderElementsOf(DECIDED.keySet());
    for (Map.Entry<String, JsonNode> bond : bonds.entrySet()) {
      PriceBasisDecision decision =
          decider.decide(inputsOf(bond.getValue()), daysOf(bond.getValue()));

      assertThat(summary(decision)).as(bond.getKey()).isEqualTo(DECIDED.get(bond.getKey()));
      assertThat(decision.evidenceThrough())
          .isEqualTo(daysOf(bond.getValue()).getLast().tradeDate());
    }
  }

  /** U-YLD-06 extended: every history bond in {@code real-bonds.json} carries its decided basis. */
  @Test
  void realBondFixturesCarryTheBasisTheirHistoryDecides() throws IOException {
    Map<String, JsonNode> bonds = histories();
    int found = 0;
    try (InputStream in =
        Objects.requireNonNull(
            DeciderHistoriesTest.class.getResourceAsStream("/fixtures/yield/real-bonds.json"))) {
      for (JsonNode fixture : JsonMapper.builder().build().readTree(in)) {
        JsonNode history = bonds.get(fixture.get("isin").asString());
        if (history != null) {
          found++;
          assertThat(fixture.get("basis").asString())
              .as(fixture.get("isin").asString())
              .isEqualTo(decider.decide(inputsOf(history), daysOf(history)).basis().name());
        }
      }
    }
    assertThat(found).isEqualTo(5);
  }

  /**
   * U-YLD-21's replay: decided again after each stored day, as the bhavcopy of that day would, no
   * bond returns to a decision it has left ({@code INE229U07186} and {@code INE964R07192} changed
   * two or more times under the first design).
   */
  @Test
  void replayedDayByDayNoDecisionChangesBack() throws IOException {
    for (Map.Entry<String, JsonNode> bond : histories().entrySet()) {
      YieldInputs inputs = inputsOf(bond.getValue());
      List<BasisEvidenceDay> days = daysOf(bond.getValue());
      List<String> sequence = new ArrayList<>();
      for (int n = 1; n <= days.size(); n++) {
        PriceBasisDecision decision = decider.decide(inputs, days.subList(0, n));
        String pair = decision.basis() + "/" + decision.source();
        if (sequence.isEmpty() || !sequence.getLast().equals(pair)) {
          sequence.add(pair);
        }
      }

      assertThat(sequence).as(bond.getKey()).doesNotHaveDuplicates().hasSizeLessThanOrEqualTo(2);
    }
  }

  private static String summary(PriceBasisDecision decision) {
    return "%s/%s %d:%d %d %s %s"
        .formatted(
            decision.basis(),
            decision.source(),
            decision.sourceCleanDays(),
            decision.sourceDirtyDays(),
            decision.inferredPoints(),
            decision.inferredSlope(),
            decision.inferredSlopeError());
  }

  static Map<String, JsonNode> histories() throws IOException {
    try (InputStream in =
        Objects.requireNonNull(
            DeciderHistoriesTest.class.getResourceAsStream(
                "/fixtures/yield/decider/histories.json"))) {
      Map<String, JsonNode> bonds = new TreeMap<>();
      JsonNode root = JsonMapper.builder().build().readTree(in);
      root.propertyNames().forEach(isin -> bonds.put(isin, root.get(isin)));
      return bonds;
    }
  }

  /** The NSDL schedule in file order, each entry recorded one second after the one before. */
  static YieldInputs inputsOf(JsonNode bond) {
    List<StoredCashFlow> flows = new ArrayList<>();
    Instant recorded = Instant.parse("2026-12-20T00:00:00Z");
    for (JsonNode flow : bond.get("cashFlows")) {
      flows.add(
          new StoredCashFlow(
              flow.get(0).asString(),
              dateOf(flow.get(2)),
              dateOf(flow.get(1)),
              decimalOf(flow.get(3)),
              decimalOf(flow.get(4)),
              recorded));
      recorded = recorded.plusSeconds(1);
    }
    return new YieldInputs(flows, dateOf(bond.get("allotment")), dateOf(bond.get("redemption")));
  }

  static List<BasisEvidenceDay> daysOf(JsonNode bond) {
    List<BasisEvidenceDay> days = new ArrayList<>();
    for (JsonNode day : bond.get("days")) {
      days.add(
          new BasisEvidenceDay(
              Objects.requireNonNull(dateOf(day.get(0))),
              decimalOf(day.get(1)),
              decimalOf(day.get(2)),
              new BigInteger(day.get(3).asString()),
              new BigInteger(day.get(4).asString()),
              decimalOf(day.get(5))));
    }
    return days;
  }

  private static @Nullable LocalDate dateOf(@Nullable JsonNode node) {
    return node == null || node.isNull() ? null : LocalDate.parse(node.asString());
  }

  private static @Nullable BigDecimal decimalOf(@Nullable JsonNode node) {
    return node == null || node.isNull() ? null : new BigDecimal(node.asString());
  }
}
