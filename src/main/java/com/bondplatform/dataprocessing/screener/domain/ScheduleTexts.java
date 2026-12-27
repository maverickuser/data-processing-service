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
          ("NSDL lists the principal inside the last interest payment. Showing %s of it as "
                  + "repayment leaves interest at %s%% a year on %s, to within 2 paise.")
              .formatted(face, rate, face);
    };
  }

  /** Words why amounts NSDL lists for several bonds are shown for one. */
  static String of(ScheduleRepair.PerBond perBond) {
    String face = rupees(perBond.principal());
    String rate = perBond.rate().stripTrailingZeros().toPlainString();
    String units = perBond.units().stripTrailingZeros().toPlainString();
    return switch (perBond.code()) {
      case REDEMPTION_PER_BOND ->
          ("NSDL lists %s for the repayment, %s times the face value of %s. Its interest "
                  + "payments are within 5%% of %s%% a year on one bond of %s, so we show %s as "
                  + "the repayment of one bond.")
              .formatted(rupees(perBond.published()), units, face, rate, face, face);
      case AMOUNTS_PER_BOND ->
          ("NSDL lists this bond's amounts for %s bonds together: its repayments still to come "
                  + "are %s times the face value of %s, and the first interest payment still to "
                  + "come to a buyer is within 5%% of one regular payment at %s%% a year on that "
                  + "total. We show every amount divided by %s, to the nearest paisa.")
              .formatted(units, units, face, rate, units);
    };
  }

  /** Words one payment row shown for one bond; {@code listed} is NSDL's amount, if it has one. */
  static String rowOf(ScheduleRepair.PerBond perBond, @Nullable BigDecimal listed) {
    String units = perBond.units().stripTrailingZeros().toPlainString();
    String shown =
        perBond.code() == ScheduleRepair.PerBondCode.REDEMPTION_PER_BOND
            ? "the face value of one bond"
            : "the amount for one bond";
    return listed == null
        ? "NSDL's amounts are for %s bonds together; this row is for one bond.".formatted(units)
        : "NSDL lists %s for %s bonds together; we show %s."
            .formatted(rupees(listed), units, shown);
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
