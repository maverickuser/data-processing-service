package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilderTest.dates;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test case U-SCR-14: the derivations {@link ScreenerRowBuilder} applies besides the ratings (LLD
 * sections 20.6 and 20.7): matured, interest frequency, structure, income per ₹1 lakh face value,
 * issuer type, backing and repayment priority.
 */
class ScreenerRowBuilderDerivationsTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-28");

  /** Quarterly up to 2025-12-15, so only a matured row, which takes its last dates, reads it. */
  private static final InterestSchedule ENDED_QUARTERLY =
      new InterestSchedule(
          2,
          dates("2025-12-15"),
          dates("2025-01-15", "2025-04-15", "2025-07-15", "2025-10-15", "2025-12-15"));

  private final ScreenerRowBuilder builder = new ScreenerRowBuilder(NoYieldFallbacks::explain);

  @Test
  void derivesTheAttributesOfTheResponseExample() {
    ScreenerBond bond = builder.build(ScreenerRowBuilderTest.security(), List.of(), AS_OF);

    assertThat(bond.couponRate()).isEqualByComparingTo("8.94");
    assertThat(bond.incomePerLakhFaceValuePerYear()).isEqualTo(new BigDecimal("8940.00"));
    assertThat(bond.interestFrequency()).isEqualTo(InterestFrequency.YEARLY);
    assertThat(bond.structure()).isEqualTo(Structure.REGULAR);
    assertThat(bond.redemptionDate()).isEqualTo(LocalDate.parse("2029-06-08"));
    assertThat(bond.matured()).isFalse();
    assertThat(bond.backing()).isEqualTo(Backing.UNSECURED);
    assertThat(bond.repaymentPriority()).isEqualTo(RepaymentPriority.SUBORDINATED);
    assertThat(bond.issuerType()).isEqualTo(IssuerType.NON_PSU);
  }

  @ParameterizedTest(name = "redemption {0} -> matured {1}, frequency {2}")
  @CsvSource(
      nullValues = "-",
      value = {
        "2025-12-15, true, QUARTERLY",
        "2026-11-27, true, QUARTERLY",
        "2026-11-28, false, OTHER",
        "2026-11-29, false, OTHER",
        "-, false, OTHER"
      })
  void isMaturedOnlyWhenRedemptionIsBeforeTheAsOfDateAndThenReadsItsLastDates(
      @Nullable LocalDate redemptionDate, boolean matured, InterestFrequency frequency) {
    ScreenerBond bond =
        builder.build(
            security(new BigDecimal("7.50"), redemptionDate, ENDED_QUARTERLY, false),
            List.of(),
            AS_OF);

    assertThat(bond.matured()).isEqualTo(matured);
    assertThat(bond.redemptionDate()).isEqualTo(redemptionDate);
    assertThat(bond.interestFrequency()).isEqualTo(frequency);
  }

  @Test
  void isAtMaturityWhenTheOnlyInterestDateIsTheRedemptionDate() {
    LocalDate redemption = LocalDate.parse("2027-03-31");
    InterestSchedule once = new InterestSchedule(1, List.of(redemption), List.of(redemption));

    ScreenerBond bond =
        builder.build(security(new BigDecimal("9.10"), redemption, once, false), List.of(), AS_OF);

    assertThat(bond.interestFrequency()).isEqualTo(InterestFrequency.AT_MATURITY);
  }

  @ParameterizedTest(name = "coupon {0}, partial redemption {1} -> {2}, income {3}")
  @CsvSource(
      nullValues = "-",
      value = {
        "8.94, false, REGULAR, 8940.00",
        "7.125, false, REGULAR, 7125.000",
        "0.0001, false, REGULAR, 0.1000",
        "0, false, ZERO_COUPON, 0",
        "0, true, ZERO_COUPON, 0",
        "8.94, true, PART_REPAYMENT, -",
        "-, true, PART_REPAYMENT, -",
        "-, false, NOT_KNOWN, -"
      })
  void derivesStructureAndExactIncomePerLakhFaceValue(
      @Nullable BigDecimal couponRate,
      boolean hasPartialRedemption,
      Structure structure,
      @Nullable BigDecimal income) {
    ScreenerBond bond =
        builder.build(
            security(couponRate, null, InterestSchedule.NONE, hasPartialRedemption),
            List.of(),
            AS_OF);

    assertThat(bond.structure()).isEqualTo(structure);
    assertThat(bond.couponRate()).isEqualTo(couponRate);
    // Equal with its scale: the product is exact, never rounded or rescaled.
    assertThat(bond.incomePerLakhFaceValuePerYear()).isEqualTo(income);
  }

  @Test
  void mapsIssuerTypeBackingAndRepaymentPriorityFromTheStoredValues() {
    ScreenerSecurityRow example = ScreenerRowBuilderTest.security();
    ScreenerSecurityRow psu =
        new ScreenerSecurityRow(
            example.isin(),
            example.issuerName(),
            example.bseScripCode(),
            example.couponRate(),
            example.redemptionDate(),
            " psu ",
            "SECURED",
            "Senior",
            example.lastTrade(),
            example.tradedVolumes(),
            example.interestSchedule(),
            null,
            false,
            null,
            null,
            List.of(),
            null,
            null,
            null,
            null);

    ScreenerBond bond = builder.build(psu, List.of(), AS_OF);

    assertThat(bond.issuerType()).isEqualTo(IssuerType.GOVERNMENT_PSU);
    assertThat(bond.backing()).isEqualTo(Backing.SECURED);
    assertThat(bond.repaymentPriority()).isEqualTo(RepaymentPriority.SENIOR);
  }

  private static ScreenerSecurityRow security(
      @Nullable BigDecimal couponRate,
      @Nullable LocalDate redemptionDate,
      InterestSchedule interestSchedule,
      boolean hasPartialRedemption) {
    ScreenerSecurityRow example = ScreenerRowBuilderTest.security();
    return new ScreenerSecurityRow(
        example.isin(),
        example.issuerName(),
        example.bseScripCode(),
        couponRate,
        redemptionDate,
        example.issuerOwnershipType(),
        example.collateralStatus(),
        example.seniorityRepayment(),
        example.lastTrade(),
        example.tradedVolumes(),
        interestSchedule,
        null,
        hasPartialRedemption,
        null,
        null,
        List.of(),
        null,
        null,
        null,
        null);
  }
}
