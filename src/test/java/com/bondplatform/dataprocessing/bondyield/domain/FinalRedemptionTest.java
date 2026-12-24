package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.full;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.partial;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** U-YLD-27, D-1a part: the one shared final-redemption rule and its confirmation. */
class FinalRedemptionTest {

  private static final FinalRedemption PARTIAL_FINAL =
      new FinalRedemption(date("2029-03-19"), PaymentKind.PARTIAL_REDEMPTION);

  private static final BigDecimal FACE = new BigDecimal("1000");

  private static List<StoredCashFlow> threePartials(@Nullable String last) {
    return List.of(
        partial("2027-03-19", "333.33"),
        interest("2027-03-19", "30"),
        partial("2028-03-19", "333.33"),
        partial("2029-03-19", last));
  }

  @Test
  void latestFullRedemptionWinsOverLaterPartial() {
    assertThat(FinalRedemption.of(List.of(partial("2030-01-01", "10"), full("2029-01-01", "990"))))
        .contains(new FinalRedemption(date("2029-01-01"), PaymentKind.FULL_REDEMPTION));
  }

  @Test
  void latestPartialWithoutFullRedemption() {
    assertThat(
            FinalRedemption.of(
                List.of(
                    partial("2029-03-19", "500"),
                    partial("2028-03-19", "500"),
                    interest("2030-01-01", "5"))))
        .contains(PARTIAL_FINAL);
  }

  @Test
  void emptyWithNeither() {
    assertThat(FinalRedemption.of(List.of(interest("2029-01-01", "5")))).isEmpty();
    assertThat(FinalRedemption.of(List.of())).isEmpty();
  }

  @Test
  void paymentsDueOnOneDateAndNoFaceValueRead() {
    assertThat(
            FinalRedemption.of(
                List.of(
                    partial("2029-03-19", "1"),
                    partial("2029-03-19", null),
                    interest("2029-03-19", "5"))))
        .contains(PARTIAL_FINAL);
  }

  @Test
  void rejectsNonRedemptionKind() {
    assertThatThrownBy(() -> new FinalRedemption(date("2029-01-01"), PaymentKind.INTEREST))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void confirmsAtExactlyFaceMinusAndPlusTolerance() {
    // t = 0.03 for three kept partials
    assertThat(PARTIAL_FINAL.partialConfirmedBy(threePartials("333.31"), FACE, PARTIAL_FINAL))
        .isTrue();
    assertThat(PARTIAL_FINAL.partialConfirmedBy(threePartials("333.37"), FACE, PARTIAL_FINAL))
        .isTrue();
    assertThat(PARTIAL_FINAL.partialConfirmedBy(threePartials("333.34"), FACE, PARTIAL_FINAL))
        .isTrue();
  }

  @Test
  void onePaisaBeyondEitherBoundDoesNotConfirm() {
    assertThat(PARTIAL_FINAL.partialConfirmedBy(threePartials("333.30"), FACE, PARTIAL_FINAL))
        .isFalse();
    assertThat(PARTIAL_FINAL.partialConfirmedBy(threePartials("333.38"), FACE, PARTIAL_FINAL))
        .isFalse();
  }

  @Test
  void toleranceCountsKeptPartialsNotAllPayments() {
    // one kept partial: t = 0.01 although three payments are kept
    List<StoredCashFlow> kept =
        List.of(
            interest("2028-03-19", "30"),
            interest("2029-03-19", "30"),
            partial("2029-03-19", "999.98"));
    assertThat(PARTIAL_FINAL.partialConfirmedBy(kept, FACE, PARTIAL_FINAL)).isFalse();
    List<StoredCashFlow> within =
        List.of(interest("2029-03-19", "30"), partial("2029-03-19", "999.99"));
    assertThat(PARTIAL_FINAL.partialConfirmedBy(within, FACE, PARTIAL_FINAL)).isTrue();
  }

  @Test
  void missingKeptAmountDoesNotConfirm() {
    assertThat(PARTIAL_FINAL.partialConfirmedBy(threePartials(null), FACE, PARTIAL_FINAL))
        .isFalse();
  }

  @Test
  void faceNullOrZeroDoesNotConfirm() {
    assertThat(PARTIAL_FINAL.partialConfirmedBy(threePartials("333.34"), null, PARTIAL_FINAL))
        .isFalse();
    assertThat(
            PARTIAL_FINAL.partialConfirmedBy(
                threePartials("333.34"), BigDecimal.ZERO, PARTIAL_FINAL))
        .isFalse();
  }

  @Test
  void earlyReachDoesNotConfirm() {
    List<StoredCashFlow> kept =
        List.of(
            partial("2027-03-19", "500"), partial("2028-03-19", "500"), partial("2029-03-19", "0"));
    assertThat(PARTIAL_FINAL.partialConfirmedBy(kept, FACE, PARTIAL_FINAL)).isFalse();
  }

  @Test
  void neverReachingDoesNotConfirm() {
    List<StoredCashFlow> kept = List.of(partial("2029-03-19", "500"));
    assertThat(PARTIAL_FINAL.partialConfirmedBy(kept, FACE, PARTIAL_FINAL)).isFalse();
  }

  @Test
  void keptFullRedemptionDoesNotConfirm() {
    List<StoredCashFlow> kept = List.of(partial("2029-03-19", "1000"), full("2029-03-19", "0"));
    assertThat(PARTIAL_FINAL.partialConfirmedBy(kept, FACE, PARTIAL_FINAL)).isFalse();
  }

  @Test
  void differingStepOneFinalDoesNotConfirm() {
    FinalRedemption stale = new FinalRedemption(date("2029-03-25"), PaymentKind.PARTIAL_REDEMPTION);
    assertThat(PARTIAL_FINAL.partialConfirmedBy(threePartials("333.34"), FACE, stale)).isFalse();
    assertThat(PARTIAL_FINAL.partialConfirmedBy(threePartials("333.34"), FACE, null)).isFalse();
  }

  @Test
  void fullRedemptionFinalIsNeverConfirmed() {
    FinalRedemption fullFinal =
        new FinalRedemption(date("2029-03-19"), PaymentKind.FULL_REDEMPTION);
    assertThat(fullFinal.partialConfirmedBy(List.of(full("2029-03-19", "1000")), FACE, fullFinal))
        .isFalse();
  }
}
