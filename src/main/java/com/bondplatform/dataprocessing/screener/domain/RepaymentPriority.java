package com.bondplatform.dataprocessing.screener.domain;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * A row's repayment priority (LLD section 20.6). The constant names are the wire names of the
 * {@code seniority} filter and the {@code repaymentPriority} response field, declared in the order
 * of that allow-list (LLD section 20.7).
 */
public enum RepaymentPriority {
  /** The seniority starts with {@code Senior}. */
  SENIOR,
  /** The seniority starts with {@code Subordinat}, as in {@code Subordinate Tier 1}. */
  SUBORDINATED,
  /** Any other seniority, or none. */
  NOT_KNOWN;

  /**
   * Returns the repayment priority of a stored {@code seniority_repayment}.
   *
   * @param seniorityRepayment the value as stored, possibly {@code null}
   * @return {@link #SENIOR} when the value, trimmed, starts with {@code Senior} in any letter case,
   *     {@link #SUBORDINATED} when it starts with {@code Subordinat}; otherwise {@link #NOT_KNOWN}
   */
  public static RepaymentPriority forSeniorityRepayment(@Nullable String seniorityRepayment) {
    if (seniorityRepayment == null) {
      return NOT_KNOWN;
    }
    String seniority = seniorityRepayment.strip().toUpperCase(Locale.ROOT);
    if (seniority.startsWith("SENIOR")) {
      return SENIOR;
    }
    return seniority.startsWith("SUBORDINAT") ? SUBORDINATED : NOT_KNOWN;
  }
}
