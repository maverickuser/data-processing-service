package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test case U-YLD-01: {@code ln} and {@code exp} agree with 40-digit Python {@code decimal}
 * references from {@code golden.json} within 1e-24 (relative above 1), and {@code exp(ln x) = x}
 * within 1e-22.
 */
class DecimalMathTest {
  private static final BigDecimal TOLERANCE = new BigDecimal("1E-24");
  private static final BigDecimal ROUND_TRIP_TOLERANCE = new BigDecimal("1E-22");
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

  private final DecimalMath math = new DecimalMath();

  record Pair(BigDecimal x, BigDecimal y) {}

  private static List<Pair> golden(String section) throws IOException {
    try (InputStream in =
        Objects.requireNonNull(
            DecimalMathTest.class.getResourceAsStream("/fixtures/yield/golden.json"))) {
      JsonNode root = JsonMapper.builder().build().readTree(in);
      List<Pair> pairs = new ArrayList<>();
      for (JsonNode entry : root.get(section)) {
        pairs.add(
            new Pair(
                new BigDecimal(entry.get("x").asString()),
                new BigDecimal(entry.get("y").asString())));
      }
      return pairs;
    }
  }

  private static void assertWithin(BigDecimal actual, BigDecimal expected, BigDecimal tolerance) {
    BigDecimal allowed = tolerance.multiply(expected.abs().max(BigDecimal.ONE));
    assertThat(actual.subtract(expected).abs()).isLessThanOrEqualTo(allowed);
  }

  @Test
  void lnMatchesTheGoldenReferences() throws IOException {
    List<Pair> pairs = golden("ln");
    assertThat(pairs).hasSizeGreaterThan(200);
    for (Pair p : pairs) {
      assertWithin(math.ln(p.x()), p.y(), TOLERANCE);
    }
  }

  @Test
  void expMatchesTheGoldenReferences() throws IOException {
    List<Pair> pairs = golden("exp");
    assertThat(pairs).hasSizeGreaterThan(200);
    for (Pair p : pairs) {
      assertWithin(math.exp(p.x()), p.y(), TOLERANCE);
    }
  }

  @Test
  void expOfLnGivesBackTheValue() throws IOException {
    for (Pair p : golden("ln")) {
      BigDecimal back = math.exp(math.ln(p.x()));
      assertWithin(back, p.x(), ROUND_TRIP_TOLERANCE);
    }
  }

  @Test
  void lnOfLargeAndSmallValuesUsesRangeReduction() {
    assertWithin(
        math.ln(new BigDecimal("1E+30")),
        new BigDecimal("69.07755278982137052053974364"),
        ROUND_TRIP_TOLERANCE);
    assertThat(math.ln(BigDecimal.ONE).signum()).isZero();
  }

  @Test
  void resultsCarryTwentyFiveSignificantDigits() {
    assertThat(math.ln(BigDecimal.valueOf(3)).precision()).isEqualTo(25);
    assertThat(math.exp(BigDecimal.ONE).precision()).isEqualTo(25);
  }

  @Test
  void lnRefusesNonPositiveValues() {
    assertThatThrownBy(() -> math.ln(BigDecimal.ZERO)).isInstanceOf(ArithmeticException.class);
    assertThatThrownBy(() -> math.ln(BigDecimal.ONE.negate()))
        .isInstanceOf(ArithmeticException.class);
  }

  @Test
  void expRefusesAnArgumentBeyondTheBound() {
    assertThatThrownBy(() -> math.exp(BigDecimal.valueOf(1001)))
        .isInstanceOf(ArithmeticException.class);
    assertThatThrownBy(() -> math.exp(BigDecimal.valueOf(-1001)))
        .isInstanceOf(ArithmeticException.class);
    assertThat(math.exp(BigDecimal.valueOf(1000)).signum()).isEqualTo(1);
    assertThat(math.exp(BigDecimal.valueOf(-1000)).signum()).isEqualTo(1);
  }

  @Test
  void powRaisesToWholePowers() {
    assertThat(math.pow(new BigDecimal("1.1"), 2)).isEqualByComparingTo("1.21");
    assertThat(math.pow(new BigDecimal("1.1"), 0)).isEqualByComparingTo(BigDecimal.ONE);
    assertThat(math.pow(ONE_HUNDRED, 3)).isEqualByComparingTo("1000000");
  }

  @Test
  void goldenCoversTheExponentBoundsAndTheSolversLargestArguments() throws IOException {
    List<BigDecimal> xs = golden("exp").stream().map(Pair::x).toList();
    assertThat(xs)
        .anyMatch(x -> x.compareTo(BigDecimal.valueOf(1000)) == 0)
        .anyMatch(x -> x.compareTo(BigDecimal.valueOf(-1000)) == 0)
        .anyMatch(x -> x.compareTo(new BigDecimal("0.012617")) == 0);
  }
}
