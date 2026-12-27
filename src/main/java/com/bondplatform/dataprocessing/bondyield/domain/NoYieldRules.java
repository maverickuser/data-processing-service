package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.NoYieldExplainer;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFacts;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.ScheduleNote;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The ordered rules of LLD section 29.2 (decision 0039): the first that the stored data proves
 * words why a bond has no yield, otherwise the reason's fallback. Every sentence must be true from
 * what its rule reads. Reads the same resolved, scaled payments as the calculation. Pure but for
 * the warning on a defect.
 */
public final class NoYieldRules implements NoYieldExplainer {

  private static final Logger LOG = LoggerFactory.getLogger(NoYieldRules.class);
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("d MMM uuuu", Locale.US);
  private static final BigDecimal HALF = new BigDecimal("0.5");
  private static final BigDecimal FIVE = new BigDecimal("5");
  private static final BigDecimal INSTALMENT_LIMIT = new BigDecimal("1.25");
  private static final BigDecimal TOLERANCE_PER_PARTIAL = new BigDecimal("0.01");
  private static final int PERPETUAL_YEAR = 9999;
  private static final int LAST_REAL_YEAR = 2100;
  private static final int LONGEST_EXACT_SCALE = 4;
  private static final String SELLER = " The next payment goes to the seller, not to you.";

  private final Function<NoYieldFacts, Optional<String>> rules;

  /** Creates the rules. */
  public NoYieldRules() {
    this.rules = NoYieldRules::apply;
  }

  /** Replaces the rules, to prove that a defect in them is contained. */
  NoYieldRules(Function<NoYieldFacts, Optional<String>> rules) {
    this.rules = rules;
  }

  @Override
  public String explain(NoYieldFacts facts) {
    try {
      return rules.apply(facts).orElseGet(() -> NoYieldFallbacks.of(facts.reason()));
    } catch (RuntimeException failure) {
      // Never amounts, and never the message, which may quote them
      LOG.atWarn()
          .addKeyValue("isin", facts.isin().value())
          .addKeyValue("reason", facts.reason().name())
          .addKeyValue("exceptionClass", failure.getClass().getName())
          .log("No-yield reason failed");
      return NoYieldFallbacks.of(facts.reason());
    }
  }

  private static Optional<String> apply(NoYieldFacts facts) {
    return switch (facts.reason()) {
      case SCHEDULE_DIFFERS_FROM_TERMS -> mismatch(facts);
      case MATURED -> matured(facts);
      case NO_CASH_FLOWS ->
          perpetual(facts)
              .or(() -> arrivedLater(facts))
              .or(
                  () ->
                      Optional.of(
                          facts.nsdlRecordStored()
                              ? "The depository (NSDL) has not published a payment schedule for "
                                  + "this bond."
                              : "We do not have this bond's details from the depository (NSDL) "
                                  + "yet, so a yield can't be worked out."));
      case MISSING_FUTURE_AMOUNTS, INCONSISTENT_SCHEDULE, OUT_OF_RANGE ->
          perpetual(facts).or(() -> schedule(facts));
      default -> Optional.empty();
    };
  }

  private static Optional<String> mismatch(NoYieldFacts facts) {
    ScheduleRepair repair = facts.scheduleRepair();
    return repair == null || repair.mismatch() == null
        ? Optional.empty()
        : Optional.of(ScheduleNote.of(repair, facts.asOfDate()).text());
  }

  /** The record found no schedule, but dated payments are stored now. */
  private static Optional<String> arrivedLater(NoYieldFacts facts) {
    return facts.datedFlowStored()
        ? Optional.of(
            "NSDL's payment schedule for this bond arrived after the yield was last worked out, "
                + "so there is no yield yet.")
        : Optional.empty();
  }

  private static Optional<String> perpetual(NoYieldFacts facts) {
    String text = facts.perpetualText();
    LocalDate redemption = facts.redemptionDate();
    boolean perpetual =
        (text != null && text.strip().equalsIgnoreCase("Yes"))
            || (redemption != null && redemption.getYear() == PERPETUAL_YEAR);
    // a real repayment date is shown on the page, so "no fixed repayment date" would contradict it
    boolean dated = redemption != null && redemption.getYear() <= LAST_REAL_YEAR;
    return perpetual && !dated
        ? Optional.of(
            "This is a perpetual bond with no fixed repayment date, so a yield to maturity does "
                + "not exist.")
        : Optional.empty();
  }

