package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;

/**
 * What {@link YieldSolver} found: a rate, an answer outside the bracket, or no answer (LLD section
 * 24.6). None of them is a yield of 0.
 */
public sealed interface SolveOutcome {
  /** The side of the bracket on which the root lies. */
  enum Side {
    /** The root is below -99%. */
    BELOW,
    /** The root is above +1,000%. */
    ABOVE
  }

  /**
   * A root inside the bracket.
   *
   * @param rate the yield, rounded half-even to 12 decimal places
   */
  record Converged(BigDecimal rate) implements SolveOutcome {}

  /**
   * A root outside the bracket, so an extreme price and no value.
   *
   * @param side where the root lies
   */
  record OutOfRange(Side side) implements SolveOutcome {}

  /** The price is not positive or the iteration cap was reached. */
  record NotConverged() implements SolveOutcome {}
}
