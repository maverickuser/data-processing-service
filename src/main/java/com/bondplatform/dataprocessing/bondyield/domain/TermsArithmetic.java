package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Year;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * What a bond's terms give on one face value (LLD section 28.3): periods, coupons and the
 * tolerance. A coupon is compared as an exact fraction, so only a generated amount is rounded.
 * Pure.
 */
final class TermsArithmetic {

  /** A period or gap may differ from the terms' by this many days. */
  private static final BigDecimal SLACK_DAYS = BigDecimal.TEN;

  private static final BigDecimal DAYS_IN_MEAN_YEAR = new BigDecimal("365.25");

  /** 100 percent times 365 days. */
  private static final BigDecimal PERCENT_YEAR = BigDecimal.valueOf(36_500);

  private static final BigDecimal PERCENT_LEAP_YEAR = BigDecimal.valueOf(36_600);

  private static final BigDecimal TOLERANCE_DAYS = BigDecimal.valueOf(4);

  private final BigDecimal face;
  private final List<BigDecimal> rates;
  private final BigDecimal largestRate;
  private final int frequency;

  /** {@code L}: the days of a regular period. */
  private final BigDecimal period;

  TermsArithmetic(CouponTerms terms, BigDecimal face) {
    this.face = face;
    this.rates = terms.rates();
    this.largestRate = terms.largestRate();
    this.frequency = terms.frequency();
    this.period = DAYS_IN_MEAN_YEAR.divide(BigDecimal.valueOf(terms.frequency()));
  }

  /** Whether the days are within the slack of {@code k} regular periods. */
  boolean spans(long days, long k) {
    return BigDecimal.valueOf(days)
            .subtract(period.multiply(BigDecimal.valueOf(k)))
            .abs()
            .compareTo(SLACK_DAYS)
        <= 0;
  }

  /** Whether the days are more than the slack above a regular period. */
  boolean isLong(long days) {
    return BigDecimal.valueOf(days).compareTo(period.add(SLACK_DAYS)) > 0;
  }

  /** Whether the days are more than the slack below a regular period. */
  boolean isShort(long days) {
    return BigDecimal.valueOf(days).compareTo(period.subtract(SLACK_DAYS)) < 0;
  }

  /** The {@code k >= 2} regular periods the days span, or 0. */
  int gapPeriods(long days) {
    for (int k = 2;
        period.multiply(BigDecimal.valueOf(k)).compareTo(BigDecimal.valueOf(days + 10)) <= 0;
        k++) {
      if (spans(days, k)) {
        return k;
      }
    }
    return 0;
  }

  /** The {@code j}th regular coupon date after a period start. */
  LocalDate gridDate(LocalDate start, int j) {
    return start.plusMonths((long) j * (12 / frequency));
  }

  /** Whether a coupon is within the tolerance of a full coupon at any stated rate. */
  boolean nearFull(BigDecimal coupon) {
    return rates.stream().anyMatch(rate -> near(coupon, face.multiply(rate), fullDenominator()));
  }

  /** Whether a coupon is within the tolerance of the days' interest at any stated rate. */
  boolean proRata(BigDecimal coupon, long days) {
    return rates.stream()
        .anyMatch(
            rate -> {
              BigDecimal interest = face.multiply(rate).multiply(BigDecimal.valueOf(days));
              return near(coupon, interest, PERCENT_YEAR)
                  || near(coupon, interest, PERCENT_LEAP_YEAR);
            });
  }

  /** Whether a coupon is within the tolerance of the stub from a start date at any stated rate. */
  boolean nearStub(BigDecimal coupon, LocalDate start, LocalDate end) {
    return rates.stream().anyMatch(rate -> near(coupon, stub(rate, start, end), BigDecimal.ONE));
  }

  /** The full coupon of the largest stated rate, in paise. */
  BigDecimal full() {
    return face.multiply(largestRate).divide(fullDenominator(), 2, RoundingMode.HALF_EVEN);
  }

  /** The broken period's coupon at the largest rate from a start to an end date, in paise. */
  BigDecimal stub(LocalDate start, LocalDate end) {
    return stub(largestRate, start, end);
  }

  private BigDecimal stub(BigDecimal rate, LocalDate start, LocalDate end) {
    return face.multiply(rate)
        .multiply(BigDecimal.valueOf(ChronoUnit.DAYS.between(start, end)))
        .divide(holdsLeapDay(start) ? PERCENT_LEAP_YEAR : PERCENT_YEAR, 2, RoundingMode.HALF_EVEN);
  }

  /** Whether an amount is above a full coupon by more than the tolerance. */
  boolean aboveFull(BigDecimal amount) {
    BigDecimal denominator = fullDenominator();
    return beyondTolerance(
        amount.multiply(denominator).subtract(face.multiply(largestRate)), denominator);
  }

  /** Whether a full coupon is above an amount by more than the tolerance. */
  boolean belowFull(BigDecimal amount) {
    BigDecimal denominator = fullDenominator();
    return beyondTolerance(
        face.multiply(largestRate).subtract(amount.multiply(denominator)), denominator);
  }

  private BigDecimal fullDenominator() {
    return BigDecimal.valueOf(100L * frequency);
  }

  private boolean near(BigDecimal coupon, BigDecimal numerator, BigDecimal denominator) {
    return !beyondTolerance(coupon.multiply(denominator).subtract(numerator).abs(), denominator);
  }

  /**
   * Whether {@code difference / denominator} is above the larger of one rupee and four days'
   * interest at the largest rate, without dividing.
   */
  private boolean beyondTolerance(BigDecimal difference, BigDecimal denominator) {
    return difference.compareTo(denominator) > 0
        && difference
                .multiply(PERCENT_YEAR)
                .compareTo(
                    face.multiply(largestRate).multiply(TOLERANCE_DAYS).multiply(denominator))
            > 0;
  }

  /** Whether a 29 February lies after the start and within 12 months of it. */
  private static boolean holdsLeapDay(LocalDate start) {
    LocalDate end = start.plusYears(1);
    for (int year = start.getYear(); year <= end.getYear(); year++) {
      if (Year.isLeap(year)) {
        LocalDate leapDay = LocalDate.of(year, 2, 29);
        if (leapDay.isAfter(start) && !leapDay.isAfter(end)) {
          return true;
        }
      }
    }
    return false;
  }
}