  /** Rule 5: every payment after settlement goes to the seller, the repayment among them. */
  private static Optional<String> matured(NoYieldFacts facts) {
    LocalDate settlement = facts.settlementDate();
    LocalDate redemption = facts.redemptionDate();
    if (settlement == null
        || redemption == null
        || !redemption.isAfter(settlement)
        || !redemption.isAfter(facts.asOfDate())) {
      return Optional.empty();
    }
    ResolvedPayments resolved = ResolvedPayments.of(facts.cashFlows());
    boolean repaysToSeller =
        resolved.keptAfter(settlement).isEmpty()
            && resolved.dueAfter(settlement).stream()
                .anyMatch(
                    flow ->
                        isRedemption(flow)
                            && daysApart(
                                flow,
                                redemption,
                                ScheduleRules.STANDARD.redemptionToleranceDays()));
    return repaysToSeller
        ? Optional.of(
            ("This bond repays on %s and the cut-off date to receive that payment has passed, so "
                    + "a new buyer gets no payments.")
                .formatted(date(redemption)))
        : Optional.empty();
  }

  private static boolean daysApart(StoredCashFlow flow, LocalDate redemption, long tolerance) {
    return Math.abs(ChronoUnit.DAYS.between(due(flow), redemption)) <= tolerance;
  }

  /** What rules 6 to 22 read: the calculation's payments at the record's settlement date. */
  private record Schedule(
      NoYieldFacts facts,
      YieldInputs inputs,
      LocalDate settlement,
      ResolvedPayments day,
      boolean cumulative,
      List<StoredCashFlow> due,
      List<StoredCashFlow> kept,
      @Nullable BigDecimal face,
      ScheduleRules rules,
      Optional<YieldCashFlows> built) {}

  private static Optional<String> schedule(NoYieldFacts facts) {
    LocalDate settlement = facts.settlementDate();
    if (settlement == null) {
      return Optional.empty();
    }
    ResolvedPayments resolved = ResolvedPayments.of(facts.cashFlows());
    if (resolved.payments().isEmpty()) {
      return Optional.empty();
    }
    BigDecimal percent = facts.couponRatePercent();
    YieldInputs inputs =
        new YieldInputs(
            facts.cashFlows(),
            facts.allotmentDate(),
            facts.redemptionDate(),
            percent == null ? null : percent.movePointLeft(2));
    YieldCashFlows.Checked pass = passOf(facts, inputs, resolved, settlement);
    AccrualTimeline timeline = AccrualTimeline.of(inputs, pass.day(), pass.rules());
    ResolvedPayments day =
        timeline
            .scaleAt(settlement, facts.faceValue())
            .map(pass.day()::scaledBy)
            .orElse(pass.day());
    BigDecimal face = facts.faceValue();
    Schedule schedule =
        new Schedule(
            facts,
            inputs,
            settlement,
            day,
            pass.day().coupons().isEmpty() || timeline.cumulativeAt(settlement),
            day.dueAfter(settlement),
            day.keptAfter(settlement),
            face != null && face.signum() > 0 ? face : null,
            pass.rules(),
            Optional.of(pass.flows()).filter(flows -> flows.reason() == null));
    if (schedule.due().isEmpty() && facts.reason() != YieldReason.OUT_OF_RANGE) {
      return noFuturePayments(schedule);
    }
    if (schedule.kept().isEmpty() || onlyFinalInterestIsLarge(schedule)) {
      return Optional.empty();
    }
    return largeInterest(schedule)
        .or(
            () ->
                switch (facts.reason()) {
                  case MISSING_FUTURE_AMOUNTS -> missingAmounts(schedule);
                  case INCONSISTENT_SCHEDULE -> inconsistent(schedule);
                  default -> outOfRange(schedule);
                });
  }

