package com.bondplatform.dataprocessing.screener.domain;

/** The sentence of each reason code when no rule of LLD section 29.2 applies. */
public final class NoYieldFallbacks {

  private NoYieldFallbacks() {}

  /**
   * Returns the fallback sentence of a reason.
   *
   * @param reason the reason code
   * @return the sentence
   */
  public static String of(YieldReason reason) {
    return switch (reason) {
      case NO_PRICE ->
          "There is no usable trade price for this bond, so no yield can be worked out.";
      case MATURED -> "This bond has no payment left for a new buyer to receive.";
      case NO_CASH_FLOWS ->
          "No payment schedule is on record for this bond, so a yield can't be worked out.";
      case MISSING_FUTURE_AMOUNTS ->
          "NSDL has not published all the future payment amounts, and we do not estimate them.";
      case INCONSISTENT_SCHEDULE ->
          "We could not work out a yield from NSDL's payment schedule for this bond and its "
              + "details, so no yield is shown.";
      case IRREGULAR_SCHEDULE ->
          "The payments are not at a regular interval, so this yield is not worked out.";
      case NOT_CONVERGED -> "No yield could be worked out from this price.";
      case OUT_OF_RANGE ->
          "The last traded price gives a yield outside the range we show, so it is not shown.";
      case TOO_CLOSE_TO_MATURITY ->
          "This bond matures within about 3 months of the last trade, so a small price difference "
              + "swings the yearly yield widely; no yield is shown.";
      case SCHEDULE_DIFFERS_FROM_TERMS ->
          "NSDL's payment schedule does not match this bond's terms, so no yield is shown.";
      case PRICE_BASIS_UNKNOWN ->
          "We cannot tell whether this price includes the interest built up since the last "
              + "payment. The two readings give very different yields, so we show neither.";
      case CALCULATION_ERROR ->
          "This yield could not be worked out because of an error on our side.";
      case NOT_YET_COMPUTED -> "The yield for the latest trade has not been worked out yet.";
    };
  }

  /**
   * An explainer that always gives the fallback.
   *
   * @param facts the bond's facts
   * @return the fallback sentence of their reason
   */
  public static String explain(NoYieldFacts facts) {
    return of(facts.reason());
  }
}
