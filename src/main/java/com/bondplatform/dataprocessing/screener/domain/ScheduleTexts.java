package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** The texts of LLD sections 28.4 and 30.4, built from stored values; no amount is ever rounded. */
final class ScheduleTexts {

  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("d MMM uuuu", Locale.US);

  private ScheduleTexts() {}

  /** Words one added or corrected coupon. */
  static String of(ScheduleRepair.Adjustment adjustment, int frequency, LocalDate asOfDate) {
    String date = date(adjustment.dueDate());
    String coupon = rupees(adjustment.coupon());
    return switch (adjustment.code()) {
      case FINAL_COUPON_ADDED ->
          ("NSDL lists no interest for %s to %s. The bond's terms (%s%% a year) give %s for "
                  + "these %d days, so we added it.")
              .formatted(
                  date(Objects.requireNonNull(adjustment.periodStart())),
                  date,
                  adjustment.rate().stripTrailingZeros().toPlainString(),
                  coupon,
                  adjustment.days());
      case MISSING_COUPON_ADDED ->
          missing(adjustment.dueDate().isAfter(asOfDate), frequency, date, coupon);
      case FINAL_COUPON_PRORATED ->
          ("NSDL lists %s, a full period's interest, for only %d days. The terms give %s, "
                  + "which we use.")
              .formatted(rupees(adjustment.published()), adjustment.days(), coupon);
    };
  }

  /** Words why a schedule was refused. */
  static String of(ScheduleRepair.Mismatch mismatch, int frequency) {
    String date = date(mismatch.dueDate());
    return switch (mismatch.code()) {
      case COUPON_AMOUNT ->
          "NSDL's interest of %s on %s does not match the bond's terms. No yield is shown."
              .formatted(rupees(mismatch.published()), date);
      case PAYMENT_DATES ->
          "NSDL's payment dates near %s do not match the %s terms. No yield is shown."
              .formatted(date, word(frequency));
      case LONG_PERIOD ->
          ("Interest appears to be missing before %s, and the terms do not show what was "
                  + "paid. No yield is shown.")
              .formatted(date);
      case RATE_NOT_SINGLE ->
          ("NSDL's schedule does not fit the terms near %s, and the bond's rate depends on "
                  + "the investor or on events, so we cannot fill it. No yield is shown.")
              .formatted(date);
      case RATE_NOT_CONFIRMED ->
          ("NSDL's schedule is incomplete near %s, and its earlier payments do not confirm "
                  + "the stated rate. No yield is shown.")
              .formatted(date);
      case NO_RECORD_DATE ->
          ("NSDL's schedule is incomplete near %s, and nothing shows who would receive the "
                  + "missing interest. No yield is shown.")
              .formatted(date);
    };
  }

  /** Words how a derived repayment was worked out. */
  static String of(ScheduleRepair.Repayment repayment) {
    String date = date(repayment.dueDate());
    String face = rupees(repayment.principal());
    String rate = repayment.rate().stripTrailingZeros().toPlainString();
    return switch (repayment.code()) {
      case PRINCIPAL_AT_MATURITY ->
          // The interest may end before the repayment date, so no text says it runs up to it
          "%s Its interest is %s%% a year on the full %s, so we take %s as repaid on %s."
              .formatted(
                  repayment.listsRepayment()
                      ? "NSDL lists %s for the repayment of this bond."
                          .formatted(rupees(repayment.published()))
                      : "NSDL does not publish the repayment of this bond.",
                  rate,
                  face,
                  face,
                  date);
      case PRINCIPAL_IN_INTEREST ->
          ("NSDL lists the principal inside the last interest payment. The amount above %s%% a "
                  + "year on %s is exactly %s, which we show as repayment.")
              .formatted(rate, face, face);
    };
  }

  /** Words the payment row of a derived repayment. */
  static String rowOf(ScheduleRepair.Repayment repayment) {
    return switch (repayment.code()) {
      case PRINCIPAL_AT_MATURITY ->
          repayment.listsRepayment()
              ? "Repayment worked out from the interest; NSDL lists %s here, and we show %s."
                  .formatted(rupees(repayment.published()), rupees(repayment.principal()))
              : "Repayment worked out from the interest; NSDL publishes no principal here.";
      case PRINCIPAL_IN_INTEREST ->
          "%s of this payment is principal, not interest.".formatted(rupees(repayment.principal()));
    };
  }

  private static String missing(boolean ahead, int frequency, String date, String coupon) {
    if (ahead) {
      return ("NSDL's schedule skips the %s interest due around %s. "
              + "We added %s from the bond's terms.")
          .formatted(word(frequency), date, coupon);
    }
    return ("NSDL's schedule skips the interest due around %s. "
            + "We counted it when working out accrued interest.")
        .formatted(date);
  }

  private static String date(LocalDate date) {
    return DATE.format(date);
  }

  /** Rupees with at least two decimal places and every stored one. */
  private static String rupees(@Nullable BigDecimal amount) {
    BigDecimal exact = Objects.requireNonNull(amount).stripTrailingZeros();
    return "₹" + exact.setScale(Math.max(2, exact.scale())).toPlainString();
  }

  private static String word(int frequency) {
    return switch (frequency) {
      case 12 -> "monthly";
      case 4 -> "quarterly";
      case 2 -> "half-yearly";
      default -> "annual";
    };
  }
}
