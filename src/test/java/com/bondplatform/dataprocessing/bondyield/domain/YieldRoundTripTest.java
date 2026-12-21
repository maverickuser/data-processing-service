package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.Converged;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Test cases U-YLD-08, the XIRR and street yield parts: pricing a schedule at a rate and solving
 * the price gives the rate back within 1e-10, in at most 60 iterations (LLD section 24.6). Fixed
 * seed.
 */
class YieldRoundTripTest {
  private static final int SCHEDULES = 10_000;
  private static final BigDecimal TOLERANCE = new BigDecimal("1E-10");
  private static final int MAX_ITERATIONS = 60;
  private static final int BOUND_EVALUATIONS = 2;

  @Test
  void solvingPriceGivesBackRate() {
    Random random = new Random(20261221L);
    DecimalMath math = new DecimalMath();
    YieldSolver solver = new YieldSolver();
    int mostEvaluations = 0;
    for (int i = 0; i < SCHEDULES; i++) {
      int count = 1 + random.nextInt(24);
      List<BigDecimal> amounts = new ArrayList<>();
      List<Integer> days = new ArrayList<>();
      int day = 0;
      for (int k = 0; k < count; k++) {
        day += 30 + random.nextInt(371);
        days.add(day);
        amounts.add(BigDecimal.valueOf(1 + random.nextInt(100_000), 2));
      }
      // rates from -4% to 49%, 4 decimal places
      BigDecimal rate = BigDecimal.valueOf(random.nextInt(5301) - 400, 4);
      XirrPresentValue pv = new XirrPresentValue(math, amounts, days);
      BigDecimal price = pv.evaluate(rate).value();
      int[] evaluations = {0};
      PresentValue counting =
          r -> {
            evaluations[0]++;
            return pv.evaluate(r);
          };

      SolveOutcome outcome = solver.solve(counting, price, pv.guess(price));

      assertThat(outcome).as("schedule %d at %s", i, rate).isInstanceOf(Converged.class);
      BigDecimal solved = ((Converged) outcome).rate();
      assertThat(solved.subtract(rate).abs())
          .as("schedule %d at %s", i, rate)
          .isLessThan(TOLERANCE);
      mostEvaluations = Math.max(mostEvaluations, evaluations[0]);
    }
    assertThat(mostEvaluations).isLessThanOrEqualTo(MAX_ITERATIONS + BOUND_EVALUATIONS);
  }

  @Test
  void paymentOneDayAwayRoundTripsAtThirteenPercent() {
    DecimalMath math = new DecimalMath();
    XirrPresentValue pv = new XirrPresentValue(math, List.of(new BigDecimal("259.31")), List.of(1));
    BigDecimal rate = new BigDecimal("0.1345");
    BigDecimal price = pv.evaluate(rate).value();

    SolveOutcome outcome = new YieldSolver().solve(pv, price, pv.guess(price));

    assertThat(((Converged) outcome).rate().subtract(rate).abs()).isLessThan(TOLERANCE);
  }

  @Test
  void shortSchedulesRoundTripToo() {
    Random random = new Random(20261222L);
    DecimalMath math = new DecimalMath();
    YieldSolver solver = new YieldSolver();
    for (int i = 0; i < SCHEDULES; i++) {
      int count = 1 + random.nextInt(3);
      List<BigDecimal> amounts = new ArrayList<>();
      List<Integer> days = new ArrayList<>();
      int day = 0;
      for (int k = 0; k < count; k++) {
        day += 1 + random.nextInt(20);
        days.add(day);
        amounts.add(BigDecimal.valueOf(1 + random.nextInt(100_000), 2));
      }
      BigDecimal rate = BigDecimal.valueOf(random.nextInt(5301) - 400, 4);
      XirrPresentValue pv = new XirrPresentValue(math, amounts, days);
      BigDecimal price = pv.evaluate(rate).value();

      SolveOutcome outcome = solver.solve(pv, price, pv.guess(price));

      assertThat(outcome).as("schedule %d at %s", i, rate).isInstanceOf(Converged.class);
      assertThat(((Converged) outcome).rate().subtract(rate).abs())
          .as("schedule %d at %s over %s days", i, rate, days)
          .isLessThan(TOLERANCE);
    }
  }

  @Test
  void streetYieldRoundTripsOverGeneratedSchedules() {
    Random random = new Random(20261223L);
    DecimalMath math = new DecimalMath();
    YieldSolver solver = new YieldSolver();
    StreetCompounding[] kinds = StreetCompounding.values();
    int mostEvaluations = 0;
    for (int i = 0; i < SCHEDULES; i++) {
      StreetCompounding compounding = kinds[random.nextInt(kinds.length)];
      int count = 1 + random.nextInt(24);
      List<BigDecimal> amounts = new ArrayList<>();
      List<BigDecimal> periods = new ArrayList<>();
      BigDecimal period = BigDecimal.valueOf(1 + random.nextInt(1000), 3);
      for (int k = 0; k < count; k++) {
        periods.add(period);
        amounts.add(BigDecimal.valueOf(1 + random.nextInt(100_000), 2));
        period = period.add(BigDecimal.ONE.add(BigDecimal.valueOf(random.nextInt(3), 1)));
      }
      BigDecimal rate = BigDecimal.valueOf(random.nextInt(5301) - 400, 4);
      StreetPresentValue pv = new StreetPresentValue(math, compounding, amounts, periods);
      BigDecimal price = pv.evaluate(rate).value();
      int[] evaluations = {0};
      PresentValue counting =
          r -> {
            evaluations[0]++;
            return pv.evaluate(r);
          };

      SolveOutcome outcome = solver.solve(counting, price, pv.guess(price));

      assertThat(outcome).as("schedule %d at %s", i, rate).isInstanceOf(Converged.class);
      assertThat(((Converged) outcome).rate().subtract(rate).abs())
          .as("schedule %d at %s, %s", i, rate, compounding)
          .isLessThan(TOLERANCE);
      mostEvaluations = Math.max(mostEvaluations, evaluations[0]);
    }
    assertThat(mostEvaluations).isLessThanOrEqualTo(MAX_ITERATIONS + BOUND_EVALUATIONS);
  }

  @Test
  void streetYieldOfShortSchedulesRoundTripsToo() {
    Random random = new Random(20261224L);
    DecimalMath math = new DecimalMath();
    YieldSolver solver = new YieldSolver();
    for (int i = 0; i < SCHEDULES; i++) {
      int count = 1 + random.nextInt(3);
      List<BigDecimal> amounts = new ArrayList<>();
      List<BigDecimal> periods = new ArrayList<>();
      BigDecimal period = BigDecimal.ZERO;
      for (int k = 0; k < count; k++) {
        period = period.add(BigDecimal.valueOf(1 + random.nextInt(20), 3));
        periods.add(period);
        amounts.add(BigDecimal.valueOf(1 + random.nextInt(100_000), 2));
      }
      BigDecimal rate = BigDecimal.valueOf(random.nextInt(5301) - 400, 4);
      StreetPresentValue pv =
          new StreetPresentValue(math, StreetCompounding.MONTHLY, amounts, periods);
      BigDecimal price = pv.evaluate(rate).value();

      SolveOutcome outcome = solver.solve(pv, price, pv.guess(price));

      assertThat(outcome).as("schedule %d at %s", i, rate).isInstanceOf(Converged.class);
      assertThat(((Converged) outcome).rate().subtract(rate).abs())
          .as("schedule %d at %s over %s", i, rate, periods)
          .isLessThan(TOLERANCE);
    }
  }
}
