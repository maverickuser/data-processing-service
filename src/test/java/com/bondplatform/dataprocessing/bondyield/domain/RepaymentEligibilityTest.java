package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.FACE;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.redemption;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** U-YLD-93: each exclusion of LLD section 30.1. */
class RepaymentEligibilityTest {

  private static final LocalDate SETTLEMENT = date("2026-12-01");
  private static final LocalDate REDEMPTION = date("2028-06-30");

  private static final List<StoredCashFlow> SCHEDULE =
      List.of(interest("2027-06-30", "95"), interest("2028-06-30", "95"));

  private static CouponTerms terms(
      boolean single,
      boolean rateStored,
      boolean perpetual,
      boolean premium,
      boolean typeStored,
      @Nullable BigDecimal original) {
    return new CouponTerms(
        1,
        List.of(new BigDecimal("9.5")),
        single,
        rateStored,
        perpetual,
        premium,
        typeStored,
        original);
  }

  private static final CouponTerms TERMS = ScheduleFixtures.terms(1, "9.5");

  private static boolean covers(
      @Nullable CouponTerms terms,
      @Nullable BigDecimal face,
      @Nullable LocalDate redemptionDate,
      List<StoredCashFlow> flows) {
    YieldInputs inputs =
        new YieldInputs(flows, date("2026-06-30"), redemptionDate, new BigDecimal("0.095"), terms);
    return RepaymentEligibility.covers(inputs, ResolvedPayments.of(flows), face, SETTLEMENT);
  }

  private static List<StoredCashFlow> with(StoredCashFlow... more) {
    List<StoredCashFlow> flows = new ArrayList<>(SCHEDULE);
    flows.addAll(List.of(more));
    return flows;
  }

  @Test
  void thePlainBondIsCovered() {
    assertThat(covers(TERMS, FACE, REDEMPTION, SCHEDULE)).isTrue();
    assertThat(covers(TERMS, FACE, REDEMPTION, with(redemption("2028-06-30", null)))).isTrue();
  }

  @ParameterizedTest
  @CsvSource({
    "false,true,false,false,true",
    "true,false,false,false,true",
    "true,true,true,false,true",
    "true,true,false,true,true",
    "true,true,false,false,false"
  })
  void theTermsExclude(
      boolean single, boolean rate, boolean perpetual, boolean premium, boolean type) {
    CouponTerms terms = terms(single, rate, perpetual, premium, type, FACE);

    assertThat(covers(terms, FACE, REDEMPTION, SCHEDULE)).isFalse();
  }

  @Test
  void theFaceValueAndTheDateExclude() {
    assertThat(covers(null, FACE, REDEMPTION, SCHEDULE)).isFalse();
    assertThat(covers(TERMS, null, REDEMPTION, SCHEDULE)).isFalse();
    assertThat(covers(TERMS, BigDecimal.ZERO, REDEMPTION, SCHEDULE)).isFalse();
    assertThat(covers(TERMS, new BigDecimal("900"), REDEMPTION, SCHEDULE)).isFalse();
    assertThat(covers(terms(true, true, false, false, true, null), FACE, REDEMPTION, SCHEDULE))
        .isFalse();
    assertThat(covers(TERMS, FACE, null, SCHEDULE)).isFalse();
    assertThat(covers(TERMS, FACE, date("2101-01-01"), SCHEDULE)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"Partial Redemption", "Call Option"})
  void thePartialRedemptionOrAnotherPaymentExcludes(String type) {
    assertThat(covers(TERMS, FACE, REDEMPTION, with(flow(type, "2027-09-30", null, "100"))))
        .isFalse();
  }

  @Test
  void thePaymentsExclude() {
    assertThat(
            covers(
                TERMS,
                FACE,
                REDEMPTION,
                with(redemption("2028-06-30", null), redemption("2029-06-30", null))))
        .isFalse();
    assertThat(covers(TERMS, FACE, REDEMPTION, with(interest("2028-07-05", "95"))))
        .as("a collapsed cluster after settlement")
        .isFalse();
    assertThat(covers(TERMS, FACE, REDEMPTION, List.of(redemption("2028-06-30", null)))).isFalse();
    assertThat(covers(TERMS, FACE, REDEMPTION, with(interest("2029-06-30", "0")))).isFalse();
    assertThat(covers(TERMS, FACE, REDEMPTION, with(flow("Interest", "2029-06-30", null, null))))
        .isFalse();
  }

  @Test
  void theAccrualStartIsNeeded() {
    YieldInputs noStart =
        new YieldInputs(SCHEDULE, null, REDEMPTION, new BigDecimal("0.095"), TERMS);
    YieldInputs pastCoupon =
        new YieldInputs(
            with(interest("2026-06-30", "95")), null, REDEMPTION, new BigDecimal("0.095"), TERMS);

    assertThat(
            RepaymentEligibility.covers(
                noStart, ResolvedPayments.of(noStart.cashFlows()), FACE, SETTLEMENT))
        .isFalse();
    assertThat(
            RepaymentEligibility.covers(
                pastCoupon, ResolvedPayments.of(pastCoupon.cashFlows()), FACE, SETTLEMENT))
        .isTrue();
  }

  /** The texts that leave no terms, or terms that exclude. */
  @ParameterizedTest
  @CsvSource(
      nullValues = "none",
      value = {
        "Variable,none,none,Full Redemption",
        "Fixed Interest,NA,none,Full Redemption",
        "Fixed Interest,none,Yes,Full Redemption",
        "Fixed Interest,none,none,none"
      })
  void storedTextsExclude(
      String basis,
      @Nullable String premium,
      @Nullable String stepUp,
      @Nullable String redemptionType) {
    CouponTerms terms =
        CouponTerms.parse(
                new CouponTerms.Stored(
                    basis,
                    "9.5",
                    null,
                    "Once a year",
                    "Actual/actual",
                    stepUp,
                    null,
                    premium,
                    null,
                    null,
                    "Simple",
                    redemptionType,
                    FACE),
                new BigDecimal("0.095"))
            .orElse(null);

    assertThat(covers(terms, FACE, REDEMPTION, SCHEDULE)).isFalse();
  }
}