  /**
   * The payments and limits of the pass that gave the record's reason (LLD section 30.7). For
   * {@code OUT_OF_RANGE} they are those the figures were built on, a stored derived repayment
   * included; for a refusal, the second pass's when it gives that same reason; otherwise the
   * standard pass's, on the payments as published.
   */
  private static YieldCashFlows.Checked passOf(
      NoYieldFacts facts, YieldInputs inputs, ResolvedPayments resolved, LocalDate settlement) {
    BigDecimal close = buildClose(facts);
    YieldPrices prices =
        new YieldPrices(
            facts.isin(), facts.priceDate(), "BSE", close, facts.faceValue(), null, null);
    ScheduleRepair repair = facts.scheduleRepair();
    ScheduleRepair.Repayment repayment = repair == null ? null : repair.repayment();
    if (facts.reason() == YieldReason.OUT_OF_RANGE && repayment != null) {
      return DerivedPayments.build(
          inputs,
          resolved,
          prices,
          settlement,
          repayment,
          DerivedPayments.finalCouponOf(resolved, repayment));
    }
    YieldCashFlows.Checked passes =
        YieldCashFlows.twoPass(inputs, resolved, prices, settlement, close);
    boolean gaveIt =
        facts.reason() == YieldReason.OUT_OF_RANGE
            ? passes.flows().reason() == null
            : passes.flows().reason() == facts.reason();
    return gaveIt
        ? passes
        : new YieldCashFlows.Checked(passes.flows(), resolved, ScheduleRules.STANDARD);
  }

  /** The close the record was built at: its clean price on a clean basis, else its dirty one. */
  private static @Nullable BigDecimal buildClose(NoYieldFacts facts) {
    return facts.priceBasis() == PriceBasis.CLEAN ? facts.cleanPrice() : facts.dirtyPrice();
  }

  /** Rules 6 and 7. */
  private static Optional<String> noFuturePayments(Schedule schedule) {
    LocalDate asOfDate = schedule.facts().asOfDate();
    if (!schedule.day().dueAfter(asOfDate).isEmpty()) {
      return Optional.empty();
    }
    LocalDate redemption = schedule.facts().redemptionDate();
    if (redemption == null) {
      return Optional.of("The published payment schedule has no future payments.");
    }
    return redemption.isAfter(asOfDate)
        ? Optional.of(
            "The published payment schedule has no future payments, although the bond has not yet "
                + "matured.")
        : Optional.empty();
  }

  /** The kept interest amounts as large as the face value, of a bond that is not cumulative. */
  private static List<StoredCashFlow> largeInterests(Schedule schedule) {
    BigDecimal face = schedule.face();
    if (schedule.cumulative() || face == null) {
      return List.of();
    }
    return ofKind(schedule.kept(), PaymentKind.INTEREST).stream()
        .filter(flow -> flow.amount() != null && flow.amount().compareTo(face) >= 0)
        .toList();
  }

  /**
   * Whether the only large interest is paid with the last payment at the redemption date: it may be
   * the interest of the whole term, so nothing is claimed.
   */
  private static boolean onlyFinalInterestIsLarge(Schedule schedule) {
    List<StoredCashFlow> large = largeInterests(schedule);
    LocalDate redemption = schedule.facts().redemptionDate();
    if (large.isEmpty() || redemption == null) {
      return false;
    }
    LocalDate last = due(schedule.kept().getLast());
    return large.stream().allMatch(flow -> due(flow).equals(last))
        && daysApart(large.getFirst(), redemption, schedule.rules().redemptionToleranceDays());
  }

  /** Rule 8. */
  private static Optional<String> largeInterest(Schedule schedule) {
    return !largeInterests(schedule).isEmpty()
        ? Optional.of(
            "NSDL's schedule shows an interest payment as large as the bond's face value, which "
                + "cannot be right, so no yield can be worked out.")
        : Optional.empty();
  }

  /** Rules 9 to 11. */
  private static Optional<String> missingAmounts(Schedule schedule) {
    List<StoredCashFlow> kept = schedule.kept();
    if (kept.stream().allMatch(flow -> flow.amount() == null)) {
      return Optional.of(
          "The depository (NSDL) lists the payment dates but not the amounts, so we cannot work "
              + "out a yield without guessing.");
    }
    if (schedule.due().stream().noneMatch(NoYieldRules::isRedemption)) {
      return Optional.of(
          "NSDL's schedule does not list the repayment of the bond's principal, so no yield can "
              + "be worked out.");
    }
    BigDecimal face = schedule.face();
    if (face == null || kept.stream().anyMatch(flow -> flow.amount() == null)) {
      return Optional.empty();
    }
    BigDecimal redeemed = redeemed(kept);
    return redeemed.compareTo(face.multiply(HALF)) < 0
        ? Optional.of(
            ("NSDL lists a repayment of only %s on a bond with a face value of %s, so the "
                    + "repayment amount looks incomplete.")
                .formatted(rupees(redeemed), rupees(face)))
        : Optional.empty();
  }

