package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Terms and payments for the schedule repair tests. */
final class ScheduleFixtures {

  static final BigDecimal FACE = new BigDecimal("1000");
  private static final Instant RECORDED = Instant.parse("2026-01-01T00:00:00Z");

  private ScheduleFixtures() {}

  static LocalDate date(String iso) {
    return LocalDate.parse(iso);
  }

  /** Complete single-rate terms with the redemptions file read. */
  static CouponTerms terms(int frequency, String rate) {
    return new CouponTerms(
        frequency, List.of(new BigDecimal(rate)), true, true, false, false, true, FACE);
  }

  /** Terms whose rate is not single, its stated rates ascending. */
  static CouponTerms notSingle(int frequency, String... rates) {
    return new CouponTerms(
        frequency,
        Arrays.stream(rates).map(BigDecimal::new).toList(),
        false,
        true,
        false,
        false,
        true,
        FACE);
  }

  static StoredCashFlow flow(
      String type, String due, @Nullable String record, @Nullable String amount) {
    return new StoredCashFlow(
        type,
        date(due),
        record == null ? null : date(record),
        amount == null ? null : new BigDecimal(amount),
        null,
        RECORDED);
  }

  /** An interest payment with a record date 15 days before it. */
  static StoredCashFlow interest(String due, String amount) {
    return flow("Interest", due, date(due).minusDays(15).toString(), amount);
  }

  static StoredCashFlow redemption(String due, @Nullable String amount) {
    return flow("Full Redemption", due, date(due).minusDays(15).toString(), amount);
  }

  static List<StoredCashFlow> payments(StoredCashFlow... flows) {
    return new ArrayList<>(List.of(flows));
  }

  static ScheduleOutcome check(CouponTerms terms, String settlement, StoredCashFlow... flows) {
    return ScheduleCheck.check(terms, FACE, payments(flows), date(settlement));
  }

  static ScheduleRepair repair(ScheduleOutcome outcome) {
    return ((ScheduleOutcome.Repaired) outcome).repair();
  }

  static ScheduleRepair.Mismatch mismatch(ScheduleOutcome outcome) {
    ScheduleRepair repair = ((ScheduleOutcome.Mismatched) outcome).repair();
    return java.util.Objects.requireNonNull(repair.mismatch());
  }
}
