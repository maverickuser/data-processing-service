package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.bondyield.domain.PresentValue.Evaluation;
import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.Converged;
import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.NotConverged;
import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.OutOfRange;
import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.Side;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test case U-YLD-07, the XIRR part: convergence, the bracket, the failure outcomes and the clamped
 * cash-weighted guess (LLD section 24.6).
 */
class YieldSolverTest {
  private static final BigDecimal GUESS = new BigDecimal("0.05");
  private final YieldSolver solver = new YieldSolver();
  private final DecimalMath math = new DecimalMath();

  private XirrPresentValue single(String amount, int day) {
    return new XirrPresentValue(math, List.of(new BigDecimal(amount)), List.of(day));
  }

  @Test
  void solvesOneYearAtFivePercent() {
    SolveOutcome outcome = solver.solve(single("105", 365), BigDecimal.valueOf(100), GUESS);
    assertThat(outcome).isInstanceOf(Converged.class);
    assertThat(((Converged) outcome).rate()).isEqualByComparingTo("0.05");
    assertThat(((Converged) outcome).rate().scale()).isEqualTo(12);
  }

  @Test
  void solvesTwoYearsAtTheSquareRoot() {
    SolveOutcome outcome = solver.solve(single("110", 730), BigDecimal.valueOf(100), GUESS);
    // 1.1^0.5 - 1 = 0.048808848170151546991...
    assertThat(((Converged) outcome).rate()).isEqualByComparingTo("0.048808848170");
  }

  @Test
  void solvesNegativeYield() {
    SolveOutcome outcome = solver.solve(single("95", 365), BigDecimal.valueOf(100), GUESS);
    assertThat(((Converged) outcome).rate()).isEqualByComparingTo("-0.05");
  }

  @Test
  void rootAboveOneThousandPercentIsOutOfRangeAboveWithoutValue() {
    SolveOutcome outcome = solver.solve(single("1000", 365), BigDecimal.ONE, GUESS);
    assertThat(outcome).isEqualTo(new OutOfRange(Side.ABOVE));
  }

  @Test
  void rootBelowMinusNinetyNinePercentIsOutOfRangeBelowWithoutValue() {
    SolveOutcome outcome = solver.solve(single("100", 365), BigDecimal.valueOf(20000), GUESS);
    assertThat(outcome).isEqualTo(new OutOfRange(Side.BELOW));
  }

  @Test
  void rootOnLowerBracketEndConverges() {
    SolveOutcome outcome = solver.solve(single("100", 365), BigDecimal.valueOf(10000), GUESS);
    assertThat(((Converged) outcome).rate()).isEqualByComparingTo("-0.99");
  }

  @ParameterizedTest(name = "price {0}")
  @CsvSource({"0", "-1", "-0.01"})
  void priceOfZeroOrLessIsNotConverged(BigDecimal price) {
    assertThat(solver.solve(single("105", 365), price, GUESS)).isEqualTo(new NotConverged());
  }

  @Test
  void reachingTheIterationCapIsNotConverged() {
    int[] calls = {0};
    PresentValue crawler =
        rate -> {
          if (rate.compareTo(BigDecimal.TEN) >= 0) {
            return new Evaluation(BigDecimal.ZERO, BigDecimal.valueOf(-1));
          }
          if (rate.compareTo(new BigDecimal("-0.99")) <= 0) {
            return new Evaluation(BigDecimal.valueOf(1000), BigDecimal.valueOf(-1));
          }
          calls[0]++;
          BigDecimal error = new BigDecimal("1E80").multiply(new BigDecimal("0.5").pow(calls[0]));
          return new Evaluation(BigDecimal.valueOf(100).add(error), new BigDecimal("-1E80"));
        };
    assertThat(solver.solve(crawler, BigDecimal.valueOf(100), GUESS)).isEqualTo(new NotConverged());
    assertThat(calls[0]).isEqualTo(YieldSolver.MAX_ITERATIONS);
  }

  @Test
  void anArithmeticExceptionInTheFunctionPropagatesForTheCallerToContain() {
    PresentValue broken =
        rate -> {
          throw new ArithmeticException("no");
        };
    assertThatThrownBy(() -> solver.solve(broken, BigDecimal.valueOf(100), GUESS))
        .isInstanceOf(ArithmeticException.class);
  }

  @ParameterizedTest(name = "guess {0} starts at {1}")
  @CsvSource({"5, 1", "-3, -0.5", "0.2, 0.2", "-0.5, -0.5", "1, 1"})
  void theGuessIsClampedIntoMinusHalfToOne(BigDecimal guess, BigDecimal firstRate) {
    List<BigDecimal> rates = new ArrayList<>();
    XirrPresentValue inner = single("105", 365);
    PresentValue recording =
        rate -> {
          rates.add(rate);
          return inner.evaluate(rate);
        };
    solver.solve(recording, BigDecimal.valueOf(100), guess);
    // the two bracket ends come first, then the starting rate
    assertThat(rates.get(0)).isEqualByComparingTo("10");
    assertThat(rates.get(1)).isEqualByComparingTo("-0.99");
    assertThat(rates.get(2)).isEqualByComparingTo(firstRate);
  }

  @Test
  void theCashWeightedGuessIsTheSimpleReturnOverTheWeightedLife() {
    assertThat(single("110", 365).guess(BigDecimal.valueOf(100))).isEqualByComparingTo("0.1");
    // 5 at 182.5 days is not allowed (whole days); 5 at 100 and 105 at 400: life
    // (500 + 42000) / 110 / 365 years, return 0.1
    XirrPresentValue two =
        new XirrPresentValue(
            math, List.of(BigDecimal.valueOf(5), BigDecimal.valueOf(105)), List.of(100, 400));
    BigDecimal life =
        new BigDecimal("42500")
            .divide(new BigDecimal("110"), 30, java.math.RoundingMode.HALF_EVEN)
            .divide(BigDecimal.valueOf(365), 30, java.math.RoundingMode.HALF_EVEN);
    BigDecimal expected = new BigDecimal("0.1").divide(life, 15, java.math.RoundingMode.HALF_EVEN);
    assertThat(two.guess(BigDecimal.valueOf(100)).subtract(expected).abs())
        .isLessThan(new BigDecimal("1E-12"));
  }

  @Test
  void cashFlowsOfZeroGiveTheDefaultGuess() {
    assertThat(single("0", 365).guess(BigDecimal.valueOf(100))).isEqualByComparingTo("0.05");
  }

  @Test
  void bisectionTakesOverWhenNewtonStepsCreep() {
    // A function whose reported slope is 1000 times too steep: every Newton step is a thousandth
    // of the distance, so Newton alone would not arrive within the iteration cap.
    BigDecimal root = new BigDecimal("0.3");
    int[] calls = {0};
    PresentValue steep =
        rate -> {
          calls[0]++;
          BigDecimal value =
              BigDecimal.valueOf(100).add(BigDecimal.valueOf(100).multiply(root.subtract(rate)));
          return new Evaluation(value, BigDecimal.valueOf(-100_000));
        };

    SolveOutcome outcome = solver.solve(steep, BigDecimal.valueOf(100), BigDecimal.ZERO);

    assertThat(outcome).isInstanceOf(Converged.class);
    assertThat(((Converged) outcome).rate().subtract(root).abs())
        .isLessThan(new BigDecimal("1E-10"));
    assertThat(calls[0]).isLessThan(YieldSolver.MAX_ITERATIONS);
  }
}