  /** Rules 12 to 17. */
  private static Optional<String> inconsistent(Schedule schedule) {
    List<StoredCashFlow> kept = schedule.kept();
    BigDecimal face = schedule.face();
    BigDecimal redeemed = redeemed(kept);
    if (face != null && redeemed.compareTo(face.multiply(FIVE)) > 0) {
      return Optional.of(
          "NSDL's amounts do not look like amounts for one bond, so no yield can be worked out.");
    }
    List<StoredCashFlow> fulls = ofKind(kept, PaymentKind.FULL_REDEMPTION);
    if (fulls.isEmpty() && instalmentsMiss(schedule)) {
      return Optional.of(
          ("NSDL lists repayments of %s in instalments on a bond with a face value of %s. They do "
                  + "not match, so no yield can be worked out.")
              .formatted(rupees(redeemed), rupees(Objects.requireNonNull(face))));
    }
    FinalRedemption last = schedule.day().finalRedemption();
    boolean promoted =
        fulls.isEmpty()
            && last != null
            && last.partialConfirmedBy(kept, face, schedule.day().exemptionFinalRedemption());
    if (fulls.isEmpty() && !promoted) {
      return noFinalRepaymentIsProven(schedule)
          ? Optional.of(
              "NSDL's schedule does not show a final repayment of this bond, so no yield can be "
                  + "worked out.")
          : Optional.empty();
    }
    LocalDate finalDate = promoted ? Objects.requireNonNull(last).dueDate() : due(fulls.getLast());
    if (kept.stream().anyMatch(flow -> due(flow).isAfter(finalDate))) {
      return Optional.of(
          "NSDL's schedule has a payment dated after the bond's final repayment, so it cannot be "
              + "relied on.");
    }
    LocalDate redemption = schedule.facts().redemptionDate();
    if (redemption != null
        && Math.abs(ChronoUnit.DAYS.between(finalDate, redemption))
            > schedule.rules().redemptionToleranceDays()) {
      return Optional.of(
          ("NSDL's schedule ends on %s, but the bond's repayment date is %s, so the payment dates "
                  + "cannot be relied on.")
              .formatted(date(finalDate), date(redemption)));
    }
    return face != null && instalmentsFail(fulls, redeemed, face)
        ? Optional.of(
            "NSDL's listed repayments do not add up to the bond's face value, so no yield can be "
                + "worked out.")
        : Optional.empty();
  }

  /**
   * Whether rule 14 may speak: no full redemption at all, no principal repaid, ex-interest or
   * without an amount, and none near the redemption date that could be the final one.
   */
  private static boolean noFinalRepaymentIsProven(Schedule schedule) {
    LocalDate redemption = schedule.facts().redemptionDate();
    return ofKind(schedule.day().payments(), PaymentKind.FULL_REDEMPTION).isEmpty()
        && !AccrualTimeline.hasRepaidOrExInterestRedemption(schedule.day(), schedule.settlement())
        && schedule.day().payments().stream()
            .filter(NoYieldRules::isRedemption)
            .noneMatch(
                flow ->
                    flow.amount() == null
                        || (redemption != null
                            && daysApart(
                                flow, redemption, schedule.rules().redemptionToleranceDays())));
  }

  /** Rule 13, with no kept full redemption: partial ones that miss the face value. */
  private static boolean instalmentsMiss(Schedule schedule) {
    List<StoredCashFlow> partials = ofKind(schedule.kept(), PaymentKind.PARTIAL_REDEMPTION);
    BigDecimal face = schedule.face();
    if (face == null
        || partials.isEmpty()
        || partials.stream().anyMatch(flow -> flow.amount() == null)
        // repaid or ex-interest principal is already out of the face value the total is held to
        || AccrualTimeline.hasRepaidOrExInterestRedemption(schedule.day(), schedule.settlement())) {
      return false;
    }
    BigDecimal tolerance = TOLERANCE_PER_PARTIAL.multiply(BigDecimal.valueOf(partials.size()));
    return ResolvedPayments.total(partials).subtract(face).abs().compareTo(tolerance) > 0;
  }

