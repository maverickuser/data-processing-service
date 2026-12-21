package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.Converged;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Test case U-YLD-15, the XIRR and street yield parts: the cost of a figure for a 120-payment
 * monthly bond, counted through an instrumented {@link DecimalMath} instead of timed (LLD section
 * 24.6).
 */
class YieldCostTest {
  private static final int MAX_EVALUATIONS = 8;

  /** Counts the calls of each function. */
  private static final class CountingMath extends DecimalMath {
    int lns;
    int exps;
    int pows;

    void reset() {
      lns = 0;
      exps = 0;
      pows = 0;
    }

    @Override
    public BigDecimal ln(BigDecimal x) {
      lns++;
      return super.ln(x);
    }

    @Override
    public BigDecimal exp(BigDecimal x) {
      exps++;
      return super.exp(x);
    }

    @Override
    public BigDecimal pow(BigDecimal base, int exponent) {
      pows++;
      return super.pow(base, exponent);
    }
  }

  private final CountingMath math = new CountingMath();
  private final List<BigDecimal> amounts = new ArrayList<>();
  private final List<Integer> days = new ArrayList<>();

  private XirrPresentValue monthlyBond() {
    LocalDate settlement = LocalDate.of(2026, 10, 2);
    for (int month = 1; month <= 120; month++) {
      days.add(
          (int)
              ChronoUnit.DAYS.between(settlement, settlement.plusMonths(month).withDayOfMonth(15)));
      amounts.add(month == 120 ? new BigDecimal("101.00") : BigDecimal.ONE);
    }
    return new XirrPresentValue(math, amounts, days);
  }

  @Test
  void figureNeedsAtMostEightEvaluationsFromCashWeightedGuess() {
    XirrPresentValue pv = monthlyBond();
    int[] evaluations = {0};
    PresentValue counting =
        r -> {
          evaluations[0]++;
          return pv.evaluate(r);
        };
    BigDecimal price = new BigDecimal("93.40");

    SolveOutcome outcome = new YieldSolver().solve(counting, price, pv.guess(price));

    assertThat(outcome).isInstanceOf(Converged.class);
    assertThat(evaluations[0]).isLessThanOrEqualTo(MAX_EVALUATIONS);
    assertThat(math.lns).isEqualTo(evaluations[0]);
    assertThat(math.exps).isEqualTo(evaluations[0]);
  }

  @Test
  void oneEvaluationUsesOneLnOneExpAndOnePowerPerDistinctGap() {
    XirrPresentValue pv = monthlyBond();
    math.reset();

    BigDecimal value = pv.evaluate(new BigDecimal("0.12")).value();

    assertThat(math.lns).isEqualTo(1);
    assertThat(math.exps).isEqualTo(1);
    assertThat(math.pows).isEqualTo(distinctGaps());
    assertThat(distinctGaps()).isLessThanOrEqualTo(5);
    assertThat(value.precision()).isLessThanOrEqualTo(DecimalMath.SUM_CONTEXT.getPrecision());
  }

  /** A 120-coupon monthly bond whose first period is a share of a month, through the periods. */
  private StreetPresentValue monthlyStreetBond() {
    LocalDate settlement = LocalDate.of(2026, 10, 2);
    List<LocalDate> coupons = new ArrayList<>();
    List<YieldCashFlows.CashFlow> flows = new ArrayList<>();
    for (int month = 0; month <= 120; month++) {
      LocalDate due = LocalDate.of(2026, 10, 15).plusMonths(month);
      coupons.add(due);
      if (month > 0) {
        flows.add(
            new YieldCashFlows.CashFlow(
                due, month == 120 ? new BigDecimal("101.00") : BigDecimal.ONE));
      }
    }
    YieldCashFlows cashFlows = new YieldCashFlows(null, flows, coupons, false, BigDecimal.ZERO);
    Optional<StreetPeriods> periods =
        StreetPeriods.of(cashFlows, settlement, LocalDate.of(2026, 1, 15), coupons.getLast());
    return new StreetPresentValue(
        math,
        periods.orElseThrow().compounding(),
        flows.stream().map(YieldCashFlows.CashFlow::amount).toList(),
        periods.orElseThrow().periods());
  }

  @Test
  void streetYieldNeedsAtMostEightEvaluationsCountingTheTwoRangeEndChecks() {
    StreetPresentValue pv = monthlyStreetBond();
    int[] evaluations = {0};
    PresentValue counting =
        r -> {
          evaluations[0]++;
          return pv.evaluate(r);
        };
    BigDecimal price = new BigDecimal("93.40");
    math.reset();

    SolveOutcome outcome = new YieldSolver().solve(counting, price, pv.guess(price));

    assertThat(outcome).isInstanceOf(Converged.class);
    assertThat(evaluations[0]).isLessThanOrEqualTo(MAX_EVALUATIONS);
    // one ln per evaluation, one exp for the fractional first period, one power for the whole gaps,
    // plus the guess's own ln and exp
    assertThat(math.lns).isEqualTo(evaluations[0] + 1);
    assertThat(math.exps).isEqualTo(evaluations[0] + 1);
    assertThat(math.pows).isEqualTo(evaluations[0]);
  }

  private int distinctGaps() {
    HashSet<Integer> gaps = new HashSet<>();
    int previous = 0;
    for (int day : days) {
      gaps.add(day - previous);
      previous = day;
    }
    return gaps.size();
  }
}
