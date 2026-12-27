package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFacts;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** U-YLD-80 to U-YLD-83: why a bond has no yield (LLD section 29). */
class NoYieldRulesTest {

  private static final LocalDate TRADE = LocalDate.of(2026, 12, 21);
  private static final LocalDate SETTLEMENT = LocalDate.of(2026, 12, 22);
  private static final LocalDate MATURITY = LocalDate.of(2029, 2, 5);
  private static final String FULL = "Redemption";
  private static final String PARTIAL = "Partial Redemption";
  private static final String INTEREST = "Interest";

  private static final String NEGATIVE =
      " so the yield worked out from NSDL's figures is negative, and we do not show it.";

  private final NoYieldRules rules = new NoYieldRules();

  /** The facts of one case, a plain bond by default. */
  private static final class Bond {
    private final YieldReason reason;
    private List<StoredCashFlow> flows = List.of();
    private boolean nsdl = true;
    private boolean arrived;
    private @Nullable LocalDate redemption = MATURITY;
    private @Nullable BigDecimal coupon = new BigDecimal("10");
    private @Nullable String perpetual;
    private @Nullable BigDecimal face = new BigDecimal("1000");
    private @Nullable LocalDate settlement = SETTLEMENT;
    private @Nullable BigDecimal clean;
    private @Nullable BigDecimal dirty;
    private @Nullable PriceBasis basis;
    private @Nullable PriceBasisSource source;
    private @Nullable ScheduleRepair repair;
    private LocalDate asOf = TRADE;

    private Bond(YieldReason reason) {
      this.reason = reason;
    }

    private Bond flows(StoredCashFlow... values) {
      flows = List.of(values);
      return this;
    }

    private Bond price(String cleanPrice, String dirtyPrice, PriceBasis priceBasis) {
      clean = new BigDecimal(cleanPrice);
      dirty = new BigDecimal(dirtyPrice);
      basis = priceBasis;
      source = PriceBasisSource.SOURCE;
      return this;
    }

    private NoYieldFacts facts() {
      return new NoYieldFacts(
          Isin.of("INE002A08534"),
          reason,
          flows,
          nsdl,
          arrived,
          LocalDate.of(2026, 2, 5),
          redemption,
          coupon,
          perpetual,
          TRADE,
          face,
          settlement,
          clean,
          dirty,
          basis,
          source,
          repair,
          asOf);
    }
  }

  private static StoredCashFlow flow(String type, String due, @Nullable String amount) {
    return flow(type, due, null, amount);
  }

  private static StoredCashFlow flow(
      String type, String due, @Nullable String record, @Nullable String amount) {
    return new StoredCashFlow(
        type,
        LocalDate.parse(due),
        record == null ? null : LocalDate.parse(record),
        amount == null ? null : new BigDecimal(amount),
        null,
        Instant.parse("2026-01-01T00:00:00Z"));
  }

  private String explain(Bond bond) {
    return rules.explain(bond.facts());
  }

  private void assertFallback(Bond bond) {
    assertThat(explain(bond)).isEqualTo(NoYieldFallbacks.of(bond.reason));
  }

  @Test
  void statesTheStoredMismatch() {
    Bond bond = new Bond(YieldReason.SCHEDULE_DIFFERS_FROM_TERMS);
    bond.repair =
        new ScheduleRepair(
            2,
            List.of(),
            new ScheduleRepair.Mismatch(
                ScheduleRepair.MismatchCode.LONG_PERIOD, MATURITY, null, null));

    assertThat(explain(bond))
        .isEqualTo(
            "Interest appears to be missing before 5 Feb 2029, and the terms do not show what was "
                + "paid. No yield is shown.");
    bond.repair = null;
    assertFallback(bond);
  }

  @Test
  void statesPerpetualBeforeMissingSchedule() {
    final String sentence =
        "This is a perpetual bond with no fixed repayment date, so a yield to maturity does not "
            + "exist.";
    Bond flagged = new Bond(YieldReason.NO_CASH_FLOWS);
    flagged.perpetual = " yes ";
    flagged.redemption = null;
    Bond dated = new Bond(YieldReason.OUT_OF_RANGE);
    dated.redemption = LocalDate.of(9999, 12, 31);

    assertThat(explain(flagged)).isEqualTo(sentence);
    assertThat(explain(dated)).isEqualTo(sentence);
    flagged.redemption = LocalDate.of(2101, 1, 1);
    assertThat(explain(flagged)).isEqualTo(sentence);
    // flagged perpetual, but a real repayment date is stored and shown
    flagged.redemption = LocalDate.of(2100, 12, 31);
    assertThat(explain(flagged)).doesNotContain("perpetual");
  }