  /** Rule 17: several full redemptions that fail the instalment check and miss the face value. */
  private static boolean instalmentsFail(
      List<StoredCashFlow> fulls, BigDecimal redeemed, BigDecimal face) {
    if (fulls.size() < 2 || redeemed.compareTo(face) == 0) {
      return false;
    }
    return redeemed.compareTo(face.multiply(INSTALMENT_LIMIT)) > 0
        || fulls.subList(0, fulls.size() - 1).stream()
            .anyMatch(flow -> flow.amount() != null && flow.amount().compareTo(face) >= 0);
  }

  /** Rules 18 to 22. */
  private static Optional<String> outOfRange(Schedule schedule) {
    NoYieldFacts facts = schedule.facts();
    BigDecimal dirty = facts.dirtyPrice();
    PriceBasis basis = facts.priceBasis();
    if (dirty == null || basis == null) {
      return Optional.empty();
    }
    BigDecimal close = basis == PriceBasis.CLEAN ? facts.cleanPrice() : dirty;
    if (close == null) {
      return Optional.empty();
    }
    if (schedule.built().isEmpty()) {
      return Optional.empty();
    }
    YieldCashFlows built = schedule.built().get();
    SortedMap<LocalDate, BigDecimal> payments =
        buyersPayments(built, facts.scheduleRepair(), schedule.settlement());
    BigDecimal total = sum(payments.values());
    int added =
        total.compareTo(sum(built.cashFlows().stream().map(flow -> flow.amount()).toList()));
    ScheduleRepair repair = facts.scheduleRepair();
    String owed = owed(total, built, repair == null ? null : repair.repayment(), added);
    String price = "%s on %s".formatted(rupees(close), date(facts.priceDate()));
    BigDecimal coupon = facts.couponRatePercent();
    String sentence;
    if (built.couponDates().isEmpty()
        && (coupon == null || coupon.signum() == 0)
        && added == 0
        && total.compareTo(close) < 0) {
      sentence =
          ("NSDL lists no interest payments for this bond, and only %s still to be paid, below its "
                  + "last traded price (%s). The maturity amount looks unpublished, so no yield "
                  + "can be worked out.")
              .formatted(rupees(total), price);
    } else if (dirty.compareTo(total) < 0) {
      sentence =
          aboveHalf(payments, schedule.settlement(), dirty)
              ? ("The last trade (%s) is so far below the %s%s that the yield would be above 50%% "
                      + "a year, too extreme to be a reliable figure.")
                  .formatted(price, owed, owed.contains(",") ? "," : "")
              : ("The yield last worked out from the trade of %s was outside the range we show, "
                      + "so it is not shown.")
                  .formatted(price);
    } else if (dirty.compareTo(total) == 0) {
      return Optional.empty();
    } else {
      String negative =
          "so the yield worked out from %s is negative, and we do not show it."
              .formatted(
                  owed.contains("NSDL's schedule lists") ? "NSDL's figures" : "these figures");
      if (basis == PriceBasis.CLEAN && close.compareTo(total) < 0) {
        sentence =
            facts.priceBasisSource() == PriceBasisSource.DEFAULT
                ? ("The last traded price (%s) may already include interest, but the trading "
                        + "record cannot show that, so we do not show a yield.")
                    .formatted(price)
                : ("The last traded price (%s) plus the interest owed to the seller is more than "
                        + "the %s, %s")
                    .formatted(price, owed, negative);
      } else {
        sentence =
            "At the last traded price (%s) you would pay more than the %s, %s"
                .formatted(price, owed, negative);
      }
    }
    return Optional.of(nextPaymentGoesToSeller(schedule) ? sentence + SELLER : sentence);
  }

  /**
   * Whether the first payment due after settlement, a coupon the stored repair added included, is
   * one the buyer does not get, and it is still to come at the as-of date.
   */
  private static boolean nextPaymentGoesToSeller(Schedule schedule) {
    StoredCashFlow published = schedule.due().getFirst();
    LocalDate next = due(published);
    boolean toSeller = !schedule.kept().contains(published);
    ScheduleRepair repair = schedule.facts().scheduleRepair();
    if (repair != null) {
      for (ScheduleRepair.Adjustment adjustment : repair.adjustments()) {
        LocalDate date = adjustment.dueDate();
        if (date.isAfter(schedule.settlement()) && date.isBefore(next)) {
          LocalDate record = adjustment.recordDate();
          next = date;
          toSeller = record != null && !record.isAfter(schedule.settlement());
        }
      }
    }
    return toSeller && next.isAfter(schedule.facts().asOfDate());
  }

