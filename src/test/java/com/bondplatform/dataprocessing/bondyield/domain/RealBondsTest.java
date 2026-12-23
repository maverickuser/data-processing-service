package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test case U-YLD-06 (AC-4, AC-5, AC-6): the NSDL schedules and prices of 60 bonds traded on 1
 * October 2026 ({@code real-bonds.json}, built from the calibration inputs of decision 0021), each
 * on {@code CLEAN}, and the two bonds of the yield-price-basis requirement traded on 17 December
 * 2026 ({@code INE039A09OG1} on {@code ACCRETED}, {@code INE027E07AL1} on {@code DIRTY}), and four
 * bonds of the decider histories at their latest stored day on the basis their history decides
 * ({@code INE020B07GX4}, {@code INE549K07EQ2}, {@code INE733E07JI1}, {@code INE964R07192}, see
 * {@link DeciderHistoriesTest}) go through {@link BondYieldCalculator} on the fixture's basis. A
 * bond with a recorded reason has it for every figure; any other has its XIRR within 1e-6 of
 * QuantLib and pyxirr and its street yield within 1e-9 of the hand value and within 1e-6 of
 * QuantLib, except the bonds recorded as differing (LLD section 24.11).
 */
class RealBondsTest {
  private static final BigDecimal XIRR_TOLERANCE = new BigDecimal("1E-6");
  private static final BigDecimal HAND_TOLERANCE = new BigDecimal("1E-9");
  private static final Instant RECORDED = Instant.parse("2026-09-01T00:00:00Z");

  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  private static BigDecimal value(YieldFigure figure) {
    return Objects.requireNonNull(figure.value());
  }

  private static BondYieldRecord record(Map<String, BondYieldRecord> records, String isin) {
    return Objects.requireNonNull(records.get(isin));
  }

