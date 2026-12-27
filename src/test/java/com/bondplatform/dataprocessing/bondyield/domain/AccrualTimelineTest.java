package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.RECORDED;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.full;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.inputs;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.partial;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test cases U-YLD-17 (the cumulative rule of {@code cumulativeAt}, AC-4) and U-YLD-18 ({@code
 * accruedAt} equals the calculator's accrued interest, LLD sections 24.3, 24.4 and 26.5).
 */
class AccrualTimelineTest {
  private static final Instant RECORDED = Instant.parse("2026-09-01T00:00:00Z");
  private static final LocalDate SETTLEMENT = date("2026-10-02");

  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  private static AccrualTimeline timeline(
      @Nullable String allotment, @Nullable String redemption, StoredCashFlow... flows) {
    return AccrualTimeline.of(inputs(allotment, redemption, flows));
  }

  @Test
  void bondWithNoEarlierCouponDateIsCumulative() {
    AccrualTimeline timeline =
        timeline(
            "2025-01-01", "2027-02-15", interest("2027-02-15", "3000"), full("2027-02-15", "1000"));

    assertThat(timeline.cumulativeAt(SETTLEMENT)).isTrue();
    assertThat(timeline.accruedAt(SETTLEMENT, null)).contains(BigDecimal.ZERO);
  }

  @Test
  void anEarlierCouponMoreThan375DaysBeforeMakesItCumulative() {
    AccrualTimeline timeline =
        timeline(
            "2020-01-01",
            "2027-02-15",
            interest("2025-12-31", "100"),
            interest("2027-02-15", "100"),
            full("2027-02-15", "1000"));

    assertThat(timeline.cumulativeAt(SETTLEMENT)).isTrue();
  }

  @Test
  void anEarlierCouponExactly375DaysBeforeLeavesItRegular() {
    AccrualTimeline timeline =
        timeline(
            "2020-01-01",
            "2027-02-15",
            interest("2026-02-05", "100"),
            interest("2027-02-15", "100"),
            full("2027-02-15", "1000"));

    assertThat(timeline.cumulativeAt(SETTLEMENT)).isFalse();
  }

  @Test
  void anEarlierCouponExactly376DaysBeforeMakesItCumulative() {
    AccrualTimeline timeline =
        timeline(
            "2020-01-01",
            "2027-02-15",
            interest("2026-02-04", "100"),
            interest("2027-02-15", "100"),
            full("2027-02-15", "1000"));

    assertThat(timeline.cumulativeAt(SETTLEMENT)).isTrue();
  }

  @Test
  void redemptionWhoseRecordDateHasPassedIsNotPartOfTheKeptTotal() {
    AccrualTimeline timeline =
        AccrualTimeline.of(
            inputs(
                "2020-01-01",
                "2027-03-01",
                interest("2026-03-01", "100"),
                flow("Partial Redemption", "2026-10-05", "2026-10-01", "500", RECORDED),
                interest("2027-03-01", "300"),
                full("2027-03-01", "500")));

    // the ex-record partial is the seller's: kept total 500, so 300 over 500 is 0.60
    assertThat(timeline.cumulativeAt(SETTLEMENT)).isTrue();
  }

  @Test
  void paymentOfAnotherKindIsNotPartOfTheKeptRedemptions() {
    AccrualTimeline timeline =
        AccrualTimeline.of(
            inputs(
                "2020-01-01",
                "2027-03-01",
                interest("2026-03-01", "100"),
                flow("Call Option", "2026-12-01", "5000"),
                interest("2027-03-01", "300"),
                full("2027-03-01", "1000")));

    // 300 over 1000 is 0.30; counting the 5000 would not change that, so it must be 0.30 exactly
    assertThat(timeline.cumulativeAt(SETTLEMENT)).isFalse();
    AccrualTimeline large =
        AccrualTimeline.of(
            inputs(
                "2020-01-01",
                "2027-03-01",
                interest("2026-03-01", "100"),
                flow("Call Option", "2026-12-01", "5000"),
                interest("2027-03-01", "600"),
                full("2027-03-01", "1000")));
    // 600 over 1000 is 0.60; with the 5000 counted it would fall under 0.50
    assertThat(large.cumulativeAt(SETTLEMENT)).isTrue();
  }

  @Test
  void finalInterestAboveHalfPerYearIsCumulativeAndHalfIsNot() {
    // 200 over 365 days on 1000 is 0.20 a year: regular; 600 is 0.60: cumulative
    assertThat(yearlyBond("200").cumulativeAt(SETTLEMENT)).isFalse();
    assertThat(yearlyBond("500").cumulativeAt(SETTLEMENT)).isFalse();
    assertThat(yearlyBond("501").cumulativeAt(SETTLEMENT)).isTrue();
    assertThat(yearlyBond("600").cumulativeAt(SETTLEMENT)).isTrue();
  }

  // U-YLD-17, review R3: I is the sum of every interest amount due on the final date
  @Test
  void finalInterestSumsEveryInterestEntryOnTheFinalDate() {
    assertThat(
            AccrualTimeline.finalInterest(
                List.of(interest("2027-03-01", "300"), interest("2027-03-01", "300.50"))))
        .isEqualByComparingTo("600.50");
    assertThat(
            AccrualTimeline.finalInterest(
                List.of(interest("2027-03-01", "300"), interest("2027-03-01", null))))
        .isNull();
  }

  // U-YLD-17, review R3: two stored entries on the final date resolve to the later recorded one
  @Test
  void twoInterestEntriesOnTheFinalDateResolveToTheLatestBeforeTheTest() {
    // the later recorded entry replaces the earlier (CashFlowScheduler.latestPerEvent): 600 is
    // 0.60 a year (cumulative), 300 is 0.30 (regular); a sum of both (0.90) would call both
    // cumulative
    assertThat(twoFinalEntries("300", "600").cumulativeAt(SETTLEMENT)).isTrue();
    assertThat(twoFinalEntries("600", "300").cumulativeAt(SETTLEMENT)).isFalse();
  }

  private static AccrualTimeline twoFinalEntries(String earlier, String later) {
    return timeline(
        "2020-01-01",
        "2027-03-01",
        interest("2026-03-01", "100"),
        flow("Interest", "2027-03-01", null, earlier, RECORDED),
        flow("Interest", "2027-03-01", null, later, RECORDED.plusSeconds(60)),
        full("2027-03-01", "1000"));
  }

  private static AccrualTimeline yearlyBond(String finalInterest) {
    return timeline(
        "2020-01-01",
        "2027-03-01",
        interest("2026-03-01", "100"),
        interest("2027-03-01", finalInterest),
        full("2027-03-01", "1000"));
  }

  @Test
  void theRedemptionsOfThePeriodAreTheirKeptTotal() {
    AccrualTimeline timeline =
        timeline(
            "2020-01-01",
            "2027-03-01",
            interest("2026-03-01", "100"),
            partial("2026-10-02", "500"),
            interest("2027-03-01", "300"),
            full("2027-03-01", "500"));

    // 300 × 365 ÷ (1000 × 365) = 0.30
    assertThat(timeline.cumulativeAt(date("2026-09-30"))).isFalse();
    // a redemption already paid is not part of the kept total: 300 ÷ 500 = 0.60
    assertThat(timeline.cumulativeAt(date("2026-10-05"))).isTrue();
  }

  @Test
  void regularBondInItsLastCouponPeriodIsNotCumulativeWhateverItsFrequency() {
    String[][] schedules = {
      {"2026-03-01", "100"}, // yearly
      {"2026-09-01", "50"}, // half-yearly
      {"2026-12-01", "25"}, // quarterly
      {"2027-02-01", "8"} // monthly
    };
    for (String[] schedule : schedules) {
      AccrualTimeline timeline =
          timeline(
              "2020-01-01",
              "2027-03-01",
              interest(schedule[0], schedule[1]),
              interest("2027-03-01", schedule[1]),
              full("2027-03-01", "1000"));

      assertThat(timeline.cumulativeAt(date(schedule[0]).plusDays(1))).as(schedule[0]).isFalse();
      assertThat(timeline.accruedAt(date(schedule[0]).plusDays(1), null))
          .as(schedule[0])
          .hasValueSatisfying(accrued -> assertThat(accrued.signum()).isPositive());
    }
  }

  @Test
  void stalePastInterestEntryDoesNotHideCumulativeBond() {
    // INE039A09OG1: 15 years of interest in the 2027 payment, an old interest entry in 2020
    AccrualTimeline timeline =
        timeline(
            "2012-02-15",
            "2027-02-15",
            interest("2020-02-15", "1500"),
            interest("2027-02-15", "13118"),
            full("2027-02-15", "5500"));

    assertThat(timeline.cumulativeAt(date("2026-12-18"))).isTrue();
    assertThat(timeline.accruedAt(date("2026-12-18"), null)).contains(BigDecimal.ZERO);
  }

  @Test
  void couponAfterSettlementOtherThanTheFinalOneIsNotCumulative() {
    AccrualTimeline timeline =
        timeline(
            null,
            "2027-03-01",
            interest("2026-11-01", "100"),
            interest("2027-03-01", "900"),
            full("2027-03-01", "1000"));

    assertThat(timeline.cumulativeAt(SETTLEMENT)).isFalse();
  }

  @Test
  void bondWithNoCouponAfterSettlementIsNotCumulative() {
    AccrualTimeline zeroCoupon = timeline(null, "2027-03-01", full("2027-03-01", "1000"));
    AccrualTimeline settled =
        timeline(
            "2025-01-01", "2026-03-01", interest("2026-03-01", "100"), full("2026-03-01", "1000"));

    assertThat(zeroCoupon.cumulativeAt(SETTLEMENT)).isFalse();
    assertThat(zeroCoupon.accruedAt(SETTLEMENT, null)).isEmpty();
    assertThat(settled.cumulativeAt(SETTLEMENT)).isFalse();
  }

  @Test
  void bondWithoutFullRedemptionIsNotCumulative() {
    AccrualTimeline timeline = timeline(null, null, interest("2027-03-01", "100"));

    assertThat(timeline.cumulativeAt(SETTLEMENT)).isFalse();
  }

  @Test
  void finalInterestWithoutAnAmountOrRedemptionAmountCannotBeJudgedLarge() {
    AccrualTimeline noInterestAmount =
        timeline(
            null,
            "2027-03-01",
            interest("2026-03-01", "100"),
            interest("2027-03-01", null),
            full("2027-03-01", "1000"));
    AccrualTimeline noRedemptionAmount =
        timeline(
            null,
            "2027-03-01",
            interest("2026-03-01", "100"),
            interest("2027-03-01", "900"),
            full("2027-03-01", null));
    AccrualTimeline noRedemption =
        timeline(
            null,
            "2027-03-01",
            interest("2026-03-01", "100"),
            interest("2027-03-01", "900"),
            full("2027-03-01", "0"));

    assertThat(noInterestAmount.cumulativeAt(SETTLEMENT)).isFalse();
    assertThat(noRedemptionAmount.cumulativeAt(SETTLEMENT)).isFalse();
    assertThat(noRedemption.cumulativeAt(SETTLEMENT)).isFalse();
    assertThat(noInterestAmount.accruedAt(SETTLEMENT, null)).isEmpty();
  }

  @Test
  void anExInterestFinalCouponStillCountsAsAfterSettlement() {
    AccrualTimeline timeline =
        timeline(
            "2025-01-01", "2027-03-01", interest("2027-03-01", "300"), full("2027-03-01", "1000"));
    StoredCashFlow exInterest = flow("Interest", "2027-03-01", "2027-02-20", "300", RECORDED);
    AccrualTimeline withRecordDate =
        AccrualTimeline.of(
            inputs("2025-01-01", "2027-03-01", exInterest, full("2027-03-01", "1000")));

    assertThat(timeline.cumulativeAt(date("2027-02-25"))).isTrue();
    assertThat(withRecordDate.cumulativeAt(date("2027-02-25"))).isTrue();
    assertThat(withRecordDate.accruedAt(date("2027-02-25"), null)).contains(BigDecimal.ZERO);
  }

  @Test
  void accruedInterestIsTheNextCouponsShareOfTheElapsedDays() {
    AccrualTimeline timeline =
        timeline(
            "2025-01-01",
            "2028-01-01",
            interest("2026-07-01", "50"),
            interest("2027-01-01", "50"),
            interest("2027-07-01", "50"),
            full("2028-01-01", "1000"));

    // 2026-10-02 is 93 days into the 184 days from 2026-07-01 to 2027-01-01
    assertThat(timeline.accruedAt(SETTLEMENT, null)).contains(new BigDecimal("25.27"));
    assertThat(timeline.periodOf(SETTLEMENT, null)).contains(date("2027-01-01"));
    assertThat(timeline.cumulativeAt(SETTLEMENT)).isFalse();
  }

  @Test
  void theFirstPeriodStartsAtTheAllotmentDate() {
    AccrualTimeline timeline =
        timeline(
            "2026-09-01",
            "2027-09-01",
            interest("2027-03-01", "50"),
            interest("2027-09-01", "50"),
            full("2027-09-01", "1000"));

    assertThat(timeline.accruedAt(SETTLEMENT, null)).contains(new BigDecimal("8.56"));
    assertThat(timeline.periodOf(SETTLEMENT, null)).contains(date("2027-03-01"));
  }

  @Test
  void anExInterestTradeAccruesNegativelyFromTheCouponTheSellerKeeps() {
    AccrualTimeline timeline =
        AccrualTimeline.of(
            inputs(
                "2025-01-01",
                "2028-01-01",
                interest("2026-07-01", "50"),
                flow("Interest", "2026-10-05", "2026-10-01", "50", RECORDED),
                interest("2027-01-01", "50"),
                interest("2027-07-01", "50"),
                full("2028-01-01", "1000")));

    // the 2026-10-05 coupon is ex-interest at 2026-10-02: the next kept one is 2027-01-01, whose
    // period restarts from 2026-10-05, three days after settlement
    assertThat(timeline.periodOf(SETTLEMENT, null)).contains(date("2027-01-01"));
    assertThat(timeline.accruedAt(SETTLEMENT, null))
        .hasValueSatisfying(a -> assertThat(a.signum()).isNegative());
  }

  @Test
  void movedPaymentIsResolvedOnceForEverySettlementDate() {
    AccrualTimeline timeline =
        AccrualTimeline.of(
            inputs(
                "2025-01-01",
                "2027-07-01",
                flow("Interest", "2026-12-28", null, "50", Instant.parse("2026-01-01T00:00:00Z")),
                flow("Interest", "2027-01-01", null, "50", Instant.parse("2026-12-01T00:00:00Z")),
                interest("2027-07-01", "50"),
                full("2027-07-01", "1000")));

    assertThat(timeline.periodOf(SETTLEMENT, null)).contains(date("2027-01-01"));
  }

  @Test
  void settlementWithoutKeptCouponOrStartHasNoAccrual() {
    AccrualTimeline noStart =
        timeline(null, "2027-03-01", interest("2026-12-01", "50"), full("2027-03-01", "1000"));
    AccrualTimeline matured =
        timeline(
            "2025-01-01", "2026-03-01", interest("2026-03-01", "50"), full("2026-03-01", "1000"));

    assertThat(noStart.periodOf(SETTLEMENT, null)).isEmpty();
    assertThat(noStart.accruedAt(SETTLEMENT, null)).isEmpty();
    assertThat(matured.periodOf(SETTLEMENT, null)).isEmpty();
  }

  @Test
  void dayBuildsWhenCashFlowsExist() {
    AccrualTimeline timeline =
        timeline(
            "2025-01-01",
            "2027-03-01",
            interest("2026-12-01", "50"),
            interest("2027-03-01", "50"),
            full("2027-03-01", "1000"));

    assertThat(timeline.buildsAt(SETTLEMENT, new BigDecimal("1000"))).isTrue();
    assertThat(timeline.buildsAt(date("2027-03-01"), new BigDecimal("1000"))).isFalse();
    // principal 1000 against a face value of 100 is in another unit
    assertThat(timeline.buildsAt(SETTLEMENT, new BigDecimal("100"))).isFalse();
    assertThat(timeline.buildsAt(SETTLEMENT, null)).isTrue();
    assertThat(AccrualTimeline.of(inputs(null, null)).buildsAt(SETTLEMENT, null)).isFalse();
  }

  @Test
  void accruedAtEqualsTheCalculatorsOnEveryRealBondAtEverySettlementDate() throws IOException {
    int compared = 0;
    for (JsonNode bond : realBonds()) {
      YieldInputs bondInputs = inputsOf(bond);
      AccrualTimeline timeline = AccrualTimeline.of(bondInputs);
      LocalDate first =
          bondInputs.cashFlows().stream()
              .map(c -> Objects.requireNonNull(c.dueDate()))
              .min(LocalDate::compareTo)
              .orElse(null);
      LocalDate last =
          bondInputs.cashFlows().stream()
              .map(c -> Objects.requireNonNull(c.dueDate()))
              .max(LocalDate::compareTo)
              .orElse(null);
      if (first == null || last == null) {
        continue;
      }
      BigDecimal face = new BigDecimal(bond.get("faceValue").asString());
      for (LocalDate trade = first.minusDays(30); !trade.isAfter(last); trade = trade.plusDays(1)) {
        LocalDate settlement = SettlementDate.of(trade);
        YieldPrices prices =
            new YieldPrices(
                Isin.of(bond.get("isin").asString()),
                trade,
                "BSE",
                new BigDecimal(bond.get("closePrice").asString()),
                face,
                null,
                null);
        BigDecimal accrued =
            calculator
                .calculate(prices, bondInputs, PriceBasisDecision.cleanDefault())
                .accruedInterest();
        // A day the standard pass refuses is built by the later steps (decisions 0034 and 0040)
        boolean standard = timeline.buildsAt(settlement, face);
        boolean builds =
            standard
                || timeline
                    .relaxed(AccrualTimeline.Fallback.DERIVED_REPAYMENT)
                    .buildsAt(settlement, face, prices.closePrice());
        assertThat(builds)
            .as("%s builds at %s", bond.get("isin").asString(), settlement)
            .isEqualTo(accrued != null);
        if (accrued != null && standard) {
          assertThat(timeline.accruedAt(settlement, face).orElse(BigDecimal.ZERO))
              .as("%s accrued at %s", bond.get("isin").asString(), settlement)
              .isEqualByComparingTo(accrued);
          compared++;
        }
      }
    }
    assertThat(compared).isGreaterThan(10_000);
  }

  private static @Nullable String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asString();
  }

  private static @Nullable LocalDate optionalDate(@Nullable String text) {
    return text == null ? null : LocalDate.parse(text);
  }

  private static YieldInputs inputsOf(JsonNode bond) {
    List<StoredCashFlow> flows = new ArrayList<>();
    for (JsonNode cash : bond.get("cashFlows")) {
      flows.add(
          new StoredCashFlow(
              cash.get(0).asString(),
              optionalDate(cash.get(2).asString()),
              cash.get(1).isNull() ? null : optionalDate(cash.get(1).asString()),
              cash.get(3).isNull() ? null : new BigDecimal(cash.get(3).asString()),
              null,
              RECORDED));
    }
    return new YieldInputs(
        flows, optionalDate(text(bond, "allotment")), optionalDate(text(bond, "redemption")));
  }

  private static List<JsonNode> realBonds() throws IOException {
    try (InputStream in =
        Objects.requireNonNull(
            AccrualTimelineTest.class.getResourceAsStream("/fixtures/yield/real-bonds.json"))) {
      List<JsonNode> bonds = new ArrayList<>();
      JsonMapper.builder().build().readTree(in).forEach(bonds::add);
      return bonds;
    }
  }

  @Test
  void theOptionalOfNoCouponsIsEmpty() {
    Optional<BigDecimal> none = AccrualTimeline.of(inputs(null, null)).accruedAt(SETTLEMENT, null);

    assertThat(none).isEmpty();
  }

  // U-YLD-30 and U-YLD-34 (decision 0031): one shared final redemption, and the per-day methods
  // on a scaled bond's day face value

  /** A 10% quarterly bond listed for 100 bonds of 1,000 (k = 100 on a face value of 1,000). */
  private static YieldInputs issueLevel() {
    return new YieldInputs(
        List.of(
            interest("2026-07-15", "2500"),
            interest("2026-10-15", "2500"),
            interest("2027-01-15", "2500"),
            full("2027-01-15", "100000")),
        date("2026-04-15"),
        date("2027-01-15"),
        new BigDecimal("0.10"));
  }

  @Test
  void onScaledBondThePerDayMethodsAgreeWithTheBuildForTheDaysFaceValue() {
    YieldInputs inputs = issueLevel();
    AccrualTimeline timeline = AccrualTimeline.of(inputs);
    for (String face : new String[] {"1000", "400", "333.33"}) {
      BigDecimal faceValue = new BigDecimal(face);
      YieldCashFlows built =
          YieldCashFlows.build(
              inputs,
              new YieldPrices(
                  Isin.of("INE000000001"),
                  date("2026-10-01"),
                  "BSE",
                  BigDecimal.ONE,
                  faceValue,
                  null,
                  null),
              SETTLEMENT);
      assertThat(timeline.buildsAt(SETTLEMENT, faceValue))
          .as(face)
          .isEqualTo(built.reason() == null);
      if (built.reason() == null) {
        assertThat(built.scaled()).as(face).isTrue();
        assertThat(timeline.accruedAt(SETTLEMENT, faceValue)).as(face).contains(built.accrued());
        assertThat(timeline.cumulativeAt(SETTLEMENT)).isEqualTo(built.cumulative());
        assertThat(timeline.periodOf(SETTLEMENT, faceValue)).contains(date("2026-10-15"));
      }
    }
    // k = 100: 25 a quarter accrues 21.47; k = 250: 10 a quarter accrues 8.59; unscaled 2,147.83
    assertThat(timeline.accruedAt(SETTLEMENT, new BigDecimal("1000")))
        .contains(new BigDecimal("21.47"));
    assertThat(timeline.accruedAt(SETTLEMENT, new BigDecimal("400")))
        .contains(new BigDecimal("8.59"));
    assertThat(timeline.buildsAt(SETTLEMENT, new BigDecimal("333.33"))).isFalse();
    assertThat(timeline.accruedAt(SETTLEMENT, null)).contains(new BigDecimal("2146.74"));
  }

  @Test
  void partialOnlyBondsCumulativeTestKeysOnTheStepTwoaFinalRedemption() {
    AccrualTimeline cumulative =
        AccrualTimeline.of(
            new YieldInputs(
                List.of(
                    partial("2027-04-15", "500"),
                    interest("2027-10-15", "300"),
                    partial("2027-10-15", "500")),
                date("2024-10-15"),
                date("2027-10-15"),
                null));
    AccrualTimeline noRedemption =
        AccrualTimeline.of(
            inputs(date("2024-10-15").toString(), null, interest("2027-10-15", "300")));

    assertThat(cumulative.cumulativeAt(SETTLEMENT)).isTrue();
    assertThat(cumulative.accruedAt(SETTLEMENT, new BigDecimal("1000"))).contains(BigDecimal.ZERO);
    assertThat(noRedemption.cumulativeAt(SETTLEMENT)).isFalse();
  }
}
