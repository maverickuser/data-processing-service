package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The interest accrued at settlement (LLD section 24.4): the next coupon's amount times the days
 * elapsed over the days of its period, in calendar days. Pure.
 *
 * @param previous {@code L}: the latest coupon date before the next coupon, or the allotment date
 * @param next {@code N}: the first kept coupon date
 * @param amount {@code I}: the amount of the coupon due on {@code next}, or {@code null} when not
 *     stored
 */
record AccruedInterest(LocalDate previous, LocalDate next, @Nullable BigDecimal amount) {

  /**
   * Finds the coupon period around settlement.
   *
   * @param coupons the resolved coupon payments in date order ({@link ResolvedPayments#coupons})
   * @param kept the kept payments ({@link ResolvedPayments#keptAfter})
   * @param allotmentDate the start of the first period when no coupon date precedes it, or null
   * @return the period, or empty when no kept payment is a coupon, or the first kept one has no
   *     start: no earlier coupon date and no allotment date before it
   */
  static Optional<AccruedInterest> periodAround(
      List<StoredCashFlow> coupons, List<StoredCashFlow> kept, @Nullable LocalDate allotmentDate) {
    return coupons.stream()
        .filter(kept::contains)
        .findFirst()
        .flatMap(
            next -> {
              LocalDate nextDate = Objects.requireNonNull(next.dueDate());
              @Nullable LocalDate start =
                  coupons.stream()
                      .map(coupon -> Objects.requireNonNull(coupon.dueDate()))
                      .filter(date -> date.isBefore(nextDate))
                      .reduce((earlier, later) -> later)
                      .orElse(allotmentDate);
              return start == null || !start.isBefore(nextDate)
                  ? Optional.empty()
                  : Optional.of(new AccruedInterest(start, nextDate, next.amount()));
            });
  }

  /**
   * Returns the interest accrued on a settlement date: negative when the seller keeps the next
   * coupon and the period restarts from it (AC-7).
   *
   * @param settlement the settlement date
   * @return the accrued interest rounded half-even to paise
   * @throws IllegalStateException if the next coupon's amount is not stored
   */
  BigDecimal at(LocalDate settlement) {
    if (amount == null) {
      throw new IllegalStateException("The next coupon has no amount");
    }
    long elapsed = ChronoUnit.DAYS.between(previous, settlement);
    long period = ChronoUnit.DAYS.between(previous, next);
    return amount
        .multiply(BigDecimal.valueOf(elapsed))
        .divide(BigDecimal.valueOf(period), 2, RoundingMode.HALF_EVEN);
  }
}
