package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** U-YLD-60: completeness of the stored terms (LLD section 28.1). */
class CouponTermsTest {

  private static final Map<String, String> COMPLETE =
      Map.of(
          "basis", " fixed interest ",
          "rate", "8.75%",
          "frequency", "Once a year",
          "dayCount", "ACTUAL/ACTUAL");

  @Test
  void parsesCompleteTerms() {
    CouponTerms terms = parse(Map.of(), null).orElseThrow();

    assertThat(terms.frequency()).isEqualTo(1);
    assertThat(terms.largestRate()).isEqualByComparingTo("8.75");
    assertThat(terms.singleRate()).isTrue();
    assertThat(terms.couponRateStored()).isFalse();
    assertThat(terms.perpetualOrStripped()).isFalse();
    assertThat(terms.premiumStored()).isFalse();
    assertThat(terms.redemptionTypeStored()).isFalse();
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "none",
      value = {
        "basis, none",
        "basis, Zero Interest",
        "rate, none",
        "rate, NA",
        "frequency, none",
        "frequency, On Maturity",
        "dayCount, none",
        "dayCount, 30/360",
        "type, Compounding",
        "reset, Yearly",
      })
  void isIncompleteOtherwise(String name, @Nullable String value) {
    Map<String, String> changes = new HashMap<>();
    changes.put(name, value);

    assertThat(parse(changes, null)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"stepUp, Yes", "stepDown, yes", "rate, (7.04/7.54)%"})
  void isNotSingleForStepOrSeveralRates(String name, String value) {
    assertThat(parse(Map.of(name, value), null).orElseThrow().singleRate()).isFalse();
  }

  @ParameterizedTest
  @CsvSource({"0.0875, true", "0.087500, true", "0.09, false"})
  void isNotSingleWhenTheStoredRateDiffers(BigDecimal stored, boolean single) {
    CouponTerms terms = parse(Map.of(), stored).orElseThrow();

    assertThat(terms.singleRate()).isEqualTo(single);
    assertThat(terms.couponRateStored()).isTrue();
  }

  @ParameterizedTest
  @CsvSource({
    "perpetual, Yes",
    "description, SERIES II STRPP D",
    "description, SERIES VI STRPPs F",
  })
  void flagsPerpetualAndStripped(String name, String value) {
    assertThat(parse(Map.of(name, value), null).orElseThrow().perpetualOrStripped()).isTrue();
  }

  @Test
  void carriesThePremiumAndRedemptionTypeFlags() {
    CouponTerms terms =
        parse(Map.of("premium", "at 10%", "redemptionType", "Bullet"), null).orElseThrow();

    assertThat(terms.premiumStored()).isTrue();
    assertThat(terms.redemptionTypeStored()).isTrue();
  }

  private static Optional<CouponTerms> parse(
      Map<String, String> changes, @Nullable BigDecimal couponRate) {
    Map<String, String> values = new HashMap<>(COMPLETE);
    values.putAll(changes);
    return CouponTerms.parse(
        new CouponTerms.Stored(
            values.get("basis"),
            values.get("rate"),
            values.get("reset"),
            values.get("frequency"),
            values.get("dayCount"),
            values.get("stepUp"),
            values.get("stepDown"),
            values.get("premium"),
            values.get("perpetual"),
            values.get("description"),
            values.get("type"),
            values.get("redemptionType"),
            new BigDecimal("1000")),
        couponRate);
  }
}
