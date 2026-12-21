package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test case U-SCR-22, decision 0016: the outstanding face value of one bond on the as-of date (LLD
 * section 20.12, AC-1 with owner answers G2-R2 and G2-OQ-1). The redemptions follow the fixture
 * {@code INE0O7U07046}: seven partial redemptions from 2026-07-02 and a full one due 2028-04-02.
 */
class OutstandingFaceValueTest {

  private static final Instant RECORDED = Instant.parse("2026-01-01T00:00:00Z");
  private static final BigDecimal ORIGINAL = new BigDecimal("10000.00");
  private static final BigDecimal LAST_TRADE = new BigDecimal("7500.0000");
  private static final LocalDate MARCH = LocalDate.parse("2026-03-01");
  private static final LocalDate APRIL = LocalDate.parse("2026-04-01");

  @Test
  void fixtureIsSevenThousandFiveHundredAfterItsSecondPartialRedemption() {
    FaceValueAtAsOf atAsOf = fixtureAsOf("2026-12-18");

    assertThat(OutstandingFaceValue.resolve(atAsOf, false, new BigDecimal("10000"), null))
        .isEqualTo(
            new OutstandingFaceValue(
                new BigDecimal("7500"), FaceValueBasis.PARTIAL_REDEMPTION, date("2026-10-02")));
  }

  @Test
  void maturedFixtureIsZeroAfterItsFullRedemption() {
    FaceValueAtAsOf atAsOf = fixtureAsOf("2028-04-03");

    assertThat(OutstandingFaceValue.resolve(atAsOf, true, new BigDecimal("10000"), LAST_TRADE))
        .isEqualTo(
            new OutstandingFaceValue(
                BigDecimal.ZERO, FaceValueBasis.FULL_REDEMPTION, date("2028-04-02")));
  }

  @Test
  void fixtureBeforeItsFirstPartialRedemptionIsItsOriginalFaceValueThoughSomeAreToCome() {
    FaceValueAtAsOf atAsOf = fixtureAsOf("2026-07-01");

    assertThat(OutstandingFaceValue.resolve(atAsOf, false, ORIGINAL, LAST_TRADE))
        .isEqualTo(new OutstandingFaceValue(ORIGINAL, FaceValueBasis.ORIGINAL_FACE_VALUE, null));
  }

  @Test
  void fullRedemptionDueOnTheAsOfDateOfRowNotYetMaturedFallsThrough() {
    FaceValueAtAsOf atAsOf = fixtureAsOf("2028-04-02");

    assertThat(atAsOf.fullRedemptionOn()).isEqualTo(date("2028-04-02"));
    assertThat(OutstandingFaceValue.resolve(atAsOf, false, ORIGINAL, LAST_TRADE))
        .isEqualTo(
            new OutstandingFaceValue(
                new BigDecimal("1250"), FaceValueBasis.PARTIAL_REDEMPTION, date("2028-01-02")));
  }

  @Test
  void twoPartialRedemptionsGiveTheLaterOne() {
    FaceValueAtAsOf atAsOf =
        FaceValueAtAsOf.NONE
            .after(PaymentKind.PARTIAL_REDEMPTION, MARCH, new BigDecimal("9000"))
            .after(PaymentKind.PARTIAL_REDEMPTION, APRIL, new BigDecimal("8000.50"));

    assertThat(OutstandingFaceValue.resolve(atAsOf, false, ORIGINAL, LAST_TRADE))
        .isEqualTo(
            new OutstandingFaceValue(
                new BigDecimal("8000.50"), FaceValueBasis.PARTIAL_REDEMPTION, APRIL));
  }

  @Test
  void maturedRowWithFullRedemptionAfterPartialOnesIsZero() {
    FaceValueAtAsOf atAsOf = new FaceValueAtAsOf(new BigDecimal("9000"), MARCH, APRIL);

    assertThat(OutstandingFaceValue.resolve(atAsOf, true, ORIGINAL, LAST_TRADE))
        .isEqualTo(
            new OutstandingFaceValue(BigDecimal.ZERO, FaceValueBasis.FULL_REDEMPTION, APRIL));
  }

  @Test
  void fullRedemptionOfRowNotMaturedFallsThroughToEachLaterRuleAndNeverZero() {
    FaceValueAtAsOf afterPartial = new FaceValueAtAsOf(new BigDecimal("9000"), MARCH, APRIL);
    FaceValueAtAsOf fullOnly = new FaceValueAtAsOf(null, null, APRIL);

    assertThat(OutstandingFaceValue.resolve(afterPartial, false, ORIGINAL, LAST_TRADE))
        .isEqualTo(
            new OutstandingFaceValue(
                new BigDecimal("9000"), FaceValueBasis.PARTIAL_REDEMPTION, MARCH));
    assertThat(OutstandingFaceValue.resolve(fullOnly, false, ORIGINAL, LAST_TRADE))
        .isEqualTo(new OutstandingFaceValue(ORIGINAL, FaceValueBasis.ORIGINAL_FACE_VALUE, null));
    assertThat(OutstandingFaceValue.resolve(fullOnly, false, null, LAST_TRADE))
        .isEqualTo(new OutstandingFaceValue(LAST_TRADE, FaceValueBasis.LAST_TRADE, null));
    assertThat(OutstandingFaceValue.resolve(fullOnly, false, null, null)).isNull();
  }

  @Test
  void partialRedemptionWithoutNewFaceValueSkipsTheOriginalForTheLastTradeOrNull() {
    FaceValueAtAsOf atAsOf = new FaceValueAtAsOf(null, MARCH, null);

    assertThat(OutstandingFaceValue.resolve(atAsOf, false, ORIGINAL, LAST_TRADE))
        .isEqualTo(new OutstandingFaceValue(LAST_TRADE, FaceValueBasis.LAST_TRADE, null));
    assertThat(OutstandingFaceValue.resolve(atAsOf, false, ORIGINAL, null)).isNull();
  }

