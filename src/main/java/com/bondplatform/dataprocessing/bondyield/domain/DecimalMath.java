package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Natural logarithm, exponential and integer power on {@link BigDecimal} (LLD section 24.1),
 * without {@code float} or {@code double}. Results carry {@link #FUNCTION_CONTEXT} (25 significant
 * digits); inside, series run at {@value #WORKING_DIGITS} digits after range reduction. The methods
 * are overridable so a test can count evaluations (U-YLD-15). Instances hold no state.
 */
public class DecimalMath {
  /** The precision of {@code ln} and {@code exp} results: 25 significant digits. */
  public static final MathContext FUNCTION_CONTEXT = new MathContext(25, RoundingMode.HALF_EVEN);

  /** The precision of present-value sums: 20 significant digits (LLD section 24.6). */
  public static final MathContext SUM_CONTEXT = new MathContext(20, RoundingMode.HALF_EVEN);

  /** The largest magnitude of an {@code exp} argument; beyond it the call fails. */
  public static final int MAX_EXPONENT = 1000;

  static final int WORKING_DIGITS = 40;
  private static final MathContext WORKING =
      new MathContext(WORKING_DIGITS, RoundingMode.HALF_EVEN);
  private static final BigDecimal TWO = BigDecimal.valueOf(2);
  private static final BigDecimal TERM_LIMIT = new BigDecimal("1E-45");
  private static final BigDecimal LN_2 = seriesLn(TWO);
  private static final BigDecimal LOWER_MANTISSA = new BigDecimal("0.75");
  private static final BigDecimal UPPER_MANTISSA = new BigDecimal("1.5");

  /**
   * Returns the natural logarithm.
   *
   * @param x a value above 0
   * @return {@code ln x} to 25 significant digits
   * @throws ArithmeticException when {@code x} is 0 or negative
   */
  public BigDecimal ln(BigDecimal x) {
    if (x.signum() <= 0) {
      throw new ArithmeticException("ln of a value that is not positive");
    }
    BigDecimal mantissa = x;
    int halvings = 0;
    while (mantissa.compareTo(UPPER_MANTISSA) > 0) {
      mantissa = mantissa.divide(TWO, WORKING);
      halvings++;
    }
    while (mantissa.compareTo(LOWER_MANTISSA) < 0) {
      mantissa = mantissa.multiply(TWO, WORKING);
      halvings--;
    }
    BigDecimal result =
        seriesLn(mantissa).add(LN_2.multiply(BigDecimal.valueOf(halvings), WORKING));
    return result.round(FUNCTION_CONTEXT);
  }

  /**
   * Returns the exponential.
   *
   * @param x the exponent, at most {@value #MAX_EXPONENT} in magnitude
   * @return {@code e^x} to 25 significant digits
   * @throws ArithmeticException when {@code x} is beyond the bound
   */
  public BigDecimal exp(BigDecimal x) {
    if (x.abs().compareTo(BigDecimal.valueOf(MAX_EXPONENT)) > 0) {
      throw new ArithmeticException("exp argument out of range");
    }
    int doublings = x.divide(LN_2, WORKING).setScale(0, RoundingMode.HALF_EVEN).intValueExact();
    BigDecimal reduced = x.subtract(LN_2.multiply(BigDecimal.valueOf(doublings), WORKING), WORKING);
    BigDecimal term = BigDecimal.ONE;
    BigDecimal sum = BigDecimal.ONE;
    for (int n = 1; term.abs().compareTo(TERM_LIMIT) > 0; n++) {
      term = term.multiply(reduced, WORKING).divide(BigDecimal.valueOf(n), WORKING);
      sum = sum.add(term, WORKING);
    }
    BigDecimal scale = TWO.pow(Math.abs(doublings));
    BigDecimal scaled = doublings >= 0 ? sum.multiply(scale, WORKING) : sum.divide(scale, WORKING);
    return scaled.round(FUNCTION_CONTEXT);
  }

  /**
   * Returns a base raised to a whole, non-negative power.
   *
   * @param base the base
   * @param exponent the power, 0 or more
   * @return {@code base^exponent} to 25 significant digits
   */
  public BigDecimal pow(BigDecimal base, int exponent) {
    return base.pow(exponent, FUNCTION_CONTEXT);
  }

  /** Sums {@code 2·atanh((m-1)/(m+1))}, which is {@code ln m}, for {@code m} near 1. */
  private static BigDecimal seriesLn(BigDecimal m) {
    BigDecimal z = m.subtract(BigDecimal.ONE).divide(m.add(BigDecimal.ONE), WORKING);
    BigDecimal squared = z.multiply(z, WORKING);
    BigDecimal power = z;
    BigDecimal sum = z;
    for (int n = 3; power.abs().compareTo(TERM_LIMIT) > 0; n += 2) {
      power = power.multiply(squared, WORKING);
      sum = sum.add(power.divide(BigDecimal.valueOf(n), WORKING), WORKING);
    }
    return sum.multiply(TWO, WORKING);
  }
}
