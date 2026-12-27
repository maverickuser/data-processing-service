package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The cash flows a bond's yield is solved over, and the interest accrued at settlement, or the
 * reason none can be built (LLD sections 24.3 and 24.4). Pure.
 *
 * @param reason why no cash flows exist, or {@code null} when they do
 * @param cashFlows the kept payments' amounts on their due dates, ascending, payments due on one
 *     date added up; empty with a reason
 * @param couponDates the resolved coupon dates, kept or ex-interest, ascending
 * @param cumulative whether the bond is a zero-coupon bond or cumulative at settlement (LLD section
 *     24.3, step 3, decision 0029)
 * @param accrued the accrued interest at settlement in paise, 0 for a cumulative bond
 * @param partialAsFinal whether the cash flows were built on a promoted partial final redemption
 *     (section 24.3, step 5.3; decision 0031); false with a reason
 * @param scaled whether they were built on issue-level amounts scaled to one bond (step 5.0); false
 *     with a reason
 * @param lowRedemptionTotal whether the reason is the {@code MISSING_FUTURE_AMOUNTS} of a
 *     redemption total below half the face value (step 5.5)
 * @param scheduleRepair what the schedule check did (section 28.3): the adjustments the cash flows
 *     were built on, or the mismatch behind {@code SCHEDULE_DIFFERS_FROM_TERMS}; otherwise {@code
 *     null}
 * @param unitRedemption whether they were built on a redemption read as the face value (step 5.0,
 *     second pass (b)); false with a reason
 */
