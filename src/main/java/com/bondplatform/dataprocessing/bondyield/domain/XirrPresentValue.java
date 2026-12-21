package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The present value of dated cash flows under annual compounding on Actual/365 Fixed, as Excel's
 * {@code XIRR} defines it (LLD section 24.5). With {@code q(r) = exp(-ln(1+r)/365)} the value is
 * the sum of {@code CF·q^d}. Discount factors are built incrementally from the gaps between
 * ascending days, one power per distinct gap (LLD section 24.6). Immutable.
 */
public final class XirrPresentValue implements PresentValue {
  private static final BigDecimal DAYS_PER_YEAR = BigDecimal.valueOf(365);

  private final DecimalMath math;
  private final List<BigDecimal> amounts;
  private final List<Integer> days;

  /**
   * Creates the function.
   *
   * @param math the logarithm and exponential
   * @param amounts each cash flow, 0 or more
   * @param days the days from settlement to each cash flow, ascending and at least 1, one per
   *     amount
   * @throws IllegalArgumentException when the lists differ in size, are empty, or the days do not
   *     ascend
   */
  public XirrPresentValue(DecimalMath math, List<BigDecimal> amounts, List<Integer> days) {
    if (amounts.isEmpty() || amounts.size() != days.size()) {
      throw new IllegalArgumentException("one day per amount, at least one");
    }
    int previous = 0;
    for (int day : days) {
      if (day <= previous) {
        throw new IllegalArgumentException("days must be at least 1 and ascending");
      }
      previous = day;
    }
    this.math = math;
    this.amounts = List.copyOf(amounts);
    this.days = List.copyOf(days);
  }

  @Override
  public Evaluation evaluate(BigDecimal rate) {
    BigDecimal onePlusRate = BigDecimal.ONE.add(rate);
    BigDecimal daily =
        math.exp(math.ln(onePlusRate).negate().divide(DAYS_PER_YEAR, DecimalMath.FUNCTION_CONTEXT));
    Map<Integer, BigDecimal> powers = new HashMap<>();
    BigDecimal factor = BigDecimal.ONE;
    BigDecimal sum = BigDecimal.ZERO;
    BigDecimal weighted = BigDecimal.ZERO;
    int previous = 0;
    for (int i = 0; i < days.size(); i++) {
      int day = days.get(i);
      BigDecimal gapFactor = powers.computeIfAbsent(day - previous, gap -> math.pow(daily, gap));
      factor = factor.multiply(gapFactor, DecimalMath.SUM_CONTEXT);
      BigDecimal discounted = amounts.get(i).multiply(factor, DecimalMath.SUM_CONTEXT);
      sum = sum.add(discounted, DecimalMath.SUM_CONTEXT);
      weighted =
          weighted.add(discounted.multiply(BigDecimal.valueOf(day)), DecimalMath.SUM_CONTEXT);
      previous = day;
    }
    BigDecimal slope =
        weighted.divide(DAYS_PER_YEAR.multiply(onePlusRate), DecimalMath.SUM_CONTEXT).negate();
    return new Evaluation(sum, slope);
  }

  /**
   * The cash-weighted starting rate of LLD section 24.6: {@code ((ΣCF - D) / D) / T}, with {@code
   * T} the cash-weighted life in years. The solver clamps it.
   *
   * @param dirtyPrice the price to match, above 0
   * @return the guess, or 0.05 when the cash flows total 0
   */
  public BigDecimal guess(BigDecimal dirtyPrice) {
    BigDecimal total = BigDecimal.ZERO;
    BigDecimal weighted = BigDecimal.ZERO;
    for (int i = 0; i < days.size(); i++) {
      total = total.add(amounts.get(i));
      weighted = weighted.add(amounts.get(i).multiply(BigDecimal.valueOf(days.get(i))));
    }
    if (total.signum() == 0) {
      return new BigDecimal("0.05");
    }
    BigDecimal lifeYears =
        weighted
            .divide(total, DecimalMath.SUM_CONTEXT)
            .divide(DAYS_PER_YEAR, DecimalMath.SUM_CONTEXT);
    return total
        .subtract(dirtyPrice)
        .divide(dirtyPrice, DecimalMath.SUM_CONTEXT)
        .divide(lifeYears, DecimalMath.SUM_CONTEXT);
  }
}
