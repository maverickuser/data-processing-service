package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.Converged;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test case U-YLD-04 (AC-4): the XIRR through {@link XirrPresentValue} and {@link YieldSolver} for
 * every fixture class of the {@code xirr} section of {@code golden.json} matches both oracles,
 * QuantLib's {@code CashFlows.yieldRate} and {@code pyxirr.xirr}, within 1e-6 as a decimal yield
 * (LLD section 24.11).
 */
class XirrGoldenTest {
  private static final BigDecimal TOLERANCE = new BigDecimal("1E-6");

  private final DecimalMath math = new DecimalMath();
  private final YieldSolver solver = new YieldSolver();

  private static JsonNode xirrSection() throws IOException {
    try (InputStream in =
        Objects.requireNonNull(
            XirrGoldenTest.class.getResourceAsStream("/fixtures/yield/golden.json"))) {
      return JsonMapper.builder().build().readTree(in).get("xirr");
    }
  }

  @Test
  void everyFixtureMatchesQuantLibAndPyxirr() throws IOException {
    List<String> kinds = new ArrayList<>();
    int checked = 0;
    for (JsonNode fixture : xirrSection()) {
      LocalDate settlement = LocalDate.parse(fixture.get("settlement").asString());
      List<BigDecimal> amounts = new ArrayList<>();
      List<Integer> days = new ArrayList<>();
      for (JsonNode flow : fixture.get("cashFlows")) {
        days.add(
            Math.toIntExact(
                ChronoUnit.DAYS.between(settlement, LocalDate.parse(flow.get(0).asString()))));
        amounts.add(new BigDecimal(flow.get(1).asString()));
      }
      BigDecimal dirty = new BigDecimal(fixture.get("dirty").asString());
      XirrPresentValue pv = new XirrPresentValue(math, amounts, days);

      SolveOutcome outcome = solver.solve(pv, dirty, pv.guess(dirty));

      BigDecimal rate = ((Converged) outcome).rate();
      String name = fixture.get("name").asString();
      assertThat(rate.subtract(new BigDecimal(fixture.get("quantlib").asString())).abs())
          .as("%s against QuantLib", name)
          .isLessThan(TOLERANCE);
      assertThat(rate.subtract(new BigDecimal(fixture.get("pyxirr").asString())).abs())
          .as("%s against pyxirr", name)
          .isLessThan(TOLERANCE);
      kinds.add(fixture.get("kind").asString());
      checked++;
    }
    assertThat(checked).isGreaterThanOrEqualTo(22);
    assertThat(kinds)
        .contains(
            "regular",
            "zero-coupon",
            "at-maturity",
            "partial-off-cycle",
            "partial-on-cycle",
            "long-first",
            "short-first",
            "short-stub",
            "deep-discount",
            "premium");
  }

  @Test
  void theNamedFixtureClassesAreAllPresent() throws IOException {
    List<String> names = new ArrayList<>();
    xirrSection().forEach(fixture -> names.add(fixture.get("name").asString()));

    assertThat(names)
        .contains(
            "monthly regular",
            "quarterly month-end",
            "half-yearly mid-period",
            "yearly",
            "half-yearly ex-interest",
            "zero-coupon at a premium",
            "zero-coupon at a discount",
            "deep discount at 0.59 times face",
            "premium at 3.5 times face");
  }
}
