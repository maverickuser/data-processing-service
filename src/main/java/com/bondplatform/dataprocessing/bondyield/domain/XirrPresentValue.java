package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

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
  private final BigDecimal[] amountArray;
  private final BigDecimal[] dayArray;
  private final int[] gapSlot;
  private final int[] slotGap;
  private final boolean nonNegative;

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
    this.amountArray = this.amounts.toArray(new BigDecimal[0]);
    this.dayArray = new BigDecimal[days.size()];
    this.gapSlot = new int[days.size()];
    Map<Integer, Integer> slots = new HashMap<>();
    List<Integer> distinct = new ArrayList<>();
    boolean noNegative = true;
    int before = 0;
    for (int i = 0; i < days.size(); i++) {
      int day = this.days.get(i);
      dayArray[i] = BigDecimal.valueOf(day);
      Integer slot = slots.get(day - before);
      if (slot == null) {
        slot = distinct.size();
        slots.put(day - before, slot);
        distinct.add(day - before);
      }
      gapSlot[i] = slot;
      noNegative &= amountArray[i].signum() >= 0;
      before = day;
    }
    this.slotGap = distinct.stream().mapToInt(Integer::intValue).toArray();
    this.nonNegative = noNegative;
  }

  @Override
  public Evaluation evaluate(BigDecimal rate) {
    return run(rate, true, null);
  }

  /**
   * The value for {@link YieldSolver}'s bracket checks only: the exact value, or a partial sum
   * above {@code cap} that proves the exact value is above it (the sum stops early when every
   * amount is non-negative). No slope is computed. Not part of the public contract.
   */
  BigDecimal valueUntilAbove(BigDecimal rate, BigDecimal cap) {
    return run(rate, false, nonNegative ? cap : null).value();
  }

  /**
   * One pass over the cash flows. Without the slope the weighted sum is skipped; with a cap the
   * pass stops once the partial sum exceeds it, which is a proof only while no amount is negative.
   * Neither shortcut changes a value the pass does compute.
   */
  private Evaluation run(BigDecimal rate, boolean withSlope, @Nullable BigDecimal cap) {
    BigDecimal onePlusRate = BigDecimal.ONE.add(rate);
    BigDecimal daily =
        math.exp(math.ln(onePlusRate).negate().divide(DAYS_PER_YEAR, DecimalMath.FUNCTION_CONTEXT));
    BigDecimal[] powers = new BigDecimal[slotGap.length];
    BigDecimal factor = BigDecimal.ONE;
    BigDecimal sum = BigDecimal.ZERO;
    BigDecimal weighted = BigDecimal.ZERO;
    for (int i = 0; i < amountArray.length; i++) {
      BigDecimal gapFactor = powers[gapSlot[i]];
      if (gapFactor == null) {
        gapFactor = math.pow(daily, slotGap[gapSlot[i]]);
        powers[gapSlot[i]] = gapFactor;
      }
      factor = factor.multiply(gapFactor, DecimalMath.SUM_CONTEXT);
      BigDecimal discounted = amountArray[i].multiply(factor, DecimalMath.SUM_CONTEXT);
      sum = sum.add(discounted, DecimalMath.SUM_CONTEXT);
      if (cap != null && sum.compareTo(cap) > 0) {
        return new Evaluation(sum, BigDecimal.ZERO);
      }
      if (withSlope) {
        weighted = weighted.add(discounted.multiply(dayArray[i]), DecimalMath.SUM_CONTEXT);
      }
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