  @Test
  void separatesAnUnpublishedScheduleFromAnUnknownBond() {
    Bond known = new Bond(YieldReason.NO_CASH_FLOWS);
    Bond unknown = new Bond(YieldReason.NO_CASH_FLOWS);
    unknown.nsdl = false;

    assertThat(explain(known))
        .isEqualTo("The depository (NSDL) has not published a payment schedule for this bond.");
    assertThat(explain(unknown))
        .isEqualTo(
            "We do not have this bond's details from the depository (NSDL) yet, so a yield can't "
                + "be worked out.");
  }

  @Test
  void statesScheduleThatArrivedAfterTheRecord() {
    Bond bond = new Bond(YieldReason.NO_CASH_FLOWS);
    bond.arrived = true;

    assertThat(explain(bond))
        .isEqualTo(
            "NSDL's payment schedule for this bond arrived after the yield was last worked out, so "
                + "there is no yield yet.");
  }

  @Test
  void statesNoInstalmentsOnceSomePrincipalIsRepaid() {
    Bond bond =
        new Bond(YieldReason.INCONSISTENT_SCHEDULE)
            .flows(flow(PARTIAL, "2026-02-05", "400"), flow(PARTIAL, "2028-02-05", "300"));

    assertFallback(bond);
  }

  @Test
  void claimsNoFinalRepaymentOnlyWhenNoPrincipalCouldBeIt() {
    Bond bond = new Bond(YieldReason.INCONSISTENT_SCHEDULE);
    bond.face = null;

    assertThat(explain(bond.flows(flow(PARTIAL, "2028-02-05", "300"))))
        .startsWith("NSDL's schedule does not show a final repayment");
    // without an amount, near the redemption date, ex-interest
    assertFallback(bond.flows(flow(PARTIAL, "2028-02-05", null)));
    assertFallback(bond.flows(flow(PARTIAL, "2029-02-01", "300")));
    assertFallback(
        bond.flows(
            flow(PARTIAL, "2026-12-30", "2026-12-15", "300"), flow(INTEREST, "2028-02-05", "1")));
  }

  @Test
  void claimsNothingFromOneLargeInterestAtMaturity() {
    Bond bond =
        new Bond(YieldReason.OUT_OF_RANGE)
            .flows(
                flow(INTEREST, "2028-02-05", "100"),
                flow(INTEREST, "2029-02-05", "1500"),
                flow(FULL, "2029-02-05", "1000"))
            .price("100", "100", PriceBasis.DIRTY);

    assertFallback(bond);
  }

  @Test
  void claimsAboveHalfOnlyWhenTheseFlowsShowIt() {
    Bond bond =
        new Bond(YieldReason.OUT_OF_RANGE)
            .flows(flow(FULL, "2029-02-05", "1000"))
            .price("900", "900", PriceBasis.DIRTY);

    assertThat(explain(bond))
        .isEqualTo(
            "The yield last worked out from the trade of ₹900.00 on 21 Dec 2026 was outside the "
                + "range we show, so it is not shown.");
  }

  @Test
  void statesPassedCutOffDate() {
    Bond bond = new Bond(YieldReason.MATURED).flows(flow(FULL, "2026-12-30", "2026-12-15", "1000"));
    bond.redemption = LocalDate.of(2026, 12, 30);

    assertThat(explain(bond))
        .isEqualTo(
            "This bond repays on 30 Dec 2026 and the cut-off date to receive that payment has "
                + "passed, so a new buyer gets no payments.");
    bond.asOf = LocalDate.of(2027, 1, 2);
    assertFallback(bond);
    bond.asOf = TRADE;
    bond.flows(flow(FULL, "2026-12-30", null, "1000"));
    assertFallback(bond);
    bond.redemption = null;
    assertFallback(bond);
  }

