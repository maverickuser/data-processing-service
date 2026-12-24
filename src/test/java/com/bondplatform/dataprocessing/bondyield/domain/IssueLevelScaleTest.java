package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.full;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.partial;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** U-YLD-32, D-1a part: the proofs of an issue-level schedule. */
class IssueLevelScaleTest {

  private static final BigDecimal FACE = new BigDecimal("1000");
  private static final BigDecimal RATE = new BigDecimal("0.10");

  /** Returns a schedule with k = 100: redemption 100,000, yearly coupon expected 10,000. */
  private static List<StoredCashFlow> issue(String coupon, String redemption) {
    return List.of(interest("2027-06-30", coupon), full("2027-06-30", redemption));
  }

  private static BigDecimal factor(String value) {
    return new BigDecimal(value);
  }

  @Test
  void provenScheduleScales() {
    assertThat(
            IssueLevelScale.of(
                issue("10000", "100000"), FACE, RATE, InterestFrequency.YEARLY, false))
        .map(IssueLevelScale::factor)
        .contains(factor("1E+2"));
  }

  @Test
  void couponAtExactlyFivePercentScalesOnePaisaBeyondDoesNot() {
    // expected 10,000; bound 500
    for (String coupon : List.of("10500", "9500")) {
      assertThat(
              IssueLevelScale.of(
                  issue(coupon, "100000"), FACE, RATE, InterestFrequency.YEARLY, false))
          .isPresent();
    }
    for (String coupon : List.of("10500.01", "9499.99")) {
      assertThat(
              IssueLevelScale.of(
                  issue(coupon, "100000"), FACE, RATE, InterestFrequency.YEARLY, false))
          .isEmpty();
    }
  }

  @Test
  void frequencyMultipliesTheCoupon() {
    assertThat(
            IssueLevelScale.of(
                issue("5000", "100000"), FACE, RATE, InterestFrequency.HALF_YEARLY, false))
        .isPresent();
    assertThat(
            IssueLevelScale.of(
                issue("2500", "100000"), FACE, RATE, InterestFrequency.QUARTERLY, false))
        .isPresent();
    assertThat(
            IssueLevelScale.of(
                issue("833", "100000"), FACE, RATE, InterestFrequency.MONTHLY, false))
        .isPresent();
  }

  @Test
  void factorOfFiveOrLessIsNotScaled() {
    assertThat(
            IssueLevelScale.of(issue("500", "5000"), FACE, RATE, InterestFrequency.YEARLY, false))
        .isEmpty();
    assertThat(
            IssueLevelScale.of(issue("200", "2000"), FACE, RATE, InterestFrequency.YEARLY, false))
        .isEmpty();
    assertThat(
            IssueLevelScale.of(issue("600", "6000"), FACE, RATE, InterestFrequency.YEARLY, false))
        .isPresent();
  }

  @Test
  void nonWholeFactorReturnsEmptyWithoutThrowing() {
    // INE526R07017: R 19,047,620 on face 26,190.49
    List<StoredCashFlow> kept =
        List.of(interest("2027-06-30", "1904762"), full("2027-06-30", "19047620"));
    assertThat(
            IssueLevelScale.of(
                kept, new BigDecimal("26190.49"), RATE, InterestFrequency.YEARLY, false))
        .isEmpty();
  }

  @Test
  void redemptionInexactByOnePaisaIsNotScaled() {
    // k = 100; 50,000.01 + 49,999.99 = 100,000 but neither is divisible by 100 in paise
    List<StoredCashFlow> kept =
        List.of(
            interest("2027-06-30", "10000"),
            partial("2027-06-30", "50000.01"),
            full("2028-06-30", "49999.99"));
    assertThat(IssueLevelScale.of(kept, FACE, RATE, InterestFrequency.YEARLY, false)).isEmpty();
    List<StoredCashFlow> subPaisa =
        List.of(
            interest("2027-06-30", "10000"),
            partial("2027-06-30", "50000.005"),
            full("2028-06-30", "49999.995"));
    assertThat(IssueLevelScale.of(subPaisa, FACE, RATE, InterestFrequency.YEARLY, false)).isEmpty();
  }

