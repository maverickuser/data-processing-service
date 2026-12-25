package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.NavigableSet;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * A bond's complete coupon terms, parsed from the stored NSDL texts (LLD section 28.1). Incomplete
 * terms have no value of this type.
 *
 * @param frequency the payments a year: 1, 2, 4 or 12
 * @param rates the rates the text states, in percent, ascending; never empty
 * @param singleRate whether the bond has one rate: one stated number, no step-up or step-down, and
 *     no different stored coupon rate
 * @param couponRateStored whether {@code coupon_rate_value} is stored; without it nothing is
 *     repaired
 * @param perpetualOrStripped whether the bond is flagged perpetual or described as a STRPP
 * @param premiumStored whether a redemption premium text is stored
 * @param redemptionTypeStored whether {@code redemption_type} is stored, so the redemptions file
 *     was read
 * @param originalFaceValue the security's {@code original_face_value}, or {@code null}
 */
public record CouponTerms(
    int frequency,
    List<BigDecimal> rates,
    boolean singleRate,
    boolean couponRateStored,
    boolean perpetualOrStripped,
    boolean premiumStored,
    boolean redemptionTypeStored,
    @Nullable BigDecimal originalFaceValue) {

  private static final Pattern STRIPPED =
      Pattern.compile("\\bSTRPPS?\\b", Pattern.CASE_INSENSITIVE);

  /**
   * The terms as stored on {@code securities}; each is {@code null} when not stored.
   *
   * @param couponBasis {@code coupon_basis}
   * @param rateText {@code coupon_rate_text}
   * @param resetText {@code coupon_reset_text}
   * @param frequencyText {@code interest_frequency_text}
   * @param dayCount {@code day_count_convention}
   * @param stepUp {@code step_up_available}
   * @param stepDown {@code step_down_available}
   * @param redemptionPremium {@code redemption_premium}
   * @param perpetual {@code perpetual_in_nature}
   * @param description {@code instrument_description}
   * @param couponType {@code coupon_type}
   * @param redemptionType {@code redemption_type}
   * @param originalFaceValue {@code original_face_value}
   */
  public record Stored(
      @Nullable String couponBasis,
      @Nullable String rateText,
      @Nullable String resetText,
      @Nullable String frequencyText,
      @Nullable String dayCount,
      @Nullable String stepUp,
      @Nullable String stepDown,
      @Nullable String redemptionPremium,
      @Nullable String perpetual,
      @Nullable String description,
      @Nullable String couponType,
      @Nullable String redemptionType,
      @Nullable BigDecimal originalFaceValue) {}

  /** Keeps an unmodifiable copy of the rates. */
  public CouponTerms {
    rates = List.copyOf(rates);
  }

  /**
   * Parses the stored terms: complete with a {@code Fixed Interest} basis, a type that is not
   * {@code Compounding}, a readable frequency and rate, an {@code Actual/actual} day count and no
   * reset text.
   *
   * @param stored the stored texts
   * @param couponRate the stored {@code coupon_rate_value} as a decimal ({@code 0.0945} for 9.45
   *     percent), or {@code null}
   * @return the terms, or empty when incomplete
   */
  public static Optional<CouponTerms> parse(Stored stored, @Nullable BigDecimal couponRate) {
    if (!is(stored.couponBasis(), "Fixed Interest")
        || is(stored.couponType(), "Compounding")
        || !is(stored.dayCount(), "Actual/actual")
        || stored.resetText() != null
        || stored.frequencyText() == null
        || stored.rateText() == null) {
      return Optional.empty();
    }
    OptionalInt frequency = TermTexts.frequency(stored.frequencyText());
    NavigableSet<BigDecimal> rates = TermTexts.rates(stored.rateText());
    if (frequency.isEmpty() || rates.isEmpty()) {
      return Optional.empty();
    }
    boolean single =
        rates.size() == 1
            && !is(stored.stepUp(), "Yes")
            && !is(stored.stepDown(), "Yes")
            && (couponRate == null || couponRate.movePointRight(2).compareTo(rates.first()) == 0);
    String description = stored.description();
    return Optional.of(
        new CouponTerms(
            frequency.getAsInt(),
            List.copyOf(rates),
            single,
            couponRate != null,
            is(stored.perpetual(), "Yes")
                || (description != null && STRIPPED.matcher(description).find()),
            stored.redemptionPremium() != null,
            stored.redemptionType() != null,
            stored.originalFaceValue()));
  }

  /**
   * Returns the largest stated rate, which is the rate of a single-rate bond.
   *
   * @return the rate in percent
   */
  public BigDecimal largestRate() {
    return rates.getLast();
  }

  private static boolean is(@Nullable String text, String expected) {
    return text != null
        && text.strip().toUpperCase(Locale.ROOT).equals(expected.toUpperCase(Locale.ROOT));
  }
}