  @Test
  void statesNoFuturePaymentsAgainstTheAsOfDate() {
    Bond bond =
        new Bond(YieldReason.INCONSISTENT_SCHEDULE).flows(flow(INTEREST, "2026-02-05", "50"));
    String plain = "The published payment schedule has no future payments";

    assertThat(explain(bond)).isEqualTo(plain + ", although the bond has not yet matured.");
    bond.redemption = null;
    assertThat(explain(bond)).isEqualTo(plain + ".");
    // redeemed after settlement but before the date it is read on: never "not yet matured"
    bond.redemption = LocalDate.of(2027, 1, 5);
    bond.asOf = LocalDate.of(2027, 1, 10);
    assertFallback(bond);
    bond.settlement = null;
    assertFallback(bond);
  }

  @Test
  void statesMissingAmountsPrincipalAndShortRepayment() {
    Bond bond = new Bond(YieldReason.MISSING_FUTURE_AMOUNTS);

    assertThat(
            explain(bond.flows(flow(INTEREST, "2028-02-05", null), flow(FULL, "2029-02-05", null))))
        .isEqualTo(
            "The depository (NSDL) lists the payment dates but not the amounts, so we cannot work "
                + "out a yield without guessing.");
    assertThat(explain(bond.flows(flow(INTEREST, "2028-02-05", "100"))))
        .isEqualTo(
            "NSDL's schedule does not list the repayment of the bond's principal, so no yield can "
                + "be worked out.");
    assertThat(explain(bond.flows(flow(FULL, "2029-02-05", "100"))))
        .isEqualTo(
            "NSDL lists a repayment of only ₹100.00 on a bond with a face value of ₹1000.00, so "
                + "the repayment amount looks incomplete.");
    assertFallback(
        bond.flows(flow(INTEREST, "2028-02-05", null), flow(FULL, "2029-02-05", "1000")));
  }

  @Test
  void statesAmountsThatAreNotForOneBond() {
    assertThat(
            explain(
                new Bond(YieldReason.INCONSISTENT_SCHEDULE)
                    .flows(flow(FULL, "2029-02-05", "90000000"))))
        .isEqualTo(
            "NSDL's amounts do not look like amounts for one bond, so no yield can be worked out.");
  }

  @Test
  void statesInstalmentsOnlyWithPartialRedemption() {
    Bond bond = new Bond(YieldReason.INCONSISTENT_SCHEDULE);

    assertThat(
            explain(
                bond.flows(flow(PARTIAL, "2028-02-05", "300"), flow(PARTIAL, "2029-02-05", "300"))))
        .isEqualTo(
            "NSDL lists repayments of ₹600.00 in instalments on a bond with a face value of "
                + "₹1000.00. They do not match, so no yield can be worked out.");
    // no partial redemption at all: nothing was "listed in instalments"
    assertThat(explain(bond.flows(flow(INTEREST, "2028-02-05", "100"))))
        .isEqualTo(
            "NSDL's schedule does not show a final repayment of this bond, so no yield can be "
                + "worked out.");
    // one of them goes to the seller, so the kept total is not what NSDL lists
    assertThat(
            explain(
                bond.flows(
                    flow(PARTIAL, "2026-12-30", "2026-12-15", "300"),
                    flow(PARTIAL, "2029-02-05", "300"))))
        .doesNotContain("instalments");
  }

  @Test
  void statesPaymentsAfterAndFarFromTheFinalRepayment() {
    Bond bond = new Bond(YieldReason.INCONSISTENT_SCHEDULE);

    assertThat(
            explain(
                bond.flows(flow(FULL, "2029-02-05", "1000"), flow(INTEREST, "2029-08-05", "50"))))
        .isEqualTo(
            "NSDL's schedule has a payment dated after the bond's final repayment, so it cannot be "
                + "relied on.");
    assertThat(explain(bond.flows(flow(FULL, "2028-02-05", "1000"))))
        .isEqualTo(
            "NSDL's schedule ends on 5 Feb 2028, but the bond's repayment date is 5 Feb 2029, so "
                + "the payment dates cannot be relied on.");
  }