  /**
   * The payments {@code T} adds up, by date: the cash flows', plus what a stored repair adds for
   * the buyer.
   */
  private static SortedMap<LocalDate, BigDecimal> buyersPayments(
      YieldCashFlows built, @Nullable ScheduleRepair repair, LocalDate settlement) {
    SortedMap<LocalDate, BigDecimal> payments = new TreeMap<>();
    for (YieldCashFlows.CashFlow flow : built.cashFlows()) {
      payments.merge(flow.dueDate(), flow.amount(), BigDecimal::add);
    }
    if (repair == null) {
      return payments;
    }
    for (ScheduleRepair.Adjustment adjustment : repair.adjustments()) {
      LocalDate record = adjustment.recordDate();
      if (adjustment.dueDate().isAfter(settlement)
          && (record == null || record.isAfter(settlement))) {
        BigDecimal published = adjustment.published();
        payments.merge(
            adjustment.dueDate(),
            adjustment.coupon().subtract(published == null ? BigDecimal.ZERO : published),
            BigDecimal::add);
      }
    }
    return payments;
  }

  private static BigDecimal sum(Collection<BigDecimal> amounts) {
    return amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  /** What is still to be paid, attributed to NSDL only as far as it is NSDL's figure. */
  private static String owed(
      BigDecimal total,
      YieldCashFlows built,
      ScheduleRepair.@Nullable Repayment repayment,
      int added) {
    // N2's principal is inside an amount NSDL lists, and so is one it listed itself
    boolean derived =
        repayment != null
            && repayment.code() == ScheduleRepair.RepaymentCode.PRINCIPAL_AT_MATURITY
            && !repayment.listsRepayment();
    if (!built.scaled() && !built.unitRedemption() && !derived && added == 0) {
      return rupees(total) + " NSDL's schedule lists as still to be paid";
    }
    String text = rupees(total) + " still to be paid";
    if (built.scaled()) {
      text += ", worked out per bond from NSDL's schedule";
    }
    if (built.unitRedemption()) {
      text += ", reading the repayment as the face value of one bond";
    }
    if (derived) {
      text += ", including the repayment we worked out from the interest";
    }
    if (added > 0) {
      text += ", including interest we added from the bond's terms";
    } else if (added < 0) {
      text += ", after we corrected its interest from the bond's terms";
    }
    return text;
  }

  /** Whether the price is below the payments' value at 50% a year, so the yield is above it. */
  private static boolean aboveHalf(
      SortedMap<LocalDate, BigDecimal> payments, LocalDate settlement, BigDecimal dirty) {
    List<Integer> days =
        payments.keySet().stream()
            .map(date -> Math.toIntExact(ChronoUnit.DAYS.between(settlement, date)))
            .toList();
    XirrPresentValue present =
        new XirrPresentValue(new DecimalMath(), List.copyOf(payments.values()), days);
    return dirty.compareTo(present.evaluate(HALF).value()) < 0;
  }

  private static boolean isRedemption(StoredCashFlow flow) {
    PaymentKind kind = PaymentKind.of(flow.eventType());
    return kind == PaymentKind.FULL_REDEMPTION || kind == PaymentKind.PARTIAL_REDEMPTION;
  }

  private static List<StoredCashFlow> ofKind(List<StoredCashFlow> flows, PaymentKind kind) {
    return flows.stream().filter(flow -> PaymentKind.of(flow.eventType()) == kind).toList();
  }

  /** The total of the redemption amounts that are stored. */
  private static BigDecimal redeemed(List<StoredCashFlow> flows) {
    return ResolvedPayments.total(
        flows.stream().filter(flow -> isRedemption(flow) && flow.amount() != null).toList());
  }

  private static LocalDate due(StoredCashFlow flow) {
    return Objects.requireNonNull(flow.dueDate());
  }

  private static String date(LocalDate date) {
    return DATE.format(date);
  }

  /** Exact rupees with at least two decimals; only a scaled quotient that never ends is rounded. */
  private static String rupees(BigDecimal amount) {
    BigDecimal exact = amount.stripTrailingZeros();
    if (exact.scale() > LONGEST_EXACT_SCALE) {
      exact = exact.setScale(2, RoundingMode.HALF_EVEN);
    }
    return "₹" + exact.setScale(Math.max(2, exact.scale())).toPlainString();
  }
}
