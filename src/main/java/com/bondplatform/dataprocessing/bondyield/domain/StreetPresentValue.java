package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The present value of cash flows under the street yield (LLD section 24.5): the sum of {@code
 * CF·(1+y/m)^(-t)} with {@code t} the ISMA periods of {@link StreetPeriods}. Discount factors are
 * built incrementally from the gaps between ascending periods: a whole gap costs one power, a
 * fractional gap one {@code exp}, each once per evaluation per distinct gap (LLD section 24.6).
 * Immutable.
 */
public final class StreetPresentValue implements PresentValue {
  private static final BigDecimal LOWER_GUESS = new BigDecimal("-0.5");
  private static final BigDecimal UPPER_GUESS = BigDecimal.ONE;

  private final DecimalMath math;
  private final BigDecimal perYear;
  private final List<BigDecimal> amounts;
  private final List<BigDecimal> periods;
  private final List<BigDecimal> gaps;

  /**
   * Creates the function.
   *
   * @param math the logarithm and exponential
   * @param compounding how many times a year the yield compounds
   * @param amounts each cash flow, 0 or more
   * @param periods the ISMA periods to each cash flow, positive and strictly ascending, one per
   *     amount
   * @throws IllegalArgumentException when the lists differ in size, are empty, or the periods are
   *     not positive and strictly ascending
   */
  public StreetPresentValue(
      DecimalMath math,
      StreetCompounding compounding,
      List<BigDecimal> amounts,
      List<BigDecimal> periods) {
    if (amounts.isEmpty() || amounts.size() != periods.size()) {
      throw new IllegalArgumentException("one period per amount, at least one");
    }
    BigDecimal previous = BigDecimal.ZERO;
    List<BigDecimal> steps = new ArrayList<>();
    for (BigDecimal period : periods) {
      if (period.compareTo(previous) <= 0) {
        throw new IllegalArgumentException("periods must be positive and ascending");
      }
      steps.add(period.subtract(previous).stripTrailingZeros());
      previous = period;
    }
    this.math = math;
    this.perYear = BigDecimal.valueOf(compounding.perYear());
    this.amounts = List.copyOf(amounts);
    this.periods = List.copyOf(periods);
    this.gaps = List.copyOf(steps);
  }

  @Override
  public Evaluation evaluate(BigDecimal rate) {
    BigDecimal base = BigDecimal.ONE.add(rate.divide(perYear, DecimalMath.FUNCTION_CONTEXT));
    BigDecimal logBase = math.ln(base);
    BigDecimal inverse = BigDecimal.ONE.divide(base, DecimalMath.FUNCTION_CONTEXT);
    Map<BigDecimal, BigDecimal> factors = new HashMap<>();
    BigDecimal factor = BigDecimal.ONE;
    BigDecimal sum = BigDecimal.ZERO;
    BigDecimal weighted = BigDecimal.ZERO;
    for (int i = 0; i < gaps.size(); i++) {
      BigDecimal gap = gaps.get(i);
      BigDecimal step = factors.computeIfAbsent(gap, g -> discount(g, inverse, logBase));
      factor = factor.multiply(step, DecimalMath.SUM_CONTEXT);
      BigDecimal discounted = amounts.get(i).multiply(factor, DecimalMath.SUM_CONTEXT);
      sum = sum.add(discounted, DecimalMath.SUM_CONTEXT);
      weighted = weighted.add(discounted.multiply(periods.get(i)), DecimalMath.SUM_CONTEXT);
    }
    BigDecimal slope = weighted.divide(perYear.multiply(base), DecimalMath.SUM_CONTEXT).negate();
    return new Evaluation(sum, slope);
  }

  /** {@code (1+y/m)^(-gap)}: a power for a whole gap, otherwise {@code exp(-gap·ln(1+y/m))}. */
  private BigDecimal discount(BigDecimal gap, BigDecimal inverse, BigDecimal logBase) {
    if (gap.scale() <= 0 && gap.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0) {
      return math.pow(inverse, gap.intValueExact());
    }
    return math.exp(gap.multiply(logBase, DecimalMath.FUNCTION_CONTEXT).negate());
  }

  /**
   * The cash-weighted starting yield of LLD section 24.6 for the street yield: with {@code T} the
   * cash-weighted life in years, {@code r₀ = ((ΣCF - D) / D) / T} is clamped into -0.5 to 1 and
   * becomes {@code m·((1+r₀)^(1/m) - 1)}.
   *
   * @param dirtyPrice the price to match, above 0
   * @return the guess, or 0.05 when the cash flows total 0
   */
  public BigDecimal guess(BigDecimal dirtyPrice) {
    BigDecimal total = BigDecimal.ZERO;
    BigDecimal weighted = BigDecimal.ZERO;
    for (int i = 0; i < periods.size(); i++) {
      total = total.add(amounts.get(i));
      weighted = weighted.add(amounts.get(i).multiply(periods.get(i)));
    }
    if (total.signum() == 0) {
      return new BigDecimal("0.05");
    }
    BigDecimal lifeYears =
        weighted.divide(total, DecimalMath.SUM_CONTEXT).divide(perYear, DecimalMath.SUM_CONTEXT);
    BigDecimal annual =
        total
            .subtract(dirtyPrice)
            .divide(dirtyPrice, DecimalMath.SUM_CONTEXT)
            .divide(lifeYears, DecimalMath.SUM_CONTEXT)
            .max(LOWER_GUESS)
            .min(UPPER_GUESS);
    BigDecimal root =
        math.exp(math.ln(BigDecimal.ONE.add(annual)).divide(perYear, DecimalMath.FUNCTION_CONTEXT));
    return root.subtract(BigDecimal.ONE).multiply(perYear);
  }
}