  @Test
  void statesInstalmentsThatDoNotAddUp() {
    Bond bond =
        new Bond(YieldReason.INCONSISTENT_SCHEDULE)
            .flows(flow(FULL, "2028-02-05", "1000"), flow(FULL, "2029-02-05", "1000"));

    assertThat(explain(bond))
        .isEqualTo(
            "NSDL's listed repayments do not add up to the bond's face value, so no yield can be "
                + "worked out.");
    bond.face = null;
    assertFallback(bond);
  }

  @Test
  void statesAnInterestAsLargeAsTheFaceValueUnlessCumulative() {
    Bond bond =
        new Bond(YieldReason.OUT_OF_RANGE)
            .flows(flow(INTEREST, "2027-02-05", "1000"), flow(FULL, "2029-02-05", "1000"))
            .price("100", "900", PriceBasis.DIRTY);

    assertThat(explain(bond)).startsWith("NSDL's schedule shows an interest payment as large as");
    // one payment at maturity: cumulative, so a large interest is expected
    Bond cumulative =
        new Bond(YieldReason.OUT_OF_RANGE)
            .flows(flow(INTEREST, "2029-02-05", "1500"), flow(FULL, "2029-02-05", "1000"))
            .price("100", "100", PriceBasis.DIRTY);
    assertThat(explain(cumulative)).doesNotContain("interest payment as large");
  }

  @Test
  void judgesAnIssueLevelScheduleOnOneBond() {
    Bond bond =
        new Bond(YieldReason.OUT_OF_RANGE)
            .flows(
                flow(INTEREST, "2027-02-05", "10000"),
                flow(INTEREST, "2028-02-05", "10000"),
                flow(INTEREST, "2029-02-05", "10000"),
                flow(FULL, "2029-02-05", "100000"))
            .price("100", "100", PriceBasis.DIRTY);

    assertThat(explain(bond))
        .isEqualTo(
            "The last trade (₹100.00 on 21 Dec 2026) is so far below the ₹1300.00 still to be "
                + "paid, worked out per bond from NSDL's schedule, that the yield would be above "
                + "50% a year, too extreme to be a reliable figure.");
  }

  @Test
  void statesNoInterestBondPricedAboveItsRepayment() {
    Bond bond =
        new Bond(YieldReason.OUT_OF_RANGE)
            .flows(flow(FULL, "2029-02-05", "1000"))
            .price("1500", "1500", PriceBasis.DIRTY);
    bond.coupon = null;

    assertThat(explain(bond))
        .isEqualTo(
            "NSDL lists no interest payments for this bond, and only ₹1000.00 still to be paid, "
                + "below its last traded price (₹1500.00 on 21 Dec 2026). The maturity amount "
                + "looks unpublished, so no yield can be worked out.");
  }

  @Test
  void statesEachPriceSentence() {
    Bond bond =
        new Bond(YieldReason.OUT_OF_RANGE)
            .flows(flow(INTEREST, "2029-02-05", "100"), flow(FULL, "2029-02-05", "1000"));

    assertThat(explain(bond.price("10", "20", PriceBasis.CLEAN)))
        .isEqualTo(
            "The last trade (₹10.00 on 21 Dec 2026) is so far below the ₹1100.00 NSDL's schedule "
                + "lists as still to be paid that the yield would be above 50% a year, too extreme "
                + "to be a reliable figure.");
    assertThat(explain(bond.price("1050", "1150", PriceBasis.CLEAN)))
        .isEqualTo(
            "The last traded price (₹1050.00 on 21 Dec 2026) plus the interest owed to the seller "
                + "is more than the ₹1100.00 NSDL's schedule lists as still to be paid,"
                + NEGATIVE);
    bond.source = PriceBasisSource.DEFAULT;
    assertThat(explain(bond))
        .isEqualTo(
            "The last traded price (₹1050.00 on 21 Dec 2026) may already include interest, but "
                + "the trading record cannot show that, so we do not show a yield.");
    assertThat(explain(bond.price("1100", "1200", PriceBasis.DIRTY)))
        .isEqualTo(
            "At the last traded price (₹1200.00 on 21 Dec 2026) you would pay more than the "
                + "₹1100.00 NSDL's schedule lists as still to be paid,"
                + NEGATIVE);
    assertFallback(bond.price("1100", "1100", PriceBasis.DIRTY));
    bond.dirty = null;
    assertFallback(bond);
  }