  private static @Nullable String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asString();
  }

  private static @Nullable LocalDate date(@Nullable String text) {
    return text == null ? null : LocalDate.parse(text);
  }

  /** The decision a fixture's basis stands for, with a source section 26.4 pairs it with. */
  static PriceBasisDecision decisionOf(JsonNode bond) {
    return switch (PriceBasis.valueOf(bond.get("basis").asString())) {
      case CLEAN -> PriceBasisDecision.cleanDefault();
      case DIRTY ->
          new PriceBasisDecision(
              PriceBasis.DIRTY, PriceBasisSource.SOURCE, null, 0, 2, 0, null, null);
      case ACCRETED ->
          new PriceBasisDecision(
              PriceBasis.ACCRETED, PriceBasisSource.INFERRED, null, 0, 0, 0, null, null);
    };
  }

  static YieldInputs inputsOf(JsonNode bond) {
    List<StoredCashFlow> flows = new ArrayList<>();
    for (JsonNode flow : bond.get("cashFlows")) {
      String amount = flow.get(3).isNull() ? null : flow.get(3).asString();
      flows.add(
          new StoredCashFlow(
              flow.get(0).asString(),
              date(flow.get(2).asString()),
              flow.get(1).isNull() ? null : date(flow.get(1).asString()),
              amount == null ? null : new BigDecimal(amount),
              null,
              RECORDED));
    }
    return new YieldInputs(flows, date(text(bond, "allotment")), date(text(bond, "redemption")));
  }

  static YieldPrices pricesOf(JsonNode bond) {
    return new YieldPrices(
        Isin.of(bond.get("isin").asString()),
        LocalDate.parse(bond.get("tradeDate").asString()),
        "BSE",
        new BigDecimal(bond.get("closePrice").asString()),
        new BigDecimal(bond.get("faceValue").asString()),
        null,
        null);
  }

  private Map<String, BondYieldRecord> calculateAll(List<JsonNode> bonds) {
    Map<String, BondYieldRecord> records = new HashMap<>();
    for (JsonNode bond : bonds) {
      records.put(
          bond.get("isin").asString(),
          calculator.calculate(pricesOf(bond), inputsOf(bond), decisionOf(bond)));
    }
    return records;
  }

  private static List<JsonNode> bonds() throws IOException {
    try (InputStream in =
        Objects.requireNonNull(
            RealBondsTest.class.getResourceAsStream("/fixtures/yield/real-bonds.json"))) {
      List<JsonNode> bonds = new ArrayList<>();
      JsonMapper.builder().build().readTree(in).forEach(bonds::add);
      return bonds;
    }
  }

  /**
   * Asserts one computed fixture: accrued interest, clean and dirty prices exact, the XIRR within
   * 1e-6 of both oracles, the street yield against its oracles, no VWAP yield without volume, and
   * the record's basis, source and version.
   */
  static void assertComputed(JsonNode bond, BondYieldRecord stored) {
    String isin = bond.get("isin").asString();
    PriceBasisDecision decision = decisionOf(bond);
    assertThat(stored.calculationVersion()).as("%s version", isin).isEqualTo(2);
    assertThat(stored.priceBasis()).as("%s basis", isin).isEqualTo(decision.basis());
    assertThat(stored.priceBasisSource()).as("%s source", isin).isEqualTo(decision.source());
    assertThat(stored.accruedInterest())
        .as("%s accrued", isin)
        .isEqualByComparingTo(bond.get("accrued").asString());
    assertThat(stored.dirtyPrice())
        .as("%s dirty", isin)
        .isEqualByComparingTo(bond.get("dirty").asString());
    String clean = bond.has("clean") ? text(bond, "clean") : bond.get("closePrice").asString();
    if (clean == null) {
      assertThat(stored.cleanPrice()).as("%s clean", isin).isNull();
    } else {
      assertThat(stored.cleanPrice()).as("%s clean", isin).isEqualByComparingTo(clean);
    }
    assertThat(
            value(stored.xirr())
                .subtract(new BigDecimal(bond.get("xirrQuantlib").asString()))
                .abs())
        .as("%s against QuantLib", isin)
        .isLessThan(XIRR_TOLERANCE);
    assertThat(
            value(stored.xirr()).subtract(new BigDecimal(bond.get("xirrPyxirr").asString())).abs())
        .as("%s against pyxirr", isin)
        .isLessThan(XIRR_TOLERANCE);
    assertStreetYield(isin, stored, bond.get("street"));
    assertThat(stored.vwapYield())
        .as("%s has no volume", isin)
        .isEqualTo(YieldFigure.absent(YieldReason.NO_PRICE));
  }

  @Test
  void everyBondHasItsRecordedReasonOrMatchesTheOracles() throws IOException {
    List<JsonNode> bonds = bonds();
    Map<String, BondYieldRecord> records = calculateAll(bonds);
    int refused = 0;
    int computed = 0;
    for (JsonNode bond : bonds) {
      String isin = bond.get("isin").asString();
      BondYieldRecord stored = record(records, isin);
      if (text(bond, "reason") != null) {
        YieldReason reason = YieldReason.valueOf(bond.get("reason").asString());
        assertThat(stored.xirr()).as(isin).isEqualTo(YieldFigure.absent(reason));
        assertThat(stored.streetYield()).as(isin).isEqualTo(YieldFigure.absent(reason));
        refused++;
        continue;
      }
      assertComputed(bond, stored);
      computed++;
    }
    assertThat(refused).isEqualTo(9);
    assertThat(computed).isEqualTo(57);
  }

  private static void assertStreetYield(String isin, BondYieldRecord stored, JsonNode street) {
    assertThat(Objects.requireNonNull(stored.streetYieldCompounding()).name())
        .as("%s compounding", isin)
        .isEqualTo(street.get("compounding").asString());
    BigDecimal yield = value(stored.streetYield());
    assertThat(yield.subtract(new BigDecimal(street.get("hand").asString())).abs())
        .as("%s against the hand value", isin)
        .isLessThan(HAND_TOLERANCE);
    String quantlib = text(street, "quantlib");
    if (quantlib != null) {
      BigDecimal gap = yield.subtract(new BigDecimal(quantlib)).abs();
      if (street.get("differs").asBoolean()) {
        assertThat(gap).as("%s is a recorded difference", isin).isGreaterThan(XIRR_TOLERANCE);
      } else {
        assertThat(gap).as("%s against QuantLib", isin).isLessThan(XIRR_TOLERANCE);
      }
    }
  }

  @Test
  void theNamedBondsGiveTheRecordedOutcomes() throws IOException {
    Map<String, BondYieldRecord> records = calculateAll(bonds());

    // a zero-coupon bond whose NSDL redemption omits a premium: a yield inside the range, wrong
    assertThat(record(records, "INE918K07QV3").xirr().value())
        .isBetween(BigDecimal.ZERO, new BigDecimal("0.005"));
    // instalments labelled "Full Redemption", and a final due date a day early: both compute
    assertThat(record(records, "INE03K307215").xirr().reason()).isNull();
    assertThat(record(records, "INE01HV07593").xirr().reason()).isNull();
    assertThat(record(records, "INE549K07IV3").xirr().reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(record(records, "INE939X07275").xirr().reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(record(records, "INE062A08314").xirr().reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(record(records, "INE540P07418").xirr().reason())
        .isEqualTo(YieldReason.NO_CASH_FLOWS);
  }

  @Test
  void cumulativeBondWithStalePastEntryHasAboutFifteenPercent() throws IOException {
    // AC-4: close 18,199, 18,618 due 2027-02-15; version 1 accrued years of interest on top
    BondYieldRecord ifci = record(calculateAll(bonds()), "INE039A09OG1");

    assertThat(ifci.accruedInterest()).isEqualByComparingTo("0");
    assertThat(value(ifci.xirr())).isBetween(new BigDecimal("0.15"), new BigDecimal("0.155"));
    assertThat(ifci.streetYieldCompounding()).isEqualTo(StreetCompounding.YEARLY);
  }

  @Test
  void dirtyQuotedBondHasAboutNinePercentOnDirtyAndIsOutOfRangeOnClean() throws IOException {
    // AC-5: close 1,060.50, 9.05% annual, 90.50 and 1,000 due 2027-04-15
    JsonNode ireda =
        bonds().stream()
            .filter(bond -> bond.get("isin").asString().equals("INE027E07AL1"))
            .findFirst()
            .orElseThrow();

    BondYieldRecord dirty = record(calculateAll(List.of(ireda)), "INE027E07AL1");
    BondYieldRecord clean =
        calculator.calculate(pricesOf(ireda), inputsOf(ireda), PriceBasisDecision.cleanDefault());

    assertThat(value(dirty.xirr())).isBetween(new BigDecimal("0.0895"), new BigDecimal("0.0905"));
    assertThat(clean.xirr().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(clean.dirtyPrice()).isEqualByComparingTo("1121.74");
  }

  @Test
  void noFigureOfAnyRealBondIsZero() throws IOException {
    for (BondYieldRecord stored : calculateAll(bonds()).values()) {
      for (YieldFigure figure : new YieldFigure[] {stored.xirr(), stored.streetYield()}) {
        assertThat(figure.value() == null ? BigDecimal.ONE : figure.value())
            .isNotEqualByComparingTo("0");
      }
    }
  }
}