public record YieldCashFlows(
    @Nullable YieldReason reason,
    List<CashFlow> cashFlows,
    List<LocalDate> couponDates,
    boolean cumulative,
    BigDecimal accrued,
    boolean partialAsFinal,
    boolean scaled,
    boolean lowRedemptionTotal,
    @Nullable ScheduleRepair scheduleRepair,
    boolean unitRedemption) {

  /** Below half the face value the redemption total is low; above five times it is refused. */
  private static final BigDecimal HALF = new BigDecimal("0.5");

  private static final BigDecimal FIVE = new BigDecimal("5");
  private static final BigDecimal INSTALMENT_LIMIT = new BigDecimal("1.25");

  /**
   * One cash flow.
   *
   * @param dueDate the unadjusted due date
   * @param amount the amount, 0 or more
   */
  public record CashFlow(LocalDate dueDate, BigDecimal amount) {}

  /** Keeps unmodifiable copies of the lists. */
  public YieldCashFlows {
    cashFlows = List.copyOf(cashFlows);
    couponDates = List.copyOf(couponDates);
  }

  /** Cash flows, or a reason, on which the schedule check did nothing. */
  public YieldCashFlows(
      @Nullable YieldReason reason,
      List<CashFlow> cashFlows,
      List<LocalDate> couponDates,
      boolean cumulative,
      BigDecimal accrued,
      boolean partialAsFinal,
      boolean scaled,
      boolean lowRedemptionTotal) {
    this(
        reason,
        cashFlows,
        couponDates,
        cumulative,
        accrued,
        partialAsFinal,
        scaled,
        lowRedemptionTotal,
        null,
        false);
  }

  /** Cash flows, or a reason, built on none of the version 3 rules. */
  public YieldCashFlows(
      @Nullable YieldReason reason,
      List<CashFlow> cashFlows,
      List<LocalDate> couponDates,
      boolean cumulative,
      BigDecimal accrued) {
    this(reason, cashFlows, couponDates, cumulative, accrued, false, false, false);
  }

  /**
   * Returns the due date of the kept final redemption the cash flows were built on (LLD section
   * 24.3, step 5.3): the last kept full redemption, or the confirmed partial one. No kept payment
   * is due after it, so it is the last cash flow's date.
   *
   * @return the date, or {@code null} with a reason
   */
  public @Nullable LocalDate finalRedemptionDate() {
    return reason != null || cashFlows.isEmpty() ? null : cashFlows.getLast().dueDate();
  }

  /**
   * Builds a bond's cash flows by the ordered checks of LLD section 24.3; the first reason that
   * applies is the result.
   *
   * @param inputs the bond's stored inputs
   * @param prices the summary whose close price and face value are checked
   * @param settlement the settlement date
   * @return the cash flows, or the reason: {@code NO_PRICE}, {@code NO_CASH_FLOWS}, {@code
   *     MATURED}, {@code INCONSISTENT_SCHEDULE} by dates and kinds, {@code MISSING_FUTURE_AMOUNTS},
   *     then {@code INCONSISTENT_SCHEDULE} by amounts, then {@code SCHEDULE_DIFFERS_FROM_TERMS}
   */
  static YieldCashFlows build(YieldInputs inputs, YieldPrices prices, LocalDate settlement) {
    BigDecimal close = prices.closePrice();
    if (close == null || close.signum() == 0) {
      return refused(YieldReason.NO_PRICE);
    }
    return build(inputs, ResolvedPayments.of(inputs.cashFlows()), prices, settlement);
  }

  /**
   * Builds the cash flows from payments already resolved from {@code inputs}, so a caller that
   * builds many settlement dates of one bond ({@link AccrualTimeline#buildsAt}) resolves once. The
   * close price is not checked here.
   *
   * @param inputs the bond's stored inputs
   * @param resolved {@code ResolvedPayments.of(inputs.cashFlows())}
   * @param prices the summary whose face value is checked
   * @param settlement the settlement date
   * @return as {@link #build(YieldInputs, YieldPrices, LocalDate)}, without {@code NO_PRICE}
   */
  static YieldCashFlows build(
      YieldInputs inputs, ResolvedPayments resolved, YieldPrices prices, LocalDate settlement) {
    return checked(inputs, resolved, prices, settlement, ScheduleRules.STANDARD).flows();
  }

  /**
   * The calculation's build (LLD section 24.3, calculation version 7): the standard pass; a day it
   * refuses as {@code INCONSISTENT_SCHEDULE} or {@code MISSING_FUTURE_AMOUNTS} built again by the
   * second pass (decision 0034); and one both refuse so built on the repayment the interest proves
   * (decision 0040).
   *
   * @param inputs the bond's stored inputs
   * @param prices the summary whose close price and face value are checked
   * @param settlement the settlement date
   * @return the cash flows, or the reason
   */
  public static YieldCashFlows buildWithSecondPass(
      YieldInputs inputs, YieldPrices prices, LocalDate settlement) {
    BigDecimal close = prices.closePrice();
    if (close == null || close.signum() == 0) {
      return refused(YieldReason.NO_PRICE);
    }
    return allPasses(inputs, ResolvedPayments.of(inputs.cashFlows()), prices, settlement, close)
        .flows();
  }

  /** Both passes, then the derived repayment for a day they refuse. */
  static Checked allPasses(
      YieldInputs inputs,
      ResolvedPayments resolved,
      YieldPrices prices,
      LocalDate settlement,
      @Nullable BigDecimal close) {
    Checked passes = twoPass(inputs, resolved, prices, settlement, close);
    return DerivedPayments.apply(inputs, resolved, prices, settlement, passes).orElse(passes);
  }

  /**
   * The standard pass, and for the two refusals it can answer the second pass.
   *
   * @param close the close price the second pass bounds a redemption by, or {@code null}
   */
  static Checked twoPass(
      YieldInputs inputs,
      ResolvedPayments resolved,
      YieldPrices prices,
      LocalDate settlement,
      @Nullable BigDecimal close) {
    Checked standard = checked(inputs, resolved, prices, settlement, ScheduleRules.STANDARD);
    YieldReason reason = standard.flows().reason();
    if (reason != YieldReason.INCONSISTENT_SCHEDULE
        && reason != YieldReason.MISSING_FUTURE_AMOUNTS) {
      return standard;
    }
    return SecondPass.check(inputs, resolved, prices, settlement, close).orElse(standard);
  }

  /**
   * The cash flows of a settlement date and the payments they were built on: the repaired ones when
   * the schedule check repaired them, otherwise the resolved ones it was given; and the pass that
   * built them.
   */
  record Checked(YieldCashFlows flows, ResolvedPayments day, ScheduleRules rules) {

    /**
     * These cash flows marked as built on a redemption read as the face value, carrying how it was
     * read beside any adjustment of the schedule check.
     */
    Checked asUnitRedemption(ScheduleRepair.PerBond reading) {
      ScheduleRepair checked = flows.scheduleRepair();
      ScheduleRepair repair =
          new ScheduleRepair(
              checked == null ? 0 : checked.frequency(),
              checked == null ? List.of() : checked.adjustments(),
              null,
              null,
              reading);
      return new Checked(flows.with(repair).withUnitRedemption(), day, rules);
    }
  }

  /**
   * Builds the cash flows by the existing checks and then applies the schedule check of LLD section
   * 28 to a bond its conditions cover: a repair rebuilds them on the repaired payments, a mismatch
   * refuses them.
   */
  static Checked checked(
      YieldInputs inputs,
      ResolvedPayments resolved,
      YieldPrices prices,
      LocalDate settlement,
      ScheduleRules rules) {
    YieldCashFlows published = published(inputs, resolved, prices, settlement, rules);
    CouponTerms terms = inputs.couponTerms();
    BigDecimal face = prices.faceValue();
    if (terms == null
        || !ScheduleEligibility.covers(inputs, resolved, published, terms, face, settlement)) {
      return new Checked(published, resolved, rules);
    }
    ScheduleOutcome outcome =
        ScheduleCheck.check(terms, Objects.requireNonNull(face), resolved.payments(), settlement);
    if (outcome instanceof ScheduleOutcome.Mismatched mismatched) {
      return new Checked(
          refused(YieldReason.SCHEDULE_DIFFERS_FROM_TERMS).with(mismatched.repair()),
          resolved,
          rules);
    }
    if (outcome instanceof ScheduleOutcome.Repaired repaired) {
      ResolvedPayments day = resolved.repairedWith(repaired.payments());
      YieldCashFlows rebuilt = published(inputs, day, prices, settlement, rules);
      return rebuilt.reason() == null
          ? new Checked(rebuilt.with(repaired.repair()), day, rules)
          : new Checked(rebuilt, resolved, rules);
    }
    return new Checked(published, resolved, rules);
  }

  /**
   * These cash flows carrying what was done to their payments. A reading of amounts for one bond
   * already held is kept beside the adjustments of the schedule check.
   */
  YieldCashFlows with(ScheduleRepair done) {
    ScheduleRepair.PerBond held = scheduleRepair == null ? null : scheduleRepair.perBond();
    ScheduleRepair repair =
        held == null || done.perBond() != null || done.adjustments().isEmpty()
            ? done
            : new ScheduleRepair(done.frequency(), done.adjustments(), null, null, held);
    return new YieldCashFlows(
        reason,
        cashFlows,
        couponDates,
        cumulative,
        accrued,
        partialAsFinal,
        scaled,
        lowRedemptionTotal,
        repair,
        unitRedemption);
  }

  private YieldCashFlows withUnitRedemption() {
    return new YieldCashFlows(
        reason,
        cashFlows,
        couponDates,
        cumulative,
        accrued,
        partialAsFinal,
        scaled,
        lowRedemptionTotal,
        scheduleRepair,
        true);
  }

  /** The checks of section 24.3 on one set of resolved payments. */
  static YieldCashFlows published(
      YieldInputs inputs,
      ResolvedPayments resolved,
      YieldPrices prices,
      LocalDate settlement,
      ScheduleRules rules) {
    if (resolved.payments().isEmpty()) {
      return refused(YieldReason.NO_CASH_FLOWS);
    }
    LocalDate redemptionDate = inputs.redemptionDate();
    boolean allExSeller =
        resolved.keptAfter(settlement).isEmpty() && !resolved.dueAfter(settlement).isEmpty();
    if ((redemptionDate != null && !redemptionDate.isAfter(settlement)) || allExSeller) {
      return refused(YieldReason.MATURED);
    }
    AccrualTimeline timeline = AccrualTimeline.of(inputs, resolved, rules);
    boolean cumulative = resolved.coupons().isEmpty() || timeline.cumulativeAt(settlement);
    Optional<IssueLevelScale> scale = timeline.scaleAt(settlement, prices.faceValue());
    ResolvedPayments day = scale.map(resolved::scaledBy).orElse(resolved);
    List<StoredCashFlow> kept = day.keptAfter(settlement);
    List<StoredCashFlow> coupons = day.coupons();
    Optional<AccruedInterest> period =
        AccruedInterest.periodAround(coupons, kept, inputs.allotmentDate());
    @Nullable LocalDate promoted = promotedFinal(day, kept, prices.faceValue());
    if (promoted == null && rules == ScheduleRules.SECOND) {
      // Never reaches cash flows: its missing amount is refused below.
      promoted = finalWithMissingAmount(day, kept);
    }
    if (tieCounts(day, period, rules)
        || !datesAndKindsAreConsistent(kept, redemptionDate, promoted, rules)
        || (!cumulative && period.isEmpty() && keptHasCoupon(coupons, kept))) {
      return refused(YieldReason.INCONSISTENT_SCHEDULE);
    }
    if (rules == ScheduleRules.SECOND
        && zeroCouponBelowFace(day, kept, redemptionDate, prices.faceValue())) {
      return refused(YieldReason.MISSING_FUTURE_AMOUNTS);
    }
    if (kept.stream().anyMatch(flow -> flow.amount() == null)) {
      return refused(YieldReason.MISSING_FUTURE_AMOUNTS);
    }
    if (redemptionTotalIsLow(kept, prices.faceValue())) {
      // principal already repaid or ex-interest: the total is published, not missing; version 2
      // refused it as inconsistent, and so does version 3 (PR #177 review R4 and R8)
      if (AccrualTimeline.hasRepaidOrExInterestRedemption(day, settlement)) {
        return refused(YieldReason.INCONSISTENT_SCHEDULE);
      }
      return new YieldCashFlows(
          YieldReason.MISSING_FUTURE_AMOUNTS,
          List.of(),
          List.of(),
          false,
          BigDecimal.ZERO,
          false,
          false,
          true);
    }
    if (!amountsAreConsistent(kept, prices.faceValue())) {
      return refused(YieldReason.INCONSISTENT_SCHEDULE);
    }
    BigDecimal accrued =
        cumulative
            ? BigDecimal.ZERO
            : period.map(found -> found.at(settlement)).orElse(BigDecimal.ZERO);
    List<LocalDate> couponDates =
        coupons.stream().map(coupon -> Objects.requireNonNull(coupon.dueDate())).toList();
    return new YieldCashFlows(
        null,
        cashFlows(kept),
        couponDates,
        cumulative,
        accrued,
        promoted != null,
        scale.isPresent(),
        false,
        scale.map(found -> amountsPerBond(found, inputs, day, prices.faceValue())).orElse(null),
        false);
  }

  /** What a scaled schedule says it did, so the table is shown for one bond too. */
  private static ScheduleRepair amountsPerBond(
      IssueLevelScale scale,
      YieldInputs inputs,
      ResolvedPayments day,
      @Nullable BigDecimal faceValue) {
    return new ScheduleRepair(
        0,
        List.of(),
        null,
        null,
        new ScheduleRepair.PerBond(
            ScheduleRepair.PerBondCode.AMOUNTS_PER_BOND,
            scale.factor(),
            Objects.requireNonNull(faceValue),
            Objects.requireNonNull(inputs.couponRate()).movePointRight(2),
            null,
            null,
            day.movedRedemptions(inputs.cashFlows())));
  }

  private static YieldCashFlows refused(YieldReason reason) {
    return new YieldCashFlows(reason, List.of(), List.of(), false, BigDecimal.ZERO);
  }

  /**
   * The due date of the partial final redemption step 5.3 promotes for this summary: with no kept
   * full redemption, the step 2a final redemption when it is a partial one confirmed against the
   * face value (conditions (a) to (d)); otherwise {@code null}.
   */
  private static @Nullable LocalDate promotedFinal(
      ResolvedPayments day, List<StoredCashFlow> kept, @Nullable BigDecimal faceValue) {
    FinalRedemption last = day.finalRedemption();
    return last != null && last.partialConfirmedBy(kept, faceValue, day.exemptionFinalRedemption())
        ? last.dueDate()
        : null;
  }

  /**
   * Whether a tie refuses: any tie, except in the second pass one whose payments are all due before
   * the current coupon period starts.
   */
  private static boolean tieCounts(
      ResolvedPayments day, Optional<AccruedInterest> period, ScheduleRules rules) {
    LocalDate latestTie = day.latestTie();
    if (latestTie == null) {
      return false;
    }
    return rules == ScheduleRules.STANDARD
        || period.isEmpty()
        || !latestTie.isBefore(period.get().previous());
  }

  /**
   * The due date of a partial final redemption whose amounts are not all published (second pass,
   * step 5.3): no kept full redemption, a kept partial redemption without an amount, and the step
   * 2a final redemption a kept partial one equal to the step 1 one; otherwise {@code null}.
   */
  private static @Nullable LocalDate finalWithMissingAmount(
      ResolvedPayments day, List<StoredCashFlow> kept) {
    FinalRedemption last = day.finalRedemption();
    List<StoredCashFlow> partials = ofKind(kept, PaymentKind.PARTIAL_REDEMPTION);
    return last != null
            && last.kind() == PaymentKind.PARTIAL_REDEMPTION
            && last.equals(day.exemptionFinalRedemption())
            && ofKind(kept, PaymentKind.FULL_REDEMPTION).isEmpty()
            && partials.stream().anyMatch(flow -> flow.amount() == null)
            && partials.stream().anyMatch(flow -> last.dueDate().equals(flow.dueDate()))
        ? last.dueDate()
        : null;
  }

  /**
   * Whether a zero-coupon bond whose final redemption is past the standard tolerance redeems less
   * than the face value, so its maturity amount is taken as unpublished (second pass, step 5.3).
   */
  private static boolean zeroCouponBelowFace(
      ResolvedPayments day,
      List<StoredCashFlow> kept,
      @Nullable LocalDate redemptionDate,
      @Nullable BigDecimal faceValue) {
    List<StoredCashFlow> fulls = ofKind(kept, PaymentKind.FULL_REDEMPTION);
    return redemptionDate != null
        && faceValue != null
        && !fulls.isEmpty()
        && day.coupons().isEmpty()
        && daysApart(Objects.requireNonNull(fulls.getLast().dueDate()), redemptionDate)
            > ScheduleRules.STANDARD.redemptionToleranceDays()
        && kept.stream().allMatch(flow -> flow.amount() != null && flow.amount().signum() >= 0)
        && redeemed(kept).compareTo(faceValue) < 0;
  }

  private static long daysApart(LocalDate first, LocalDate second) {
    return Math.abs(ChronoUnit.DAYS.between(first, second));
  }

  /**
   * Whether every kept amount being known, the kept redemption total is below half the face value
   * (step 5.5, decision 0031), with no negative amount, which stays {@code INCONSISTENT_SCHEDULE}.
   */
  private static boolean redemptionTotalIsLow(
      List<StoredCashFlow> kept, @Nullable BigDecimal faceValue) {
    return faceValue != null
        && faceValue.signum() > 0
        && kept.stream().allMatch(flow -> Objects.requireNonNull(flow.amount()).signum() >= 0)
        && redeemed(kept).compareTo(faceValue.multiply(HALF)) < 0;
  }

  /** The kept redemption total {@code R}: every kept partial and full redemption amount. */
  private static BigDecimal redeemed(List<StoredCashFlow> kept) {
    return ResolvedPayments.total(ofKind(kept, PaymentKind.PARTIAL_REDEMPTION))
        .add(ResolvedPayments.total(ofKind(kept, PaymentKind.FULL_REDEMPTION)));
  }

  private static boolean keptHasCoupon(List<StoredCashFlow> coupons, List<StoredCashFlow> kept) {
    return coupons.stream().anyMatch(kept::contains);
  }

  /**
   * The date and kind checks of step 5.3, apart from a tie and the accrual start: a kept final
   * redemption (the last kept full redemption, or the promoted partial one), no kept payment after
   * it, and it within the pass's tolerance of the redemption date.
   */
  private static boolean datesAndKindsAreConsistent(
      List<StoredCashFlow> kept,
      @Nullable LocalDate redemptionDate,
      @Nullable LocalDate promoted,
      ScheduleRules rules) {
    List<StoredCashFlow> fullRedemptions = ofKind(kept, PaymentKind.FULL_REDEMPTION);
    if (kept.isEmpty() || (fullRedemptions.isEmpty() && promoted == null)) {
      return false;
    }
    LocalDate lastFull =
        fullRedemptions.isEmpty()
            ? Objects.requireNonNull(promoted)
            : Objects.requireNonNull(fullRedemptions.getLast().dueDate());
    boolean afterLastFull =
        kept.stream().anyMatch(flow -> Objects.requireNonNull(flow.dueDate()).isAfter(lastFull));
    boolean farFromRedemption =
        redemptionDate != null
            && daysApart(lastFull, redemptionDate) > rules.redemptionToleranceDays();
    return !afterLastFull && !farFromRedemption;
  }

  /**
   * The amount checks of step 5.5 after the low total; every kept amount is known: no negative
   * amount, {@code R} at most five times the face value, and the several-full-redemption rules.
   */
  private static boolean amountsAreConsistent(
      List<StoredCashFlow> kept, @Nullable BigDecimal faceValue) {
    if (kept.stream().anyMatch(flow -> Objects.requireNonNull(flow.amount()).signum() < 0)) {
      return false;
    }
    @Nullable BigDecimal face = faceValue != null && faceValue.signum() > 0 ? faceValue : null;
    List<StoredCashFlow> fulls = ofKind(kept, PaymentKind.FULL_REDEMPTION);
    BigDecimal redeemed = redeemed(kept);
    if (face != null && redeemed.compareTo(face.multiply(FIVE)) > 0) {
      return false;
    }
    return fulls.size() < 2 || (face != null && instalmentsAreConsistent(fulls, redeemed, face));
  }

  /** Several full redemptions: all but the last below face value, and their total up to 1.25x. */
  private static boolean instalmentsAreConsistent(
      List<StoredCashFlow> fulls, BigDecimal redeemed, BigDecimal face) {
    return redeemed.compareTo(face.multiply(INSTALMENT_LIMIT)) <= 0
        && fulls.subList(0, fulls.size() - 1).stream()
            .allMatch(flow -> Objects.requireNonNull(flow.amount()).compareTo(face) < 0);
  }

  private static List<StoredCashFlow> ofKind(List<StoredCashFlow> flows, PaymentKind kind) {
    return flows.stream().filter(flow -> PaymentKind.of(flow.eventType()) == kind).toList();
  }

  /** Adds up the kept amounts per due date; the kept payments are in date order. */
  private static List<CashFlow> cashFlows(List<StoredCashFlow> kept) {
    List<CashFlow> flows = new ArrayList<>();
    for (StoredCashFlow flow : kept) {
      LocalDate due = Objects.requireNonNull(flow.dueDate());
      BigDecimal amount = Objects.requireNonNull(flow.amount());
      if (!flows.isEmpty() && flows.getLast().dueDate().equals(due)) {
        CashFlow last = flows.removeLast();
        flows.add(new CashFlow(due, last.amount().add(amount)));
      } else {
        flows.add(new CashFlow(due, amount));
      }
    }
    return flows;
  }
}