  @Test
  void addsTheSellerAndStoredRepair() {
    Bond bond =
        new Bond(YieldReason.OUT_OF_RANGE)
            .flows(
                flow(INTEREST, "2026-12-30", "2026-12-15", "100"),
                flow(INTEREST, "2027-12-30", "100"),
                flow(FULL, "2029-02-05", "1000"))
            .price("1300", "1300", PriceBasis.DIRTY);
    bond.repair =
        new ScheduleRepair(
            1,
            List.of(
                new ScheduleRepair.Adjustment(
                    LocalDate.of(2028, 12, 30),
                    ScheduleRepair.AdjustmentCode.MISSING_COUPON_ADDED,
                    null,
                    new BigDecimal("100"),
                    null,
                    null,
                    365,
                    new BigDecimal("10"))),
            null);

    assertThat(explain(bond))
        .contains(
            "the ₹1200.00 still to be paid, including interest we added from the bond's terms,")
        .endsWith(
            " so the yield worked out from these figures is negative, and we do not show it. The "
                + "next payment goes to the seller, not to you.");
  }

  @Test
  void readsTheSellerFromAnAddedCouponBeforeTheNextPublishedOne() {
    Bond bond =
        new Bond(YieldReason.OUT_OF_RANGE)
            .flows(flow(INTEREST, "2027-12-30", "100"), flow(FULL, "2029-02-05", "1000"))
            .price("1300", "1300", PriceBasis.DIRTY);
    bond.repair = addedCoupon(LocalDate.of(2026, 12, 30), LocalDate.of(2026, 12, 15));
    assertThat(explain(bond)).endsWith(" The next payment goes to the seller, not to you.");

    // the added coupon is the buyer's
    bond.repair = addedCoupon(LocalDate.of(2026, 12, 30), LocalDate.of(2026, 12, 28));
    assertThat(explain(bond)).doesNotContain("goes to the seller");
  }

  private static ScheduleRepair addedCoupon(LocalDate due, LocalDate recordDate) {
    return new ScheduleRepair(
        1,
        List.of(
            new ScheduleRepair.Adjustment(
                due,
                ScheduleRepair.AdjustmentCode.MISSING_COUPON_ADDED,
                null,
                new BigDecimal("100"),
                recordDate,
                null,
                365,
                new BigDecimal("10"))),
        null);
  }

  @Test
  void hasFallbackForEveryReasonAndUsesItWithoutData() {
    for (YieldReason reason : YieldReason.values()) {
      assertThat(NoYieldFallbacks.of(reason)).isNotBlank().doesNotContain("no positive yield");
    }
    assertFallback(new Bond(YieldReason.NO_PRICE));
    assertFallback(new Bond(YieldReason.OUT_OF_RANGE));
    // the build refuses: a payment dated after the repayment
    assertFallback(
        new Bond(YieldReason.OUT_OF_RANGE)
            .flows(flow(FULL, "2029-02-05", "1000"), flow(INTEREST, "2029-08-05", "50"))
            .price("100", "100", PriceBasis.DIRTY));
  }

  @Test
  void containsDefectAndWarnsWithoutAmounts() {
    Logger logger = (Logger) LoggerFactory.getLogger(NoYieldRules.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      NoYieldRules broken =
          new NoYieldRules(
              facts -> {
                throw new ArithmeticException("amount 12345");
              });

      assertThat(broken.explain(new Bond(YieldReason.MATURED).facts()))
          .isEqualTo(NoYieldFallbacks.of(YieldReason.MATURED));
    } finally {
      logger.detachAppender(appender);
    }
    assertThat(appender.list)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.getLevel()).isEqualTo(Level.WARN);
              assertThat(event.getFormattedMessage()).isEqualTo("No-yield reason failed");
              assertThat(event.getThrowableProxy()).isNull();
              assertThat(event.getKeyValuePairs())
                  .map(pair -> pair.key + "=" + pair.value)
                  .containsExactly(
                      "isin=INE002A08534",
                      "reason=MATURED",
                      "exceptionClass=java.lang.ArithmeticException");
            });
  }
}
