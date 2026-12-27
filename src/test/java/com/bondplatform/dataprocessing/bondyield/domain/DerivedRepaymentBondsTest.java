package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.ScheduleFixtures.flow;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * U-YLD-90 to U-YLD-95 on stored NSDL schedules ({@code fixtures/derived-repayment}, written by its
 * {@code extract.py}).
 */
class DerivedRepaymentBondsTest {

  private static final Pattern PERIOD = Pattern.compile("= ([0-9.]+); published ([0-9.]+)$");

  private static JsonNode read(String name) throws IOException {
    try (InputStream in =
        DerivedRepaymentBondsTest.class.getResourceAsStream(
            "/fixtures/derived-repayment/" + name)) {
      return JsonMapper.builder().build().readTree(in);
    }
  }

  private static JsonNode bond(String isin) throws IOException {
    for (JsonNode bond : read("bonds.json")) {
      if (bond.get("isin").stringValue().equals(isin)) {
        return bond;
      }
    }
    throw new IllegalStateException(isin);
  }

  private static @Nullable String text(JsonNode node) {
    return node.isNull() ? null : node.stringValue();
  }

  private static String str(JsonNode node) {
    return node.stringValue();
  }

  private static YieldInputs inputs(JsonNode bond) {
    List<StoredCashFlow> flows = new ArrayList<>();
    for (JsonNode p : bond.get("payments")) {
      flows.add(flow(str(p.get(0)), str(p.get(1)), text(p.get(2)), text(p.get(3))));
    }
    JsonNode t = bond.get("terms");
    BigDecimal rate = new BigDecimal(str(bond.get("couponRate")));
    CouponTerms terms =
        CouponTerms.parse(
                new CouponTerms.Stored(
                    text(t.get("couponBasis")),
                    text(t.get("rateText")),
                    text(t.get("resetText")),
                    text(t.get("frequencyText")),
                    text(t.get("dayCount")),
                    text(t.get("stepUp")),
                    text(t.get("stepDown")),
                    text(t.get("redemptionPremium")),
                    text(t.get("perpetual")),
                    text(t.get("description")),
                    text(t.get("couponType")),
                    text(t.get("redemptionType")),
                    new BigDecimal(str(t.get("originalFaceValue")))),
                rate)
            .orElse(null);
    return new YieldInputs(
        flows,
        date(str(bond.get("allotmentDate"))),
        date(str(bond.get("redemptionDate"))),
        rate,
        terms);
  }

  /** The stored terms, or for a bond whose terms are not stored monthly ones at its rate. */
  private static CouponTerms termsOf(YieldInputs inputs) {
    CouponTerms stored = inputs.couponTerms();
    return stored != null
        ? stored
        : ScheduleFixtures.terms(
            12, Objects.requireNonNull(inputs.couponRate()).movePointRight(2).toPlainString());
  }

  private static boolean covered(JsonNode bond) {
    YieldInputs inputs = inputs(bond);
    return RepaymentEligibility.covers(
        inputs,
        ResolvedPayments.of(inputs.cashFlows()),
        new BigDecimal(str(bond.get("faceValue"))),
        date(str(bond.get("settlement"))));
  }

  private static Optional<DerivedRepayment.Repayment> derive(JsonNode bond) {
    YieldInputs inputs = inputs(bond);
    return DerivedRepayment.derive(
        ResolvedPayments.of(inputs.cashFlows()).payments(),
        new BigDecimal(str(bond.get("faceValue"))),
        termsOf(inputs),
        Objects.requireNonNull(inputs.redemptionDate()),
        inputs.allotmentDate(),
        date(str(bond.get("settlement"))));
  }

  private static void assertSame(@Nullable BigDecimal actual, @Nullable BigDecimal expected) {
    if (expected == null) {
      assertThat(actual).isNull();
    } else {
      assertThat(actual).isEqualByComparingTo(expected);
    }
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "none",
      value = {
        "INE549K07DN1,2027-06-30,PRINCIPAL_AT_MATURITY,15.88,none",
        "INE05F407EK1,2031-11-30,PRINCIPAL_AT_MATURITY,8.74,8.74",
        "INE05F407EJ3,2029-11-30,PRINCIPAL_AT_MATURITY,8.34,8.34",
        "INE05F407EI5,2028-01-04,PRINCIPAL_AT_MATURITY,0.82,0.82",
        "INE134E07CH9,2033-08-01,PRINCIPAL_IN_INTEREST,none,none"
      })
  void theDerivedBonds(
      String isin,
      LocalDate due,
      DerivedRepayment.Code code,
      @Nullable BigDecimal published,
      @Nullable BigDecimal finalCoupon)
      throws IOException {
    JsonNode bond = bond(isin);

    assertThat(covered(bond)).isTrue();
    DerivedRepayment.Repayment repayment = derive(bond).orElseThrow();
    assertThat(repayment.dueDate()).isEqualTo(due);
    assertThat(repayment.code()).isEqualTo(code);
    assertThat(repayment.principal()).isEqualByComparingTo(str(bond.get("faceValue")));
    assertSame(repayment.published(), published);
    assertSame(repayment.finalCoupon(), finalCoupon);
    for (JsonNode period : bond.get("periods")) {
      Matcher line = PERIOD.matcher(period.stringValue());
      assertThat(line.find()).isTrue();
      assertThat(new BigDecimal(line.group(2)))
          .isCloseTo(
              new BigDecimal(line.group(1)),
              org.assertj.core.data.Offset.offset(new BigDecimal("0.51")));
    }
  }