  @Test
  void noOrZeroCouponRateIsNotScaled() {
    assertThat(
            IssueLevelScale.of(
                issue("10000", "100000"), FACE, null, InterestFrequency.YEARLY, false))
        .isEmpty();
    assertThat(
            IssueLevelScale.of(
                issue("10000", "100000"), FACE, BigDecimal.ZERO, InterestFrequency.YEARLY, false))
        .isEmpty();
  }

  @Test
  void irregularFrequencyIsNotScaled() {
    for (InterestFrequency frequency :
        new InterestFrequency[] {InterestFrequency.AT_MATURITY, InterestFrequency.OTHER, null}) {
      assertThat(IssueLevelScale.of(issue("10000", "100000"), FACE, RATE, frequency, false))
          .isEmpty();
    }
  }

  @Test
  void zeroCouponOrCumulativeIsNotScaled() {
    assertThat(
            IssueLevelScale.of(
                List.of(full("2027-06-30", "100000")), FACE, RATE, InterestFrequency.YEARLY, false))
        .isEmpty();
    assertThat(
            IssueLevelScale.of(
                List.of(interest("2027-06-30", "0"), full("2027-06-30", "100000")),
                FACE,
                RATE,
                InterestFrequency.YEARLY,
                false))
        .isEmpty();
    assertThat(
            IssueLevelScale.of(
                issue("10000", "100000"), FACE, RATE, InterestFrequency.YEARLY, true))
        .isEmpty();
  }

  @Test
  void missingRedemptionAmountOrFaceIsNotScaled() {
    List<StoredCashFlow> kept =
        List.of(
            interest("2027-06-30", "10000"),
            partial("2027-06-30", null),
            full("2028-06-30", "100000"));
    assertThat(IssueLevelScale.of(kept, FACE, RATE, InterestFrequency.YEARLY, false)).isEmpty();
    assertThat(
            IssueLevelScale.of(
                issue("10000", "100000"), null, RATE, InterestFrequency.YEARLY, false))
        .isEmpty();
    assertThat(
            IssueLevelScale.of(
                issue("10000", "100000"), BigDecimal.ZERO, RATE, InterestFrequency.YEARLY, false))
        .isEmpty();
  }

  @Test
  void partialOnlyScheduleIsNotScaled() {
    List<StoredCashFlow> kept =
        List.of(
            interest("2027-06-30", "10000"),
            partial("2027-06-30", "50000"),
            partial("2028-06-30", "50000"));
    assertThat(IssueLevelScale.of(kept, FACE, RATE, InterestFrequency.YEARLY, false)).isEmpty();
  }

  @Test
  void firstCouponWithAnAmountIsChecked() {
    List<StoredCashFlow> kept =
        List.of(
            interest("2026-12-30", null),
            interest("2027-06-30", "10000"),
            interest("2028-06-30", "1"),
            full("2028-06-30", "100000"));
    assertThat(IssueLevelScale.of(kept, FACE, RATE, InterestFrequency.YEARLY, false)).isPresent();
  }

  @Test
  void applyIsExactWhenDivisibleAndTwentyFiveDigitsOtherwise() {
    IssueLevelScale scale = new IssueLevelScale(new BigDecimal("3000"));
    assertThat(scale.apply(new BigDecimal("3000000"))).isEqualByComparingTo("1000");
    assertThat(scale.apply(new BigDecimal("30"))).isEqualTo(new BigDecimal("0.01"));
    assertThat(scale.apply(new BigDecimal("1000")))
        .isEqualTo(new BigDecimal("0.3333333333333333333333333"));
    assertThat(scale.apply(null)).isNull();
  }

  @Test
  void rejectsFactorNotWholeAboveFive() {
    assertThatThrownBy(() -> new IssueLevelScale(new BigDecimal("5")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new IssueLevelScale(new BigDecimal("6.5")))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
