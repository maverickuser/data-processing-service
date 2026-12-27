package com.bondplatform.dataprocessing.bondyield.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.CouponTerms;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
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
 * Test cases U-YLD-98 and U-YLD-99 (decision 0041): the two real bonds whose readings disagree are
 * hidden, a premium bond with little accrued interest is not.
 */
class PriceBasisUnknownBondsTest {

  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  private static JsonNode read(String name) throws IOException {
    try (InputStream in = PriceBasisUnknownBondsTest.class.getResourceAsStream(name)) {
      return JsonMapper.builder().build().readTree(in);
    }
  }

  private static @Nullable String text(JsonNode node) {
    return node.isNull() ? null : node.stringValue();
  }

  private static StoredCashFlow flow(
      String type, String due, @Nullable String record, @Nullable String amount) {
    return new StoredCashFlow(
        type,
        LocalDate.parse(due),
        record == null ? null : LocalDate.parse(record),
        amount == null ? null : new BigDecimal(amount),
        null,
        Instant.parse("2026-01-01T00:00:00Z"));
  }

  /** {@code INE039A09OX6}, whose rows are {@code [type, record date, due date, amount]}. */
  private static YieldInputs unitRedemptionBond() throws IOException {
    for (JsonNode bond : read("/fixtures/yield/version3/bonds.json").get("bonds")) {
      if (bond.get("isin").stringValue().equals("INE039A09OX6")) {
        List<StoredCashFlow> flows = new ArrayList<>();
        for (JsonNode p : bond.get("cashFlows")) {
          flows.add(
              flow(p.get(0).stringValue(), p.get(2).stringValue(), text(p.get(1)), text(p.get(3))));
        }
        return new YieldInputs(
            flows,
            LocalDate.parse(bond.get("allotment").stringValue()),
            LocalDate.parse(bond.get("redemption").stringValue()),
            new BigDecimal("0.0872"));
      }
    }
    throw new IllegalStateException("INE039A09OX6");
  }

  /** {@code INE549K07DN1}, with its terms: its rows are {@code [type, due, record, amount]}. */
  private static YieldInputs derivedRepaymentBond() throws IOException {
    for (JsonNode bond : read("/fixtures/derived-repayment/bonds.json")) {
      if (bond.get("isin").stringValue().equals("INE549K07DN1")) {
        List<StoredCashFlow> flows = new ArrayList<>();
        for (JsonNode p : bond.get("payments")) {
          flows.add(
              flow(p.get(0).stringValue(), p.get(1).stringValue(), text(p.get(2)), text(p.get(3))));
        }
        JsonNode t = bond.get("terms");
        BigDecimal rate = new BigDecimal(bond.get("couponRate").stringValue());
        CouponTerms terms =
            CouponTerms.parse(
                    new CouponTerms.Stored(
                        text(t.get("couponBasis")),
                        text(t.get("rateText")),
                        text(t.get("resetText")),
                        text(t.get("frequencyText")),
                        text(t.get("dayCount")),
                        text(t.get("stepUp")),
                        text(t.get("stepDown")),
                        text(t.get("redemptionPremium")),
                        text(t.get("perpetual")),
                        text(t.get("description")),
                        text(t.get("couponType")),
                        text(t.get("redemptionType")),
                        new BigDecimal(t.get("originalFaceValue").stringValue())),
                    rate)
                .orElseThrow();
        return new YieldInputs(
            flows,
            LocalDate.parse(bond.get("allotmentDate").stringValue()),
            LocalDate.parse(bond.get("redemptionDate").stringValue()),
            rate,
            terms);
      }
    }
    throw new IllegalStateException("INE549K07DN1");
  }

  private static YieldPrices prices(String isin, String date, String close, String face) {
    return new YieldPrices(
        Isin.of(isin),
        LocalDate.parse(date),
        "BSE",
        new BigDecimal(close),
        new BigDecimal(face),
        BigInteger.ONE,
        new BigDecimal(close));
  }

  private BondYieldRecord written(YieldPrices prices, YieldInputs inputs) {
    return new ContainedCalculation(calculator)
        .calculate(List.of(prices), Map.of(prices.isin(), inputs), Map.of())
        .getFirst();
  }

  private static BigDecimal percent(@Nullable BigDecimal value) {
    return Objects.requireNonNull(value).movePointRight(2).setScale(2, RoundingMode.HALF_UP);
  }

  private void assertHidden(YieldPrices prices, YieldInputs inputs, String clean, String dirty) {
    BondYieldRecord other =
        calculator.calculate(
            prices,
            inputs,
            new PriceBasisDecision(
                PriceBasis.DIRTY, PriceBasisSource.INFERRED, null, 0, 0, 0, null, null));
    assertThat(percent(other.xirr().value())).isEqualByComparingTo(dirty);

    BondYieldRecord record = written(prices, inputs);

    assertThat(record.xirr().reason()).isEqualTo(YieldReason.PRICE_BASIS_UNKNOWN);
    assertThat(percent(record.xirr().value())).isEqualByComparingTo(clean);
    assertThat(record.vwapYield().reason()).isEqualTo(YieldReason.PRICE_BASIS_UNKNOWN);
    assertThat(record.priceBasis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(record.priceBasisSource()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(ContainedCalculation.countsOf(List.of(record)).logFields())
        .contains("priceBasisUnknown=1");
  }

  @Test
  void unitRedemptionBondIsHidden() throws IOException {
    assertHidden(
        prices("INE039A09OX6", "2026-12-04", "5127.00", "5000.00"),
        unitRedemptionBond(),
        "0.59",
        "20.61");
  }

  // the DIRTY reading, 10.20%, is less than 3 points above the 9.5% coupon but far above 2.96%
  @Test
  void derivedRepaymentBondIsHidden() throws IOException {
    assertHidden(
        prices("INE549K07DN1", "2026-10-28", "1042.48", "1000.00"),
        derivedRepaymentBond(),
        "2.96",
        "10.20");
  }

  // 10% yearly, two years left, a few days after a coupon date: the accrued interest is small
  @ParameterizedTest
  @CsvSource({"1140.00", "1100.00"})
  void premiumBondWithLittleAccruedInterestIsShown(String close) {
    YieldInputs bond =
        new YieldInputs(
            List.of(
                flow("Interest", "2027-10-01", null, "100.00"),
                flow("Interest", "2028-10-01", null, "100.00"),
                flow("Full Redemption", "2028-10-01", null, "1000.00")),
            LocalDate.parse("2025-10-01"),
            LocalDate.parse("2028-10-01"),
            new BigDecimal("0.10"));

    BondYieldRecord record = written(prices("INE000000001", "2026-10-05", close, "1000.00"), bond);

    assertThat(record.xirr().reason()).isNull();
    assertThat(record.xirr().value()).isLessThan(new BigDecimal("0.07"));
  }

  // the calculator itself is unchanged, so the price-basis decider reads what it read before
  @Test
  void calculatorStillShowsTheCleanReading() throws IOException {
    assertThat(
            calculator
                .calculate(
                    prices("INE039A09OX6", "2026-12-04", "5127.00", "5000.00"),
                    unitRedemptionBond(),
                    PriceBasisDecision.cleanDefault())
                .xirr()
                .reason())
        .isNull();
  }
}
