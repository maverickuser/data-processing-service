package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.Converged;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Test case U-YLD-05 (AC-5): the street yield through {@link StreetPeriods}, {@link
 * StreetPresentValue} and {@link YieldSolver} against the fixtures of {@code golden.json}:
 * QuantLib's {@code ActualActual(ISMA, schedule)} yield within 1e-6, the Python {@code decimal}
 * hand value within 1e-9, the periods within 1e-20, and the compounding (LLD sections 24.5 and
 * 24.11).
 */
class StreetYieldGoldenTest {
  private static final BigDecimal QUANTLIB_TOLERANCE = new BigDecimal("1E-6");
  private static final BigDecimal HAND_TOLERANCE = new BigDecimal("1E-9");
  private static final BigDecimal PERIOD_TOLERANCE = new BigDecimal("1E-20");

  private final DecimalMath math = new DecimalMath();
  private final YieldSolver solver = new YieldSolver();

  @Test
  void everyFixtureMatchesTheOraclesThroughThePresentValueAndSolver() throws IOException {
    List<StreetFixture> fixtures = StreetFixture.load();
    assertThat(fixtures).hasSizeGreaterThanOrEqualTo(15);
    int solved = 0;
    for (StreetFixture fixture : fixtures) {
      Optional<StreetPeriods> found =
          StreetPeriods.of(
              fixture.flows(), fixture.settlement(), fixture.allotment(), fixture.redemption());
      if (fixture.compounding() == null) {
        assertThat(found).as(fixture.name()).isEmpty();
        continue;
      }
      StreetPeriods streetPeriods = found.orElseThrow();
      assertThat(streetPeriods.compounding().name())
          .as(fixture.name())
          .isEqualTo(fixture.compounding());
      assertThat(streetPeriods.periods()).as(fixture.name()).hasSameSizeAs(fixture.periods());
      for (int i = 0; i < fixture.periods().size(); i++) {
        assertThat(streetPeriods.periods().get(i).subtract(fixture.periods().get(i)).abs())
            .as("%s period %d", fixture.name(), i)
            .isLessThan(PERIOD_TOLERANCE);
      }
      StreetPresentValue pv =
          new StreetPresentValue(
              math, streetPeriods.compounding(), fixture.amounts(), streetPeriods.periods());

      SolveOutcome outcome = solver.solve(pv, fixture.dirty(), pv.guess(fixture.dirty()));

      BigDecimal yield = ((Converged) outcome).rate();
      assertThat(yield.subtract(fixture.hand()).abs())
          .as("%s against the hand value", fixture.name())
          .isLessThan(HAND_TOLERANCE);
      BigDecimal gap = yield.subtract(fixture.quantlib()).abs();
      if (fixture.differs()) {
        assertThat(gap)
            .as("%s is a listed difference", fixture.name())
            .isGreaterThan(QUANTLIB_TOLERANCE);
      } else {
        assertThat(gap).as("%s against QuantLib", fixture.name()).isLessThan(QUANTLIB_TOLERANCE);
      }
      solved++;
    }
    assertThat(solved).isGreaterThanOrEqualTo(14);
  }

  @Test
  void zeroCouponAndPaidAtMaturityCompoundYearly() throws IOException {
    for (StreetFixture fixture : StreetFixture.load()) {
      if (fixture.flows().cumulative()) {
        StreetPeriods periods =
            StreetPeriods.of(
                    fixture.flows(),
                    fixture.settlement(),
                    fixture.allotment(),
                    fixture.redemption())
                .orElseThrow();
        assertThat(periods.compounding()).as(fixture.name()).isEqualTo(StreetCompounding.YEARLY);
      }
    }
  }

  @Test
  void onePeriodPaymentSolvesToTheHandCalculation() {
    // 102.5 due after exactly one half-year period for 100: y/2 = 2.5%, so y = 5%
    StreetPresentValue pv =
        new StreetPresentValue(
            math,
            StreetCompounding.HALF_YEARLY,
            List.of(new BigDecimal("102.5")),
            List.of(BigDecimal.ONE));

    SolveOutcome outcome =
        solver.solve(pv, BigDecimal.valueOf(100), pv.guess(BigDecimal.valueOf(100)));

    assertThat(((Converged) outcome).rate()).isEqualByComparingTo("0.05");
  }
}
