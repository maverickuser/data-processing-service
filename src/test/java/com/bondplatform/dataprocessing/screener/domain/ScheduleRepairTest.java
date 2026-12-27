package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.Adjustment;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.AdjustmentCode;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.Mismatch;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.MismatchCode;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.Repayment;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.RepaymentCode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test cases U-SCR-60, U-SCR-61 and U-SCR-63 (decision 0038, LLD section 28.4) and U-SCR-75 and
 * U-SCR-76 (decision 0040, LLD section 30.4).
 */
class ScheduleRepairTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-12-25");
  private static final LocalDate DUE = LocalDate.parse("2029-02-05");

  @Test
  void storedFormKeepsAmountsAsExactStringsAndRoundTrips() {
    ScheduleRepair repair = repair(added("78.390", DUE));
    ScheduleRepair refused =
        new ScheduleRepair(
            2,
            List.of(),
            new Mismatch(MismatchCode.COUPON_AMOUNT, DUE, new BigDecimal("1.10"), null));

    assertThat(repair.toStored().toString()).contains("coupon=78.390", "published=null");
    assertThat(ScheduleRepair.fromStored(repair.toStored())).isEqualTo(repair);
    assertThat(ScheduleRepair.fromStored(refused.toStored())).isEqualTo(refused);
  }

  @ParameterizedTest
  @ValueSource(strings = {"frequency", "code", "coupon", "dueDate", "days", "rate"})
  void storedFormWithoutMemberIsUnreadable(String member) {
    Map<String, Object> stored = new LinkedHashMap<>(repair(added("1", DUE)).toStored());
    Map<Object, Object> entry = new LinkedHashMap<>(firstEntry(repair(added("1", DUE))));
    entry.remove(member);
    stored.put("adjustments", List.of(entry));
    stored.remove(member);

    assertThatThrownBy(() -> ScheduleRepair.fromStored(stored))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "code=UNKNOWN",
        "coupon=1e9",
        "coupon=#number",
        "dueDate=tomorrow",
        "published=#number"
      })
  void storedFormWithWrongValueIsUnreadable(String change) {
    String[] parts = change.split("=", 2);
    Map<Object, Object> entry = new LinkedHashMap<>(firstEntry(repair(added("1", DUE))));
    entry.put(parts[0], parts[1].equals("#number") ? 1 : parts[1]);

    assertThatThrownBy(
            () ->
                ScheduleRepair.fromStored(
                    Map.of("frequency", 1, "adjustments", List.of((Object) entry))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> ScheduleRepair.fromStored(Map.of("frequency", 1, "adjustments", List.of("x"))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void holdsExactlyOneOutcomeAndTheValuesOfItsText() {
    assertThatThrownBy(() -> new ScheduleRepair(1, List.of(), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Mismatch(MismatchCode.COUPON_AMOUNT, DUE, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> adjustment(AdjustmentCode.FINAL_COUPON_PRORATED, null, "1", DUE))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void wordsEveryAdjustment() {
    assertThat(ScheduleNote.of(repair(added("78.39", DUE)), AS_OF).text())
        .isEqualTo(
            "NSDL lists no interest for 6 Feb 2028 to 5 Feb 2029. The bond's terms (7.8% a year)"
                + " give ₹78.39 for these 365 days, so we added it.");
    Adjustment missing = adjustment(AdjustmentCode.MISSING_COUPON_ADDED, null, "5", DUE);
    assertThat(ScheduleNote.of(repair(missing), AS_OF))
        .isEqualTo(
            new ScheduleNote(
                ScheduleNote.Status.REPAIRED,
                "Schedule repaired",
                "NSDL's schedule skips the annual interest due around 5 Feb 2029. We added ₹5.00"
                    + " from the bond's terms."));
    assertThat(ScheduleNote.of(repair(missing), DUE).text())
        .isEqualTo(
            "NSDL's schedule skips the interest due around 5 Feb 2029. We counted it when working"
                + " out accrued interest.");
    Adjustment prorated = adjustment(AdjustmentCode.FINAL_COUPON_PRORATED, "73.80", "3.63", DUE);
    assertThat(ScheduleNote.of(repair(missing, prorated), AS_OF).text())
        .contains("terms. NSDL lists ₹73.80, a full period's interest, for only 365 days.")
        .endsWith("The terms give ₹3.63, which we use.");
  }

  @ParameterizedTest
  @EnumSource(MismatchCode.class)
  void wordsEveryMismatchWithItsDate(MismatchCode code) {
    for (int frequency : new int[] {1, 2, 4, 12}) {
      ScheduleNote note =
          ScheduleNote.of(
              new ScheduleRepair(
                  frequency, List.of(), new Mismatch(code, DUE, BigDecimal.ONE, null)),
              AS_OF);

      assertThat(note.status()).isEqualTo(ScheduleNote.Status.MISMATCH);
      assertThat(note.title()).isEqualTo("Schedule differs from the bond's terms");
      assertThat(note.text()).contains("5 Feb 2029").endsWith("No yield is shown.");
    }
  }

  @Test
  void correctedCouponInsideTheRedemptionChangesItsInterestAndTotalsOnly() {
    CashFlowTable published = table(payment(DUE, PaymentKind.FULL_REDEMPTION, "73.80", "1000"));

    CashFlowTable table =
        RepairedCashFlows.apply(
            published,
            repair(adjustment(AdjustmentCode.FINAL_COUPON_PRORATED, "73.80", "3.63", DUE)),
            AS_OF);

    CashFlowTable.Payment row = table.payments().getFirst();
    assertThat(row.perBond()).isEqualTo(amounts("3.63", "1000", "1003.63"));
    assertThat(row.forQuantity().total()).isEqualByComparingTo("2007.26");
    assertThat(table.totalPerBond().total()).isEqualByComparingTo("1003.63");
    assertThat(table.totalForQuantity().total()).isEqualByComparingTo("2007.26");
    assertThat(Objects.requireNonNull(row.repair()).type()).isEqualTo(PaymentRepair.Type.CORRECTED);
    assertThat(Objects.requireNonNull(row.repair()).publishedInterest())
        .isEqualByComparingTo("73.80");
  }

  @Test
  void addedCouponTakesTheInterestOrRedemptionRowOrItsOwn() {
    LocalDate earlier = DUE.minusYears(1);
    CashFlowTable published =
        table(
            payment(DUE, PaymentKind.FULL_REDEMPTION, "0", "1000"),
            payment(DUE.plusDays(1), PaymentKind.INTEREST, "0", "0"));

    CashFlowTable table =
        RepairedCashFlows.apply(
            published,
            repair(added("78", DUE), added("2", DUE.plusDays(1)), added("78", earlier)),
            AS_OF);

    assertThat(table.payments())
        .extracting(CashFlowTable.Payment::dueDate, row -> String.valueOf(row.perBond().total()))
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(earlier, "78"),
            org.assertj.core.groups.Tuple.tuple(DUE, "1078"),
            org.assertj.core.groups.Tuple.tuple(DUE.plusDays(1), "2"));
    assertThat(table.payments())
        .allMatch(row -> Objects.requireNonNull(row.repair()).publishedInterest() == null);
    assertThat(table.totalPerBond().total()).isEqualByComparingTo("1158");
  }

  @Test
  void rowWithoutAmountTakesTheCouponOnlyWhenItIsInterest() {
    CashFlowTable published =
        table(
            new CashFlowTable.Payment(
                DUE,
                PaymentKind.INTEREST,
                new PaymentAmounts(null, null, null),
                new PaymentAmounts(null, null, null)));
    CashFlowTable redemption =
        table(
            new CashFlowTable.Payment(
                DUE,
                PaymentKind.FULL_REDEMPTION,
                new PaymentAmounts(null, null, null),
                new PaymentAmounts(null, null, null)));

    assertThat(
            RepairedCashFlows.apply(published, repair(added("4", DUE)), AS_OF)
                .totalPerBond()
                .total())
        .isEqualByComparingTo("4");
    assertThat(
            RepairedCashFlows.apply(redemption, repair(added("4", DUE)), AS_OF)
                .totalPerBond()
                .total())
        .isNull();
  }

  @Test
  void noRepairAndPastAdjustmentsLeaveTheTableAlone() {
    CashFlowTable published = table(payment(DUE, PaymentKind.INTEREST, "5", "0"));

    assertThat(RepairedCashFlows.apply(published, null, AS_OF)).isSameAs(published);
    assertThat(RepairedCashFlows.apply(published, repair(added("78", AS_OF)), AS_OF))
        .isSameAs(published);
  }

  @Test
  void storedRepaymentKeepsItsAmountsExactlyAndRoundTrips() {
    ScheduleRepair matured = derived(RepaymentCode.PRINCIPAL_AT_MATURITY, "100000.00", null);
    ScheduleRepair inInterest = derived(RepaymentCode.PRINCIPAL_IN_INTEREST, "1000", "1078.50");

    assertThat(matured.toStored().toString())
        .contains("principal=100000.00", "published=null", "rate=7.80")
        .doesNotContain("adjustments", "mismatch");
    assertThat(ScheduleRepair.fromStored(matured.toStored())).isEqualTo(matured);
    assertThat(ScheduleRepair.fromStored(inInterest.toStored())).isEqualTo(inInterest);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "dueDate",
        "code",
        "principal",
        "rate",
        "code=UNKNOWN",
        "principal=0",
        "principal=1e3",
        "published=999",
        "published"
      })
  void storedRepaymentMissingOrWrongInOneMemberIsUnreadable(String change) {
    Map<String, Object> stored =
        new LinkedHashMap<>(
            derived(RepaymentCode.PRINCIPAL_IN_INTEREST, "1000", "1078").toStored());
    Map<Object, Object> members =
        new LinkedHashMap<>((Map<?, ?>) Objects.requireNonNull(stored.get("repayment")));
    String[] parts = change.split("=", 2);
    if (parts.length == 1) {
      members.remove(parts[0]);
    } else {
      members.put(parts[0], parts[1]);
    }
    stored.put("repayment", members);

    assertThatThrownBy(() -> ScheduleRepair.fromStored(stored))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void repaymentBesideAnotherOutcomeIsUnreadable() {
    Map<String, Object> stored =
        new LinkedHashMap<>(derived(RepaymentCode.PRINCIPAL_AT_MATURITY, "1000", null).toStored());
    stored.put("adjustments", repair(added("1", DUE)).toStored().get("adjustments"));

    assertThatThrownBy(() -> ScheduleRepair.fromStored(stored))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void wordsBothDerivedRepayments() {
    assertThat(ScheduleNote.of(derived(RepaymentCode.PRINCIPAL_AT_MATURITY, "100000", null), AS_OF))
        .isEqualTo(
            new ScheduleNote(
                ScheduleNote.Status.REPAIRED,
                "Repayment worked out",
                "NSDL does not publish the repayment of this bond. Its interest is 7.8% a"
                    + " year on the full ₹100000.00, so we take ₹100000.00 as repaid on"
                    + " 5 Feb 2029."));
    assertThat(
            ScheduleNote.of(derived(RepaymentCode.PRINCIPAL_IN_INTEREST, "1000", "1078"), AS_OF)
                .text())
        .isEqualTo(
            "NSDL lists the principal inside the last interest payment. Showing ₹1000.00 of it"
                + " as repayment leaves interest at 7.8% a year on ₹1000.00, to within 2 paise.");
  }

  @Test
  void missingRepaymentIsAddedOnItsOwnRowBesideTheCoupon() {
    CashFlowTable table =
        RepairedCashFlows.apply(
            table(payment(DUE, PaymentKind.INTEREST, "78", "0")),
            derived(RepaymentCode.PRINCIPAL_AT_MATURITY, "1000", null),
            AS_OF);

    assertThat(table.payments())
        .extracting(CashFlowTable.Payment::kind, CashFlowTable.Payment::perBond)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(PaymentKind.INTEREST, amounts("78", "0", "78")),
            org.assertj.core.groups.Tuple.tuple(
                PaymentKind.FULL_REDEMPTION, amounts("0", "1000", "1000")));
    assertThat(table.payments().getFirst().repair()).isNull();
    assertThat(table.payments().get(1).repair())
        .isEqualTo(
            new PaymentRepair(
                PaymentRepair.Type.ADDED,
                null,
                "Repayment worked out from the interest; NSDL publishes no principal here."));
    assertThat(table.totalPerBond()).isEqualTo(amounts("78", "1000", "1078"));
    assertThat(table.totalForQuantity().total()).isEqualByComparingTo("2156");
  }

  @Test
  void couponOnTheRepaymentRowShowsAsInterestUnlessTheInterestRowListsIt() {
    ScheduleRepair derived = derived(RepaymentCode.PRINCIPAL_AT_MATURITY, "1000", "3.63");
    CashFlowTable.Payment coupon = unsplit(PaymentKind.FULL_REDEMPTION, "3.63");

    CashFlowTable alone = RepairedCashFlows.apply(table(coupon), derived, AS_OF);
    CashFlowTable beside =
        RepairedCashFlows.apply(
            table(payment(DUE, PaymentKind.INTEREST, "3.63", "0"), coupon), derived, AS_OF);
    CashFlowTable blank =
        RepairedCashFlows.apply(table(unsplit(PaymentKind.FULL_REDEMPTION, null)), derived, AS_OF);

    assertThat(alone.payments().getFirst().perBond()).isEqualTo(amounts("3.63", "1000", "1003.63"));
    assertThat(alone.totalPerBond().total()).isEqualByComparingTo("1003.63");
    assertThat(beside.payments().get(1).perBond()).isEqualTo(amounts("0", "1000", "1000"));
    assertThat(beside.totalPerBond().total()).isEqualByComparingTo("1003.63");
    assertThat(blank.payments().getFirst().perBond()).isEqualTo(amounts("0", "1000", "1000"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"999.50", "1000.50"})
  void listedRepaymentWithinOneRupeeIsCorrectedAndSaidToBeListed(String listed) {
    ScheduleRepair derived = derived(RepaymentCode.PRINCIPAL_AT_MATURITY, "1000", listed);
    // As the scheduler leaves it: split only when the amount reaches the face value
    CashFlowTable.Payment published =
        new BigDecimal(listed).compareTo(new BigDecimal("1000")) < 0
            ? unsplit(PaymentKind.FULL_REDEMPTION, listed)
            : payment(DUE, PaymentKind.FULL_REDEMPTION, "0.50", "1000");

    CashFlowTable.Payment row =
        RepairedCashFlows.apply(table(published), derived, AS_OF).payments().getFirst();

    assertThat(row.perBond()).isEqualTo(amounts("0", "1000", "1000"));
    assertThat(row.repair())
        .isEqualTo(
            new PaymentRepair(
                PaymentRepair.Type.CORRECTED,
                null,
                "Repayment worked out from the interest; NSDL lists ₹"
                    + listed
                    + " here, and we show ₹1000.00."));
    assertThat(ScheduleNote.of(derived, AS_OF).text())
        .isEqualTo(
            "NSDL lists ₹"
                + listed
                + " for the repayment of this bond. Its interest is 7.8% a year on the full"
                + " ₹1000.00, so we take ₹1000.00 as repaid on 5 Feb 2029.");
  }

  @Test
  void principalInsideInterestMovesOutOfItAndIsNotListedTwice() {
    ScheduleRepair derived = derived(RepaymentCode.PRINCIPAL_IN_INTEREST, "1000", "1078");
    CashFlowTable.Payment last = payment(DUE, PaymentKind.INTEREST, "1078", "0");

    for (CashFlowTable published :
        List.of(table(last), table(last, unsplit(PaymentKind.FULL_REDEMPTION, null)))) {
      CashFlowTable table = RepairedCashFlows.apply(published, derived, AS_OF);

      CashFlowTable.Payment row = table.payments().getFirst();
      assertThat(table.payments()).hasSize(1);
      assertThat(row.kind()).isEqualTo(PaymentKind.INTEREST);
      assertThat(row.perBond()).isEqualTo(amounts("78", "1000", "1078"));
      assertThat(table.totalPerBond()).isEqualTo(amounts("78", "1000", "1078"));
      assertThat(row.repair())
          .isEqualTo(
              new PaymentRepair(
                  PaymentRepair.Type.CORRECTED,
                  new BigDecimal("1078"),
                  "₹1000.00 of this payment is principal, not interest."));
    }
  }

  @Test
  void repaymentNotAfterTheAsOfDateLeavesTheTableAlone() {
    CashFlowTable published = table(payment(DUE, PaymentKind.INTEREST, "5", "0"));

    assertThat(
            RepairedCashFlows.apply(
                published, derived(RepaymentCode.PRINCIPAL_AT_MATURITY, "1000", null), DUE))
        .isSameAs(published);
  }

  private static ScheduleRepair derived(
      RepaymentCode code, String principal, @Nullable String published) {
    return new ScheduleRepair(
        1,
        List.of(),
        null,
        new Repayment(
            DUE,
            code,
            new BigDecimal(principal),
            published == null ? null : new BigDecimal(published),
            new BigDecimal("7.80")));
  }

  /** A row as the scheduler leaves one whose principal cannot be split out. */
  private static CashFlowTable.Payment unsplit(PaymentKind kind, @Nullable String total) {
    PaymentAmounts amounts =
        new PaymentAmounts(null, null, total == null ? null : new BigDecimal(total));
    return new CashFlowTable.Payment(DUE, kind, amounts, amounts.times(java.math.BigInteger.TWO));
  }

  private static Map<?, ?> firstEntry(ScheduleRepair repair) {
    return (Map<?, ?>)
        ((List<?>) Objects.requireNonNull(repair.toStored().get("adjustments"))).getFirst();
  }

  private static ScheduleRepair repair(Adjustment... adjustments) {
    return new ScheduleRepair(1, List.of(adjustments), null);
  }

  private static Adjustment added(String coupon, LocalDate due) {
    return adjustment(AdjustmentCode.FINAL_COUPON_ADDED, null, coupon, due);
  }

  private static Adjustment adjustment(
      AdjustmentCode code, @Nullable String published, String coupon, LocalDate due) {
    return new Adjustment(
        due,
        code,
        published == null ? null : new BigDecimal(published),
        new BigDecimal(coupon),
        null,
        LocalDate.parse("2028-02-06"),
        365,
        new BigDecimal("7.80"));
  }

  private static PaymentAmounts amounts(String interest, String principal, String total) {
    return new PaymentAmounts(
        new BigDecimal(interest), new BigDecimal(principal), new BigDecimal(total));
  }

  private static CashFlowTable.Payment payment(
      LocalDate due, PaymentKind kind, String interest, String principal) {
    PaymentAmounts amounts =
        amounts(
            interest,
            principal,
            new BigDecimal(interest).add(new BigDecimal(principal)).toString());
    return new CashFlowTable.Payment(due, kind, amounts, amounts.times(java.math.BigInteger.TWO));
  }

  private static CashFlowTable table(CashFlowTable.Payment... payments) {
    PaymentAmounts total = PaymentAmounts.ZERO;
    for (CashFlowTable.Payment payment : payments) {
      total = total.plus(payment.perBond());
    }
    return new CashFlowTable(
        2, List.of(payments), total, total.times(java.math.BigInteger.TWO), FaceValueAtAsOf.NONE);
  }
}
