package com.bondplatform.dataprocessing.bondyield.domain;

/**
 * Which pass of LLD section 24.3 is running (decision 0034). The second pass runs only for a day
 * the standard pass refused, so none of its rules can change a day that computes.
 */
enum ScheduleRules {
  STANDARD(14),
  SECOND(16);

  private final long redemptionToleranceDays;

  ScheduleRules(long redemptionToleranceDays) {
    this.redemptionToleranceDays = redemptionToleranceDays;
  }

  /** The days the final redemption's due date may differ from the redemption date. */
  long redemptionToleranceDays() {
    return redemptionToleranceDays;
  }
}
