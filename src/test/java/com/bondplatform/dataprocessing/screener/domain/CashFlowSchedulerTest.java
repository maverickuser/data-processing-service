package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test case U-SCR-18, decision 0014: a bond's future payments from NSDL's scheduled list (LLD
 * section 20.12). The amounts follow the fixtures {@code INE0O7U07046} (partial redemptions that
 * include interest) and {@code INE831R08076} (interest and redemption on one date). Decision 0016
 * extends it with the table's {@link FaceValueAtAsOf} (LLD section 20.12 step 7).
 */
class CashFlowSchedulerTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-06-15");
  private static final Instant EARLY = Instant.parse("2026-01-01T00:00:00Z");
  private static final Instant LATER = Instant.parse("2026-02-01T00:00:00Z");

  @Test
  void partialRedemptionsSplitPrincipalFromInterestByFollowingTheFaceValue() {
    List<StoredCashFlow> flows =
        List.of(
            flow("Interest", "2026-05-02", "90.41", null),
            flow("Interest", "2026-06-02", "93.42", null),
            flow("Partial Redemption", "2026-07-02", "1340.41", "8750"),
            flow("Interest", "2026-08-02", "81.75", null),
            flow("Partial Redemption", "2026-10-02", "1329.11", "7500"),
            flow("Full Redemption", "2028-04-02", "7561.68", null));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("10000"), AS_OF, 1);

    assertThat(table.payments())
        .extracting(CashFlowTable.Payment::dueDate)
        .containsExactly(
            date("2026-07-02"), date("2026-08-02"), date("2026-10-02"), date("2028-04-02"));
    assertAmounts(table.payments().get(0).perBond(), "90.41", "1250", "1340.41");
    assertAmounts(table.payments().get(1).perBond(), "81.75", "0", "81.75");
    assertAmounts(table.payments().get(2).perBond(), "79.11", "1250", "1329.11");
    assertAmounts(table.payments().get(3).perBond(), "61.68", "7500", "7561.68");
    assertAmounts(table.totalPerBond(), "312.95", "10000", "10312.95");
  }

  @Test
  void interestAndRedemptionOnOneDateAreListedInterestFirst() {
    List<StoredCashFlow> flows =
        List.of(
            flow("Full Redemption", "2029-06-08", "1000000.0", null),
            flow("Interest", "2029-06-08", "88910.0", null),
            flow("Interest", "2028-06-10", "89400.0", null));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("1000000"), AS_OF, 1);

    assertThat(table.payments())
        .extracting(CashFlowTable.Payment::kind)
        .containsExactly(PaymentKind.INTEREST, PaymentKind.INTEREST, PaymentKind.FULL_REDEMPTION);
    assertAmounts(table.payments().get(2).perBond(), "0.0", "1000000", "1000000.0");
    assertAmounts(table.totalPerBond(), "178310.0", "1000000", "1178310.0");
  }

  @Test
  void quantityMultipliesEveryAmountAndTotalExactly() {
    List<StoredCashFlow> flows =
        List.of(
            flow("Interest", "2026-08-02", "81.75", null),
            flow("Full Redemption", "2027-08-02", "1010.01", null));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("1000"), AS_OF, 3);

    assertThat(table.quantity()).isEqualTo(3);
    assertAmounts(table.payments().get(0).forQuantity(), "245.25", "0", "245.25");
    assertAmounts(table.payments().get(1).forQuantity(), "30.03", "3000", "3030.03");
    assertAmounts(table.totalPerBond(), "91.76", "1000", "1091.76");
    assertAmounts(table.totalForQuantity(), "275.28", "3000", "3275.28");
  }

  @Test
  void paymentsOnOrBeforeTheAsOfDateAreLeftOutButStillMoveTheFaceValue() {
    List<StoredCashFlow> flows =
        List.of(
            flow("Partial Redemption", "2026-06-15", "5010", "5000"),
            flow("Full Redemption", "2026-12-15", "5100", null));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("10000"), AS_OF, 1);

    assertThat(table.payments()).hasSize(1);
    assertAmounts(table.payments().getFirst().perBond(), "100", "5000", "5100");
  }

  @Test
  void anEntryStoredAgainForOneEventAndDateCountsOnlyAsRecordedLast() {
    List<StoredCashFlow> flows =
        List.of(
            new StoredCashFlow(
                "Interest", date("2026-09-01"), null, new BigDecimal("50"), null, LATER),
            new StoredCashFlow(
                " INTEREST ", date("2026-09-01"), null, new BigDecimal("40"), null, EARLY));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("1000"), AS_OF, 1);

    assertThat(table.payments()).hasSize(1);
    assertAmounts(table.totalPerBond(), "50", "0", "50");
  }

  @Test
  void withoutFaceValueRedemptionKeepsItsTotalButHasNoSplitAndTotalsAreUnknown() {
    List<StoredCashFlow> flows =
        List.of(
            flow("Interest", "2026-09-01", "50", null),
            flow("Full Redemption", "2027-09-01", "1050", null));

    CashFlowTable table = CashFlowScheduler.schedule(flows, null, AS_OF, 2);

    assertAmounts(table.payments().get(1).perBond(), null, null, "1050");
    assertAmounts(table.totalPerBond(), null, null, "1100");
    assertAmounts(table.totalForQuantity(), null, null, "2200");
  }

  @Test
  void principalAboveTheAmountOrRisingFaceValueGivesNoSplit() {
    List<StoredCashFlow> flows =
        List.of(
            flow("Partial Redemption", "2026-09-01", "100", "500"),
            flow("Partial Redemption", "2026-10-01", "100", "600"));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("1000"), AS_OF, 1);

    assertAmounts(table.payments().get(0).perBond(), null, null, "100");
    assertAmounts(table.payments().get(1).perBond(), null, null, "100");
  }

  /** Review R3: a redemption stored again under a moved date repays nothing, so it has no split. */
  @Test
  void redemptionThatRepaysNothingAfterAnEarlierOneHasNoSplit() {
    List<StoredCashFlow> flows =
        List.of(
            flow("Partial Redemption", "2026-07-02", "1340.41", "8750"),
            flow("Partial Redemption", "2026-07-03", "1340.41", "8750"),
            flow("Full Redemption", "2027-07-02", "8800", null),
            flow("Full Redemption", "2027-07-03", "8800", null));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("10000"), AS_OF, 1);

    assertAmounts(table.payments().get(0).perBond(), "90.41", "1250", "1340.41");
    assertAmounts(table.payments().get(1).perBond(), null, null, "1340.41");
    assertAmounts(table.payments().get(2).perBond(), "50", "8750", "8800");
    assertAmounts(table.payments().get(3).perBond(), null, null, "8800");
    assertAmounts(table.totalPerBond(), null, null, "20280.82");
  }

  @Test
  void otherEventsAndMissingAmountsAndDatesAreHandledApart() {
    List<StoredCashFlow> flows = new ArrayList<>();
    flows.add(flow("Call Option", "2026-09-01", "10", null));
    flows.add(flow("Interest", "2026-10-01", null, null));
    flows.add(flow("Interest", null, "99", null));
    flows.add(flow(null, "2026-11-01", "5", null));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("1000"), AS_OF, 1);

    assertThat(table.payments())
        .extracting(CashFlowTable.Payment::kind)
        .containsExactly(PaymentKind.OTHER, PaymentKind.INTEREST, PaymentKind.OTHER);
    assertAmounts(table.payments().get(0).perBond(), null, null, "10");
    assertAmounts(table.payments().get(1).perBond(), null, null, null);
    assertAmounts(table.totalPerBond(), null, null, null);
  }

  @Test
  void bondWithoutFuturePaymentsHasEmptyTableWithZeroTotals() {
    CashFlowTable table = CashFlowScheduler.schedule(List.of(), null, AS_OF, 1);

    assertThat(table.payments()).isEmpty();
    assertAmounts(table.totalPerBond(), "0", "0", "0");
    assertAmounts(table.totalForQuantity(), "0", "0", "0");
  }

  @Test
  void faceValueAtAsOfFollowsThePartialRedemptionsDueOnOrBeforeTheAsOfDate() {
    List<StoredCashFlow> flows =
        List.of(
            flow("Interest", "2026-05-02", "90.41", null),
            flow("Partial Redemption", "2026-05-15", "1340.41", "8750.00"),
            flow("Interest", "2026-06-02", "93.42", null),
            flow("Partial Redemption", "2026-06-15", "1329.11", "7500.00"),
            flow("Partial Redemption", "2026-06-16", "1320.07", "6250"));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("10000"), AS_OF, 1);

    FaceValueAtAsOf atAsOf = table.faceValueAtAsOf();
    assertThat(atAsOf.partialValue()).isEqualTo(new BigDecimal("7500.00"));
    assertThat(atAsOf.lastPartialOn()).isEqualTo(AS_OF);
    assertThat(atAsOf.fullRedemptionOn()).isNull();
    assertThat(table.payments()).hasSize(1);
    assertAmounts(table.payments().getFirst().perBond(), "70.07", "1250", "1320.07");
  }

  @Test
  void fullRedemptionLeavesThePartialValueAndLaterPartialOneIsStillFollowed() {
    List<StoredCashFlow> flows =
        List.of(
            flow("Partial Redemption", "2026-03-01", "1100", "9000"),
            flow("Full Redemption", "2026-04-01", "9100", null),
            flow("Partial Redemption", "2026-05-01", "1100", "8000"),
            flow("Full Redemption", "2026-06-15", "8100", null),
            flow("Full Redemption", "2026-06-16", "8100", null));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("10000"), AS_OF, 1);

    assertThat(table.faceValueAtAsOf())
        .isEqualTo(
            new FaceValueAtAsOf(new BigDecimal("8000"), date("2026-05-01"), date("2026-06-15")));
    assertThat(table.payments())
        .extracting(CashFlowTable.Payment::dueDate)
        .containsExactly(date("2026-06-16"));
  }

  @Test
  void partialRedemptionWithoutOrWithNegativeNewFaceValueIsRecordedAsStoredWithoutThrowing() {
    CashFlowTable missing =
        CashFlowScheduler.schedule(
            List.of(
                flow("Partial Redemption", "2026-03-01", "1100", "9000"),
                flow("Partial Redemption", "2026-04-01", "1100", null)),
            null,
            AS_OF,
            1);
    CashFlowTable negative =
        CashFlowScheduler.schedule(
            List.of(flow("Partial Redemption", "2026-04-01", "1100", "-5")),
            new BigDecimal("10000"),
            AS_OF,
            1);

    assertThat(missing.faceValueAtAsOf())
        .isEqualTo(new FaceValueAtAsOf(null, date("2026-04-01"), null));
    assertThat(negative.faceValueAtAsOf())
        .isEqualTo(new FaceValueAtAsOf(new BigDecimal("-5"), date("2026-04-01"), null));
  }

  @Test
  void interestAndOtherPaymentsAndUndatedEntriesLeaveNoFaceValueAtAsOf() {
    List<StoredCashFlow> flows = new ArrayList<>();
    flows.add(flow("Interest", "2026-05-02", "90.41", null));
    flows.add(flow("Call Option", "2026-05-03", "10", "5"));
    flows.add(flow(null, "2026-05-04", null, null));
    flows.add(flow("Partial Redemption", null, "1100", "9000"));

    CashFlowTable table = CashFlowScheduler.schedule(flows, null, AS_OF, 1);

    assertThat(table.faceValueAtAsOf()).isEqualTo(FaceValueAtAsOf.NONE);
    assertThat(table.payments()).isEmpty();
  }

  @Test
  void anEntryStoredTwiceCountsOnceInTheFaceValueAtAsOfAsRecordedLast() {
    List<StoredCashFlow> flows =
        List.of(
            new StoredCashFlow(
                "Partial Redemption",
                date("2026-04-01"),
                null,
                new BigDecimal("1100"),
                new BigDecimal("9000"),
                LATER),
            new StoredCashFlow(
                "partial redemption ",
                date("2026-04-01"),
                null,
                new BigDecimal("1200"),
                new BigDecimal("8800"),
                EARLY));

    CashFlowTable table = CashFlowScheduler.schedule(flows, new BigDecimal("10000"), AS_OF, 1);

    assertThat(table.faceValueAtAsOf())
        .isEqualTo(new FaceValueAtAsOf(new BigDecimal("9000"), date("2026-04-01"), null));
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1, 10_001})
  void refusesQuantityOutsideOneToTenThousand(int quantity) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> CashFlowScheduler.schedule(List.of(), null, AS_OF, quantity));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new CashFlowTable(
                    quantity,
                    List.of(),
                    PaymentAmounts.ZERO,
                    PaymentAmounts.ZERO,
                    FaceValueAtAsOf.NONE));
  }

  /** Task D-1b: the shared rule is public and carries the record date. */
  @Test
  void latestPerEventKeepsTheLastRecordedEntryPerEventAndDateWithItsRecordDate() {
    StoredCashFlow stale =
        new StoredCashFlow(
            "Interest", date("2026-09-01"), date("2026-08-25"), new BigDecimal("40"), null, EARLY);
    StoredCashFlow current =
        new StoredCashFlow(
            " INTEREST ",
            date("2026-09-01"),
            date("2026-08-26"),
            new BigDecimal("50"),
            null,
            LATER);
    StoredCashFlow redemption = flow("Full Redemption", "2026-09-01", "1000", null);

    List<StoredCashFlow> latest =
        CashFlowScheduler.latestPerEvent(
            List.of(redemption, stale, current, flow("Interest", null, "1", null)));

    assertThat(latest).containsExactly(current, redemption);
    assertThat(latest.getFirst().recordDate()).isEqualTo(date("2026-08-26"));
    assertThat(redemption.recordDate()).isNull();
    assertThat(
            CashFlowScheduler.schedule(List.of(redemption, stale, current), null, AS_OF, 1)
                .payments())
        .hasSize(2);
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "NULL",
      value = {
        "Interest, INTEREST",
        "' interest ', INTEREST",
        "Partial Redemption, PARTIAL_REDEMPTION",
        "Full Redemption, FULL_REDEMPTION",
        "Redemption, FULL_REDEMPTION",
        "Maturity Redemption, FULL_REDEMPTION",
        "Put Option, OTHER",
        "NULL, OTHER"
      })
  void readsThePaymentKindOfAnEventType(@Nullable String eventType, PaymentKind kind) {
    assertThat(PaymentKind.of(eventType)).isEqualTo(kind);
  }

  private static StoredCashFlow flow(
      @Nullable String eventType,
      @Nullable String dueDate,
      @Nullable String amount,
      @Nullable String newFaceValue) {
    return new StoredCashFlow(
        eventType,
        dueDate == null ? null : date(dueDate),
        null,
        amount == null ? null : new BigDecimal(amount),
        newFaceValue == null ? null : new BigDecimal(newFaceValue),
        EARLY);
  }

  private static LocalDate date(String text) {
    return LocalDate.parse(text);
  }

  private static void assertAmounts(
      PaymentAmounts amounts,
      @Nullable String interest,
      @Nullable String principal,
      @Nullable String total) {
    assertDecimal(amounts.interest(), interest);
    assertDecimal(amounts.principal(), principal);
    assertDecimal(amounts.total(), total);
  }

  private static void assertDecimal(@Nullable BigDecimal actual, @Nullable String expected) {
    if (expected == null) {
      assertThat(actual).isNull();
    } else {
      assertThat(actual).isNotNull().isEqualByComparingTo(expected);
    }
  }
}
