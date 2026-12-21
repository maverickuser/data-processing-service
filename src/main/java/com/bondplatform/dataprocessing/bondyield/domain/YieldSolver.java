package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.bondyield.domain.PresentValue.Evaluation;
import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.Converged;
import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.NotConverged;
import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.OutOfRange;
import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.Side;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Finds the yield at which a {@link PresentValue} equals a dirty price, by Newton's method kept
 * inside a shrinking bracket, falling back to bisection (LLD section 24.6). Stateless.
 */
public final class YieldSolver {
  /** The most iterations before the solver gives up. */
  static final int MAX_ITERATIONS = 200;

  private static final BigDecimal LOWER_BOUND = new BigDecimal("-0.99");
  private static final BigDecimal UPPER_BOUND = BigDecimal.TEN;
  private static final BigDecimal LOWER_GUESS = new BigDecimal("-0.5");
  private static final BigDecimal UPPER_GUESS = BigDecimal.ONE;
  private static final BigDecimal BRACKET_WIDTH = new BigDecimal("1E-14");
  private static final BigDecimal RELATIVE_TOLERANCE = new BigDecimal("1E-12");
  private static final BigDecimal TWO = BigDecimal.valueOf(2);
  private static final MathContext STEP = DecimalMath.FUNCTION_CONTEXT;
  private static final int STORED_SCALE = 12;

  /** Stands for the error before the first iteration, so any first error counts as progress. */
  private static final BigDecimal FIRST_ITERATION = BigDecimal.valueOf(Long.MAX_VALUE);

  /**
   * Solves {@code f(r) = dirtyPrice}.
   *
   * @param f the present value, falling as the rate rises
   * @param dirtyPrice the price to match, accrued interest included
   * @param guess the starting rate, clamped into -0.5 to 1
   * @return the converged rate, the side of the bracket (-99% to +1,000%) the root lies beyond, or
   *     not converged for a price of 0 or less or when the iteration cap is reached
   * @throws ArithmeticException when {@code f} cannot be evaluated; the caller treats the figure as
   *     not converged
   */
  public SolveOutcome solve(PresentValue f, BigDecimal dirtyPrice, BigDecimal guess) {
    if (dirtyPrice.signum() <= 0) {
      return new NotConverged();
    }
    if (valueUntilAbove(f, UPPER_BOUND, dirtyPrice).compareTo(dirtyPrice) > 0) {
      return new OutOfRange(Side.ABOVE);
    }
    if (valueUntilAbove(f, LOWER_BOUND, dirtyPrice).compareTo(dirtyPrice) < 0) {
      return new OutOfRange(Side.BELOW);
    }
    BigDecimal tolerance = dirtyPrice.multiply(RELATIVE_TOLERANCE);
    BigDecimal low = LOWER_BOUND;
    BigDecimal high = UPPER_BOUND;
    BigDecimal rate = guess.max(LOWER_GUESS).min(UPPER_GUESS);
    BigDecimal previousError = FIRST_ITERATION;
    for (int i = 0; i < MAX_ITERATIONS; i++) {
      Evaluation at = f.evaluate(rate);
      BigDecimal error = at.value().subtract(dirtyPrice);
      if (error.abs().compareTo(tolerance) <= 0
          && error.abs().compareTo(at.slope().abs().multiply(RELATIVE_TOLERANCE)) <= 0) {
        return converged(rate);
      }
      if (error.signum() > 0) {
        low = rate;
      } else {
        high = rate;
      }
      if (high.subtract(low).compareTo(BRACKET_WIDTH) < 0) {
        return converged(low.add(high).divide(TWO, STEP));
      }
      rate = nextRate(rate, error, at.slope(), previousError, low, high);
      previousError = error;
    }
    return new NotConverged();
  }

  /**
   * The value the bracket checks compare with the price: for the two present values of this
   * package, the exact value or a partial sum above {@code cap} that proves the value is above it
   * (they skip the slope and stop early); for any other function, the full value.
   */
  private static BigDecimal valueUntilAbove(PresentValue f, BigDecimal rate, BigDecimal cap) {
    if (f instanceof XirrPresentValue xirr) {
      return xirr.valueUntilAbove(rate, cap);
    }
    if (f instanceof StreetPresentValue street) {
      return street.valueUntilAbove(rate, cap);
    }
    return f.evaluate(rate).value();
  }

  /**
   * The Newton step when it lies strictly inside the bracket and progress is fast, else the
   * midpoint.
   */
  private static BigDecimal nextRate(
      BigDecimal rate,
      BigDecimal error,
      BigDecimal slope,
      BigDecimal previousError,
      BigDecimal low,
      BigDecimal high) {
    boolean fastEnough = error.abs().compareTo(previousError.abs().divide(TWO)) <= 0;
    if (slope.signum() != 0 && fastEnough) {
      BigDecimal newton = rate.subtract(error.divide(slope, STEP));
      if (newton.compareTo(low) > 0 && newton.compareTo(high) < 0) {
        return newton;
      }
    }
    return low.add(high).divide(TWO, STEP);
  }

  private static SolveOutcome converged(BigDecimal rate) {
    return new Converged(rate.setScale(STORED_SCALE, RoundingMode.HALF_EVEN));
  }
}