  /** The rule would read these, but the stored premium text or step-up flag excludes them. */
  @ParameterizedTest
  @ValueSource(strings = {"INE05F407DY4", "INE519Q08178", "INE342T07536"})
  void excludedByTheStoredTerms(String isin) throws IOException {
    JsonNode bond = bond(isin);

    assertThat(covered(bond)).isFalse();
    assertThat(derive(bond)).isPresent();
  }

  @Test
  void theStubRowTwelveDaysAfterTheLastInterestIsTheFinalCoupon() throws IOException {
    DerivedRepayment.Repayment repayment = derive(bond("INE05F407DY4")).orElseThrow();

    assertThat(repayment.dueDate()).isEqualTo(date("2028-06-12"));
    assertThat(repayment.finalCoupon()).isEqualByComparingTo("3.52");
  }

  /** Principal in an earlier row, a tenth of the face published, coupons above the rate. */
  @ParameterizedTest
  @ValueSource(strings = {"INE939X07275", "INE03K307140", "INE511C07706"})
  void contradictoryDataDeclines(String isin) throws IOException {
    assertThat(covered(bond(isin))).isFalse();
    assertThat(derive(bond(isin))).isEmpty();
  }

  /**
   * U-YLD-95: with every published repayment amount hidden, each derived repayment equals the
   * published one. It does not test what section 30.6 lists.
   */
  @Test
  void everyDerivedRepaymentOfTheStoredSchedulesEqualsThePublishedOne() throws IOException {
    LocalDate settlement = date("2026-12-21");
    int derived = 0;
    int declined = 0;
    List<String> different = new ArrayList<>();
    for (JsonNode bond : read("stored-schedules.json")) {
      List<StoredCashFlow> hidden = new ArrayList<>();
      List<StoredCashFlow> repaid = new ArrayList<>();
      boolean partial = false;
      for (String row : str(bond.get("rows")).split(";", -1)) {
        String[] parts = row.split(",", -1);
        BigDecimal amount = parts[2].isEmpty() ? null : new BigDecimal(parts[2]);
        String type =
            switch (parts[0]) {
              case "PARTIAL REDEMPTION" -> "Partial Redemption";
              default -> parts[0];
            };
        StoredCashFlow flow =
            new StoredCashFlow(type, date(parts[1]), null, amount, null, Instant.EPOCH);
        PaymentKind kind = PaymentKind.of(type);
        partial |= kind == PaymentKind.PARTIAL_REDEMPTION;
        if (kind == PaymentKind.FULL_REDEMPTION) {
          if (amount != null && date(parts[1]).isAfter(settlement)) {
            repaid.add(flow);
          }
          hidden.add(new StoredCashFlow(type, date(parts[1]), null, null, null, Instant.EPOCH));
        } else {
          hidden.add(flow);
        }
      }
      Optional<DerivedRepayment.Repayment> result =
          partial || bond.get("frequency").isNull()
              ? Optional.empty()
              : DerivedRepayment.derive(
                  hidden,
                  new BigDecimal(str(bond.get("face"))),
                  ScheduleFixtures.terms(bond.get("frequency").intValue(), str(bond.get("rate"))),
                  date(str(bond.get("redemptionDate"))),
                  bond.get("allotmentDate").isNull() ? null : date(str(bond.get("allotmentDate"))),
                  settlement);
      if (result.isEmpty()) {
        declined++;
        continue;
      }
      derived++;
      DerivedRepayment.Repayment repayment = result.get();
      if (repaid.size() != 1
          || Math.abs(
                  ChronoUnit.DAYS.between(
                      repayment.dueDate(), Objects.requireNonNull(repaid.getFirst().dueDate())))
              > 3
          || repayment
                  .principal()
                  .subtract(Objects.requireNonNull(repaid.getFirst().amount()))
                  .abs()
                  .doubleValue()
              > 1) {
        different.add(str(bond.get("isin")));
      }
    }

    assertThat(different).isEmpty();
    assertThat(List.of(derived, declined)).containsExactly(411, 191);
  }
}
