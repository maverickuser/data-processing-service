package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Reads the one repayment of a bond's face value from its published interest (LLD section 30.2,
 * decision 0040): N1, every coupon is the rate on the full face value up to maturity; N2, the final
 * interest holds the face value and its coupon. No other principal is searched for, so anything the
 * published amounts do not prove is declined. Pure. Which bonds may be asked is {@link
 * RepaymentEligibility}.
 */
final class DerivedRepayment {

  private static final MathContext PRECISION = new MathContext(25, RoundingMode.HALF_EVEN);

  /** The tolerance of an amount published in whole rupees, and of one with paise. */
  private static final BigDecimal WHOLE_RUPEE_TOLERANCE = new BigDecimal("0.51");

  /** A smaller amount is paid in paise, so a whole one is not read as rounded. */
  private static final BigDecimal SMALLEST_ROUNDED_AMOUNT = BigDecimal.valueOf(50);

  private static final BigDecimal PAISA_TOLERANCE = new BigDecimal("0.02");

  /** A published principal this close to the face value is the face value. */
  private static final BigDecimal FACE_TOLERANCE = BigDecimal.ONE;

  /** The days the final date may differ from the redemption date. */
  private static final long REDEMPTION_WINDOW_DAYS = 16;

  /**
   * The furthest after the last interest a row with no coupon to prove its period may be dated;
   * further on, a final coupon could have been left out.
   */
  private static final long BLANK_ROW_SLACK_DAYS = 16;

  /**
   * The days the last interest may differ from the redemption date when no later coupon proves
   * where the schedule ends.
   */
  private static final long UNPROVEN_END_DAYS = 4;

  private static final BigDecimal COMMON_YEAR = BigDecimal.valueOf(365);

  private static final BigDecimal LEAP_YEAR = BigDecimal.valueOf(366);

  /** Which rule proved the repayment. */
  enum Code {
    PRINCIPAL_AT_MATURITY,
    PRINCIPAL_IN_INTEREST
  }

  /**
   * The derived repayment.
   *
   * @param dueDate the date the face value is repaid
   * @param code the rule that proved it
   * @param principal the face value
   * @param published the amount NSDL wrote on its repayment row, or {@code null}
   * @param finalCoupon the coupon that row holds when it is dated after the last interest, which is
   *     paid as interest on the date; otherwise {@code null}
   */
  record Repayment(
      LocalDate dueDate,
      Code code,
      BigDecimal principal,
      @Nullable BigDecimal published,
      @Nullable BigDecimal finalCoupon) {}

  /** One coupon date and its amount. */
  private record Coupon(LocalDate date, BigDecimal amount) {}

  private final BigDecimal face;

  /** A year's interest on the face value. */
  private final BigDecimal annualInterest;

  private final int frequency;

  private DerivedRepayment(BigDecimal face, CouponTerms terms) {
    this.face = face;
    this.annualInterest = face.multiply(terms.largestRate()).movePointLeft(2);
    this.frequency = terms.frequency();
  }

  /**
   * Derives the repayment of the face value.
   *
   * @param payments the resolved payments, past ones included
   * @param face the face value of one bond, above 0
   * @param terms the bond's complete single-rate terms
   * @param redemptionDate the stored redemption date
   * @param allotment the allotment date, or {@code null}
   * @param settlement the settlement date
   * @return the repayment, or empty when the published amounts do not prove it
   */
  static Optional<Repayment> derive(
      List<StoredCashFlow> payments,
      BigDecimal face,
      CouponTerms terms,
      LocalDate redemptionDate,
      @Nullable LocalDate allotment,
      LocalDate settlement) {
    return new DerivedRepayment(face, terms).run(payments, redemptionDate, allotment, settlement);
  }

  private Optional<Repayment> run(
      List<StoredCashFlow> payments,
      LocalDate redemptionDate,
      @Nullable LocalDate allotment,
      LocalDate settlement) {
    List<StoredCashFlow> interest = ofKind(payments, PaymentKind.INTEREST);
    List<Coupon> coupons = new ArrayList<>();
    @Nullable LocalDate start = allotment;
    for (StoredCashFlow flow : interest) {
      LocalDate due = Objects.requireNonNull(flow.dueDate());
      BigDecimal amount = flow.amount();
      if (!due.isAfter(settlement)) {
        start = due;
      } else if (amount == null || amount.signum() <= 0) {
        return Optional.empty();
      } else {
        coupons.add(new Coupon(due, amount));
      }
    }
    List<StoredCashFlow> rows = ofKind(payments, PaymentKind.FULL_REDEMPTION);
    // A redemption already due contradicts the payments still to come.
    boolean redeemed =
        rows.stream().anyMatch(flow -> !Objects.requireNonNull(flow.dueDate()).isAfter(settlement));
    if (redeemed || start == null || coupons.isEmpty() || rows.size() > 1) {
      return Optional.empty();
    }
    @Nullable StoredCashFlow row = rows.isEmpty() ? null : rows.getFirst();
    Coupon last = coupons.getLast();
    LocalDate finalDate = row == null ? last.date() : Objects.requireNonNull(row.dueDate());
    if (finalDate.isBefore(last.date())
        || Math.abs(ChronoUnit.DAYS.between(redemptionDate, finalDate)) > REDEMPTION_WINDOW_DAYS) {
      return Optional.empty();
    }
    @Nullable BigDecimal published = row == null ? null : row.amount();
    // A row after the last interest holds nothing or the final, broken period's coupon.
    boolean later = finalDate.isAfter(last.date());
    @Nullable BigDecimal finalCoupon = later ? published : null;
    if (finalCoupon == null && !endsNear(last.date(), finalDate, redemptionDate)) {
      return Optional.empty();
    }
    if (finalCoupon != null) {
      coupons.add(new Coupon(finalDate, finalCoupon));
    }
    // Only an interest on the final date holds principal.
    return judge(coupons, start, later ? null : finalDate)
        .filter(code -> later || published == null || agrees(published, last.amount(), code))
        .map(code -> new Repayment(finalDate, code, face, published, finalCoupon));
  }

