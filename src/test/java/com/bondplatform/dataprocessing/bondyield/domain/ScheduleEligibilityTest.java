package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.FACE;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.redemption;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.terms;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Which bonds are checked (LLD section 28.2), one case per condition. */
class ScheduleEligibilityTest {

  private static final LocalDate SETTLEMENT = date("2026-12-28");
  private static final CouponTerms TERMS = terms(1, "8");

  private static final List<StoredCashFlow> FLOWS =
      List.of(interest("2027-03-01", "80"), redemption("2028-03-01", "1000"));

  @Test
  void coversPlainBond() {
    assertThat(covers(FLOWS, TERMS, built(null, false, false, false), FACE)).isTrue();
  }

  @ParameterizedTest
  @CsvSource({"true, false, false", "false, true, false", "false, false, true"})
  void leavesCumulativeScaledAndPartialAsFinalBonds(
      boolean cumulative, boolean scaled, boolean partialAsFinal) {
    assertThat(covers(FLOWS, TERMS, built(null, cumulative, scaled, partialAsFinal), FACE))
        .isFalse();
  }

  @Test
  void leavesBondWithAnExistingReason() {
    assertThat(
            covers(
                FLOWS, TERMS, built(YieldReason.INCONSISTENT_SCHEDULE, false, false, false), FACE))
        .isFalse();
  }

  @ParameterizedTest
  @CsvSource({"true, false, 1000", "false, true, 1000", "false, false, 100000"})
  void leavesPerpetualPremiumAndOtherFaceTerms(boolean perpetual, boolean premium, String face) {
    CouponTerms terms =
        new CouponTerms(
            1, List.of(BigDecimal.TEN), true, true, perpetual, premium, true, new BigDecimal(face));

    assertThat(covers(FLOWS, terms, built(null, false, false, false), FACE)).isFalse();
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "none",
      value = {"none, 1000", "1000, none", "0, 1000"})
  void needsFaceValueEqualToTheOriginalOne(String face, String original) {
    CouponTerms terms =
        new CouponTerms(
            1,
            List.of(BigDecimal.TEN),
            true,
            true,
            false,
            false,
            true,
            original == null ? null : new BigDecimal(original));

    assertThat(
            covers(
                FLOWS,
                terms,
                built(null, false, false, false),
                face == null ? null : new BigDecimal(face)))
        .isFalse();
  }

  @Test
  void leavesAnyStoredPartialRedemption() {
    assertThat(covers(with(flow("Partial Redemption", "2020-03-01", null, "1")))).isFalse();
  }

  @Test
  void leavesKeptOtherPaymentButNotPastOne() {
    assertThat(covers(with(flow("Call Option", "2027-06-01", null, "1")))).isFalse();
    assertThat(covers(with(flow("Call Option", "2020-06-01", null, "1")))).isTrue();
  }

  @Test
  void needsExactlyOneKeptFullRedemption() {
    assertThat(covers(with(redemption("2027-06-01", "100")))).isFalse();
    assertThat(covers(List.of(interest("2027-03-01", "80")))).isFalse();
  }

  @ParameterizedTest
  @CsvSource({"999.99, true", "999.98, false"})
  void leavesRedemptionBelowFaceByMoreThanOnePaisa(String amount, boolean covered) {
    assertThat(covers(List.of(redemption("2028-03-01", amount)))).isEqualTo(covered);
  }

  @Test
  void leavesRedemptionYearAbove2100() {
    assertThat(covers(List.of(redemption("2101-03-01", "1000")))).isFalse();
  }

  @Test
  void leavesPaymentMovedAfterSettlementButNotBeforeIt() {
    assertThat(covers(with(interest("2027-03-05", "80")))).isFalse();
    List<StoredCashFlow> past = with(interest("2025-03-01", "80"));
    past.add(interest("2025-03-05", "80"));
    assertThat(covers(past)).isTrue();
  }

  private static List<StoredCashFlow> with(StoredCashFlow extra) {
    List<StoredCashFlow> flows = new ArrayList<>(FLOWS);
    flows.add(extra);
    return flows;
  }

  private static boolean covers(List<StoredCashFlow> flows) {
    return covers(flows, TERMS, built(null, false, false, false), FACE);
  }

  private static boolean covers(
      List<StoredCashFlow> flows,
      CouponTerms terms,
      YieldCashFlows built,
      @Nullable BigDecimal face) {
    YieldInputs inputs = new YieldInputs(flows, null, null);
    return ScheduleEligibility.covers(
        inputs, ResolvedPayments.of(flows), built, terms, face, SETTLEMENT);
  }

  private static YieldCashFlows built(
      @Nullable YieldReason reason, boolean cumulative, boolean scaled, boolean partialAsFinal) {
    return new YieldCashFlows(
        reason, List.of(), List.of(), cumulative, BigDecimal.ZERO, partialAsFinal, scaled, false);
  }
}
