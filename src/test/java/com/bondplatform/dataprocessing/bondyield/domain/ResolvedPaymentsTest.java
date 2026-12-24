package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.full;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.partial;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** U-YLD-32, D-1a part: {@link ResolvedPayments#scaledBy} as one set. */
class ResolvedPaymentsTest {

  private static final IssueLevelScale K100 = new IssueLevelScale(new BigDecimal("100"));

  private static ResolvedPayments resolved() {
    return ResolvedPayments.of(
        List.of(
            partial("2025-06-30", "33333.33"),
            interest("2026-06-30", "10000"),
            interest("2026-12-30", null),
            interest("2027-06-30", "1001"),
            full("2027-06-30", "100000")));
  }

  @Test
  void holdsBothFinalRedemptions() {
    ResolvedPayments payments = resolved();
    FinalRedemption expected = new FinalRedemption(date("2027-06-30"), PaymentKind.FULL_REDEMPTION);
    assertThat(payments.finalRedemption()).isEqualTo(expected);
    assertThat(payments.exemptionFinalRedemption()).isEqualTo(expected);
    assertThat(ResolvedPayments.of(List.of(interest("2027-06-30", "5"))).finalRedemption())
        .isNull();
  }

  @Test
  void scalesEveryPaymentAsOneSet() {
    ResolvedPayments payments = resolved();
    ResolvedPayments scaled = payments.scaledBy(K100);
    assertThat(scaled.payments()).hasSameSizeAs(payments.payments());
    assertThat(scaled.tied()).isEqualTo(payments.tied());
    assertThat(scaled.finalRedemption()).isEqualTo(payments.finalRedemption());
    assertThat(scaled.exemptionFinalRedemption()).isEqualTo(payments.exemptionFinalRedemption());
    List<BigDecimal> amounts = scaled.payments().stream().map(StoredCashFlow::amount).toList();
    assertThat(amounts)
        .containsExactly(
            new BigDecimal("333.3333"),
            new BigDecimal("100.00"),
            null,
            new BigDecimal("10.01"),
            new BigDecimal("1000.00"));
    for (int i = 0; i < scaled.payments().size(); i++) {
      StoredCashFlow before = payments.payments().get(i);
      StoredCashFlow after = scaled.payments().get(i);
      assertThat(after.dueDate()).isEqualTo(before.dueDate());
      assertThat(after.eventType()).isEqualTo(before.eventType());
      assertThat(after.firstRecordedAt()).isEqualTo(before.firstRecordedAt());
    }
    assertThat(scaled.coupons()).hasSize(3);
  }

  @Test
  void pastRedemptionNotDivisibleScalesWithoutThrowing() {
    ResolvedPayments scaled =
        ResolvedPayments.of(
                List.of(partial("2025-06-30", "33333.34"), full("2027-06-30", "100000")))
            .scaledBy(new IssueLevelScale(new BigDecimal("7")));
    assertThat(scaled.payments().getFirst().amount())
        .isEqualTo(
            new BigDecimal("33333.34").divide(new BigDecimal("7"), IssueLevelScale.PRECISION));
    assertThat(Objects.requireNonNull(scaled.payments().getFirst().amount()).precision())
        .isEqualTo(25);
  }

  @Test
  void couponQuotientIsTwentyFiveDigitsHalfEven() {
    ResolvedPayments scaled =
        ResolvedPayments.of(List.of(interest("2026-06-30", "1000"), full("2027-06-30", "3000")))
            .scaledBy(new IssueLevelScale(new BigDecimal("6")));
    assertThat(scaled.payments().getFirst().amount())
        .isEqualTo(new BigDecimal("166.6666666666666666666667"));
    assertThat(scaled.payments().getLast().amount()).isEqualTo(new BigDecimal("500.00"));
  }
}
