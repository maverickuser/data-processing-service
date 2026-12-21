package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Builders of the stored cash flows, inputs and prices the yield tests share. */
final class YieldFixtures {

  /** The settlement date the cases are built around (a Friday trade settles on Monday). */
  static final LocalDate SETTLEMENT = LocalDate.parse("2026-10-02");

  /** The default recording time. */
  static final Instant RECORDED = Instant.parse("2026-01-01T00:00:00Z");

  private YieldFixtures() {}

  static LocalDate date(String iso) {
    return LocalDate.parse(iso);
  }

  /** A stored cash flow with no record date, recorded at {@link #RECORDED}. */
  static StoredCashFlow flow(String eventType, String due, @Nullable String amount) {
    return flow(eventType, due, null, amount, RECORDED);
  }

  static StoredCashFlow flow(
      String eventType,
      String due,
      @Nullable String recordDate,
      @Nullable String amount,
      Instant recordedAt) {
    return new StoredCashFlow(
        eventType,
        date(due),
        recordDate == null ? null : date(recordDate),
        amount == null ? null : new BigDecimal(amount),
        null,
        recordedAt);
  }

  static StoredCashFlow interest(String due, @Nullable String amount) {
    return flow("Interest", due, amount);
  }

  static StoredCashFlow full(String due, @Nullable String amount) {
    return flow("Full Redemption", due, amount);
  }

  static StoredCashFlow partial(String due, @Nullable String amount) {
    return flow("Partial Redemption", due, amount);
  }

  static YieldInputs inputs(
      @Nullable String allotment, @Nullable String redemption, StoredCashFlow... flows) {
    return new YieldInputs(
        List.of(flows),
        allotment == null ? null : date(allotment),
        redemption == null ? null : date(redemption));
  }

  static YieldPrices prices(@Nullable String closePrice, @Nullable String faceValue) {
    return new YieldPrices(
        Isin.of("INE000000001"),
        date("2026-10-01"),
        "BSE",
        closePrice == null ? null : new BigDecimal(closePrice),
        faceValue == null ? null : new BigDecimal(faceValue),
        null,
        null);
  }
}