  @Test
  void partialRedemptionWithNegativeNewFaceValueSkipsTheOriginalSoValueIsNeverNegative() {
    FaceValueAtAsOf atAsOf = new FaceValueAtAsOf(new BigDecimal("-0.01"), MARCH, null);

    assertThat(OutstandingFaceValue.resolve(atAsOf, false, ORIGINAL, LAST_TRADE))
        .isEqualTo(new OutstandingFaceValue(LAST_TRADE, FaceValueBasis.LAST_TRADE, null));
    assertThat(OutstandingFaceValue.resolve(atAsOf, true, ORIGINAL, null)).isNull();
  }

  @Test
  void partialRedemptionToZeroGivesZero() {
    FaceValueAtAsOf atAsOf = new FaceValueAtAsOf(new BigDecimal("0.00"), MARCH, null);

    assertThat(OutstandingFaceValue.resolve(atAsOf, false, ORIGINAL, LAST_TRADE))
        .isEqualTo(
            new OutstandingFaceValue(
                new BigDecimal("0.00"), FaceValueBasis.PARTIAL_REDEMPTION, MARCH));
  }

  @Test
  void noRedemptionGivesTheOriginalThenTheLastTradeThenNull() {
    assertThat(OutstandingFaceValue.resolve(FaceValueAtAsOf.NONE, false, ORIGINAL, LAST_TRADE))
        .isEqualTo(new OutstandingFaceValue(ORIGINAL, FaceValueBasis.ORIGINAL_FACE_VALUE, null));
    assertThat(OutstandingFaceValue.resolve(FaceValueAtAsOf.NONE, false, null, LAST_TRADE))
        .isEqualTo(new OutstandingFaceValue(LAST_TRADE, FaceValueBasis.LAST_TRADE, null));
    assertThat(OutstandingFaceValue.resolve(FaceValueAtAsOf.NONE, false, null, null)).isNull();
  }

  @Test
  void maturedRowWithoutFullRedemptionOnRecordIsNeverZero() {
    FaceValueAtAsOf partial = new FaceValueAtAsOf(new BigDecimal("2500"), MARCH, null);

    assertThat(OutstandingFaceValue.resolve(partial, true, ORIGINAL, LAST_TRADE))
        .isEqualTo(
            new OutstandingFaceValue(
                new BigDecimal("2500"), FaceValueBasis.PARTIAL_REDEMPTION, MARCH));
    assertThat(OutstandingFaceValue.resolve(FaceValueAtAsOf.NONE, true, ORIGINAL, LAST_TRADE))
        .isEqualTo(new OutstandingFaceValue(ORIGINAL, FaceValueBasis.ORIGINAL_FACE_VALUE, null));
    assertThat(OutstandingFaceValue.resolve(FaceValueAtAsOf.NONE, true, null, LAST_TRADE))
        .isEqualTo(new OutstandingFaceValue(LAST_TRADE, FaceValueBasis.LAST_TRADE, null));
  }

  @Test
  void valuesKeepTheirStoredScale() {
    OutstandingFaceValue original =
        OutstandingFaceValue.resolve(FaceValueAtAsOf.NONE, false, ORIGINAL, null);
    OutstandingFaceValue lastTrade =
        OutstandingFaceValue.resolve(FaceValueAtAsOf.NONE, false, null, LAST_TRADE);

    assertThat(Objects.requireNonNull(original).value().scale()).isEqualTo(2);
    assertThat(Objects.requireNonNull(lastTrade).value().scale()).isEqualTo(4);
  }

  /** The database refuses a negative stored face value; one is still never shown. */
  @Test
  void negativeOriginalOrLastTradeFaceValueGivesNoValue() {
    BigDecimal negative = new BigDecimal("-1");

    assertThat(OutstandingFaceValue.resolve(FaceValueAtAsOf.NONE, false, negative, negative))
        .isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"-1", "-0.0001"})
  void refusesNegativeValue(String value) {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> new OutstandingFaceValue(new BigDecimal(value), FaceValueBasis.LAST_TRADE, null));
  }

  /** The fixture's redemptions run through the scheduler up to an as-of date. */
  private static FaceValueAtAsOf fixtureAsOf(String asOfDate) {
    List<StoredCashFlow> flows =
        List.of(
            flow("Interest", "2026-06-02", "93.42", null),
            flow("Partial Redemption", "2026-07-02", "1340.41", "8750"),
            flow("Partial Redemption", "2026-10-02", "1329.11", "7500"),
            flow("Interest", "2026-11-02", "70.07", null),
            flow("Partial Redemption", "2027-01-02", "1320.07", "6250"),
            flow("Partial Redemption", "2027-04-02", "1308.39", "5000"),
            flow("Partial Redemption", "2027-07-02", "1295.21", "3750"),
            flow("Partial Redemption", "2027-10-02", "1283.9", "2500"),
            flow("Partial Redemption", "2028-01-02", "1273.36", "1250"),
            flow("Full Redemption", "2028-04-02", "1261.68", null));
    return CashFlowScheduler.schedule(flows, new BigDecimal("10000"), date(asOfDate), 1)
        .faceValueAtAsOf();
  }

  private static StoredCashFlow flow(
      String eventType, String dueDate, String amount, @Nullable String newFaceValue) {
    return new StoredCashFlow(
        eventType,
        date(dueDate),
        null,
        new BigDecimal(amount),
        newFaceValue == null ? null : new BigDecimal(newFaceValue),
        RECORDED);
  }

  private static LocalDate date(String text) {
    return LocalDate.parse(text);
  }
}