  /**
   * Whether a schedule no later coupon proves ends near enough: its last interest at the redemption
   * date, and any blank row close after it.
   */
  private static boolean endsNear(
      LocalDate lastInterest, LocalDate finalDate, LocalDate redemptionDate) {
    return Math.abs(ChronoUnit.DAYS.between(redemptionDate, lastInterest)) <= UNPROVEN_END_DAYS
        && ChronoUnit.DAYS.between(lastInterest, finalDate) <= BLANK_ROW_SLACK_DAYS;
  }

  /** The rule every coupon fits, or empty when one does not fit or a period is missing. */
  private Optional<Code> judge(
      List<Coupon> coupons, LocalDate start, @Nullable LocalDate principalDate) {
    Code code = Code.PRINCIPAL_AT_MATURITY;
    LocalDate from = start;
    for (int index = 0; index < coupons.size(); index++) {
      Coupon coupon = coupons.get(index);
      long days = ChronoUnit.DAYS.between(from, coupon.date());
      if (days <= 0 || (index > 0 && days * frequency > 366L + 12L * frequency)) {
        return Optional.empty();
      }
      List<BigDecimal> fractions = fractions(from, coupon.date(), days);
      if (!fits(coupon.amount(), fractions)) {
        if (!coupon.date().equals(principalDate) || !holdsFace(coupon.amount(), fractions)) {
          return Optional.empty();
        }
        code = Code.PRINCIPAL_IN_INTEREST;
      }
      from = coupon.date();
    }
    return Optional.of(code);
  }

  /**
   * Whether a repayment row on the last interest date contradicts nothing: it holds the face value,
   * or, when the interest does not, the same coupon.
   */
  private boolean agrees(BigDecimal published, BigDecimal interest, Code code) {
    return published.subtract(face).abs().compareTo(FACE_TOLERANCE) <= 0
        || (code == Code.PRINCIPAL_AT_MATURITY && published.compareTo(interest) == 0);
  }

  /** The day fractions a period may be paid on. */
  private List<BigDecimal> fractions(LocalDate from, LocalDate to, long days) {
    List<BigDecimal> fractions = new ArrayList<>();
    fractions.add(divide(days, COMMON_YEAR));
    fractions.add(divide(days, LEAP_YEAR));
    fractions.add(splitYear(from, to));
    fractions.add(splitYear(from.plusDays(1), to.plusDays(1)));
    if (Math.abs(days * frequency - 365L) <= 5L * frequency) {
      fractions.add(divide(1, BigDecimal.valueOf(frequency)));
    }
    return fractions;
  }

  /** Actual/Actual over {@code (from, to]}: each day counts against its own year's length. */
  private static BigDecimal splitYear(LocalDate from, LocalDate to) {
    BigDecimal fraction = BigDecimal.ZERO;
    LocalDate counted = from;
    while (counted.isBefore(to)) {
      LocalDate next = counted.plusDays(1);
      LocalDate yearEnd = LocalDate.of(next.getYear(), 12, 31);
      LocalDate end = yearEnd.isBefore(to) ? yearEnd : to;
      fraction =
          fraction.add(
              divide(
                  ChronoUnit.DAYS.between(counted, end), BigDecimal.valueOf(next.lengthOfYear())),
              PRECISION);
      counted = end;
    }
    return fraction;
  }

  private static BigDecimal divide(long days, BigDecimal year) {
    return BigDecimal.valueOf(days).divide(year, PRECISION);
  }

  private boolean fits(BigDecimal amount, List<BigDecimal> fractions) {
    boolean rounded =
        amount.stripTrailingZeros().scale() <= 0 && amount.compareTo(SMALLEST_ROUNDED_AMOUNT) >= 0;
    BigDecimal tolerance = rounded ? WHOLE_RUPEE_TOLERANCE : PAISA_TOLERANCE;
    return fractions.stream().anyMatch(fraction -> within(amount, coupon(fraction), tolerance));
  }

  /** N2: the amount is the whole face value and the period's coupon. */
  private boolean holdsFace(BigDecimal amount, List<BigDecimal> fractions) {
    return fractions.stream()
        .anyMatch(fraction -> within(amount, face.add(coupon(fraction)), PAISA_TOLERANCE));
  }

  private BigDecimal coupon(BigDecimal fraction) {
    return annualInterest.multiply(fraction, PRECISION);
  }

  private static boolean within(BigDecimal amount, BigDecimal expected, BigDecimal tolerance) {
    return amount.subtract(expected).abs().compareTo(tolerance) <= 0;
  }

  private static List<StoredCashFlow> ofKind(List<StoredCashFlow> payments, PaymentKind kind) {
    return payments.stream()
        .filter(flow -> PaymentKind.of(flow.eventType()) == kind)
        .sorted(
            Comparator.comparing((StoredCashFlow flow) -> Objects.requireNonNull(flow.dueDate())))
        .toList();
  }
}
