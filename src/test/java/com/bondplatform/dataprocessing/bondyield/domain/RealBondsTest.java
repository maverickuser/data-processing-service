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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
 * QuantLib, except the bonds recorded as differing (LLD section 24.11). Since calculation version 3
 * (decision 0031) the fixtures carry their stored coupon rate and 19 more bonds of the read API
 * (promotion, scaling and low total, {@code version3/bonds.json}), and since decision 0032 two
 * bonds close to their final redemption. The figures here are the calculation before the proximity
 * rule.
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
    String rate = text(bond, "couponRate");
    return new YieldInputs(
        flows,
        date(text(bond, "allotment")),
        date(text(bond, "redemption")),
        rate == null ? null : new BigDecimal(rate));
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
    assertThat(stored.calculationVersion()).as("%s version", isin).isEqualTo(7);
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
    // U-YLD-31: the version 3 flags follow the generator's rules
    assertThat(stored.partialAsFinal())
        .as("%s partialAsFinal", isin)
        .isEqualTo(bond.has("partialAsFinal"));
    assertThat(stored.scaledAmounts()).as("%s scaledAmounts", isin).isEqualTo(bond.has("scaledBy"));
    assertThat(stored.lowRedemptionTotal()).as("%s lowRedemptionTotal", isin).isFalse();
    assertThat(stored.vwapYield())
        .as("%s has no volume", isin)
        .isEqualTo(YieldFigure.absent(YieldReason.NO_PRICE));
  }

  private static final List<String> UNIT_REDEMPTIONS = List.of("INE549K07IV3", "INE039A09OX6");

  @Test
  void everyBondHasItsRecordedReasonOrMatchesTheOracles() throws IOException {
    List<JsonNode> bonds = bonds();
    Map<String, BondYieldRecord> records = calculateAll(bonds);
    int refused = 0;
    int computed = 0;
    for (JsonNode bond : bonds) {
      String isin = bond.get("isin").asString();
      BondYieldRecord stored = record(records, isin);
      if (UNIT_REDEMPTIONS.contains(isin)) {
        // decision 0034 reads their redemption as the face value; the oracle file predates it
        assertThat(stored.unitRedemption()).as(isin).isTrue();
        assertThat(stored.xirr().reason()).as(isin).isNull();
        continue;
      }
      if (isin.equals("INE296Q07100")) {
        // its long-past tie no longer refuses (decision 0034)
        assertThat(stored.xirr().reason()).as(isin).isNull();
        continue;
      }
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
    assertThat(refused).isEqualTo(13);
    assertThat(computed).isEqualTo(71);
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
    // decision 0034: ₹10,000 against one bond's interest on a face value of ₹1,000
    assertThat(record(records, "INE549K07IV3").unitRedemption()).isTrue();
    assertThat(record(records, "INE939X07275").xirr().reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(record(records, "INE062A08314").xirr().reason())
        .isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(record(records, "INE540P07418").xirr().reason())
        .isEqualTo(YieldReason.NO_CASH_FLOWS);
  }

  /**
   * U-YLD-06 extended by decision 0031 (calculation version 3): the stored schedules of the bonds
   * the promotion, the scaling and the low total name, each on its latest stored BSE day.
   */
  @Test
  void theVersionThreeBondsGiveTheRecordedOutcomes() throws IOException {
    Map<String, BondYieldRecord> records = calculateAll(bonds());

    // AC-1, AC-2, AC-3: partial-only schedules reaching the face value compute, promoted
    for (String isin :
        List.of("INE148I07WM8", "INE148I07TG6", "INE148I07TQ5", "INE0NES07287", "INE148I07QX7")) {
      assertThat(record(records, isin).xirr().reason()).as(isin).isNull();
      assertThat(record(records, isin).partialAsFinal()).as(isin).isTrue();
    }
    // AC-3: the last partial 86 days from the redemption date; AC-2: 99,472.19 on 88,889; a stale
    // face value against kept totals of 25,000.03
    for (String isin : List.of("INE148I07NV8", "INE939X07267", "INE06WU07064")) {
      assertThat(record(records, isin).xirr())
          .as(isin)
          .isEqualTo(YieldFigure.absent(YieldReason.INCONSISTENT_SCHEDULE));
      assertThat(record(records, isin).partialAsFinal()).as(isin).isFalse();
    }
    // AC-B1: proven issue-level amounts compute on one bond; the calibration's three as well
    for (String isin :
        List.of(
            "INE540P07475",
            "INE658F08458",
            "INE848E07567",
            "INE134E07562",
            "INE540P07400",
            "INE658F08433",
            "INE658F08490")) {
      assertThat(record(records, isin).xirr().reason()).as(isin).isNull();
      assertThat(record(records, isin).scaledAmounts()).as(isin).isTrue();
    }
    // AC-B2, AC-B3: per-bond interest, no coupon, no whole factor: refused as in version 2
    for (String isin : List.of("INE530B08110", "INE538L07528", "INE526R07017")) {
      assertThat(record(records, isin).xirr())
          .as(isin)
          .isEqualTo(YieldFigure.absent(YieldReason.INCONSISTENT_SCHEDULE));
      assertThat(record(records, isin).scaledAmounts()).as(isin).isFalse();
    }
    // AC-A1: the final "Full Redemption" holds only the last coupon
    for (String isin : List.of("INE05F407EK1", "INE0IID07801")) {
      assertThat(record(records, isin).xirr())
          .as(isin)
          .isEqualTo(YieldFigure.absent(YieldReason.MISSING_FUTURE_AMOUNTS));
      assertThat(record(records, isin).lowRedemptionTotal()).as(isin).isTrue();
    }
    // R equal to face is not a low total; its long-past tie no longer refuses (decision 0034)
    assertThat(record(records, "INE296Q07100").lowRedemptionTotal()).isFalse();
    assertThat(record(records, "INE296Q07100").xirr().reason()).isNull();
  }

  @ParameterizedTest
  @CsvSource({"2027-12-20", "2027-12-31", "2028-01-04"})
  void issueLevelBondWithRepaidOrExInterestPrincipalIsNotScaled(String settlement)
      throws IOException {
    // PR #177 review R1 and R7: INE540P07475's stored flows with a stale face of 5,00,000; the
    // third partial (record 16 Dec, due 31 Dec) is ex-interest, due on settlement, then repaid.
    // Without the guard k = R / face counts the wrong total and doubles every cash flow.
    JsonNode bond =
        bonds().stream()
            .filter(node -> "INE540P07475".equals(text(node, "isin")))
            .findFirst()
            .orElseThrow();
    LocalDate day = LocalDate.parse(settlement);
    YieldPrices prices =
        new YieldPrices(
            Isin.of("INE540P07475"),
            day,
            "BSE",
            new BigDecimal("100"),
            new BigDecimal("500000"),
            null,
            null);

    YieldCashFlows result = YieldCashFlows.build(inputsOf(bond), prices, day);

    assertThat(result.reason()).isEqualTo(YieldReason.INCONSISTENT_SCHEDULE);
    assertThat(result.scaled()).isFalse();
    assertThat(AccrualTimeline.of(inputsOf(bond)).buildsAt(day, new BigDecimal("500000")))
        .isFalse();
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
