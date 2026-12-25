package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.util.List;

/** What the schedule check of LLD section 28.3 says about one bond. */
public sealed interface ScheduleOutcome {

  /** The excess of the redemption over the face value is a premium, so nothing is judged. */
  record NotChecked() implements ScheduleOutcome {}

  /** Every judged payment fits the terms. */
  record Agrees() implements ScheduleOutcome {}

  /**
   * The terms prove the missing or wrong coupons.
   *
   * @param repair the adjustments
   * @param payments the resolved payments with the repair applied, in payment order
   */
  record Repaired(ScheduleRepair repair, List<StoredCashFlow> payments) implements ScheduleOutcome {
    /** Keeps an unmodifiable copy of the payments. */
    public Repaired {
      payments = List.copyOf(payments);
    }
  }

  /**
   * The schedule differs from the terms and nothing is repaired.
   *
   * @param repair the earliest mismatch
   */
  record Mismatched(ScheduleRepair repair) implements ScheduleOutcome {}
}
