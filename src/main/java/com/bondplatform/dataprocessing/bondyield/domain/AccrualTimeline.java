package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.CashFlowScheduler;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.InterestSchedule;
import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * A bond's resolved payments and coupon dates (LLD section 24.3, steps 1 to 3), built once, from
 * which the accrual of any settlement date follows (section 24.4) without resolving again (LLD
 * section 26.5); {@link #buildsAt} builds the cash flows from the same resolved payments. It
 * answers the questions of the price basis decision (section 26.4) and reaches the same accrued
 * interest as {@link BondYieldCalculator}. Immutable and pure.
 */
public final class AccrualTimeline {

  /** No regular coupon period is longer: {@code InterestFrequency}'s yearly window ends here. */
  private static final long LONGEST_REGULAR_PERIOD_DAYS = 375;

  /** The upper bound of {@link YieldRange}: no regular coupon is above this a year. */
  private static final BigDecimal LARGEST_REGULAR_RATE = new BigDecimal("0.50");

  private static final BigDecimal DAYS_IN_YEAR = BigDecimal.valueOf(365);

  /** The face-value band's upper limit: issue-level amounts total above it (step 5.0). */
  private static final BigDecimal BAND_LIMIT = BigDecimal.valueOf(5);

  private final YieldInputs inputs;
  private final ResolvedPayments resolved;
  private final List<StoredCashFlow> coupons;

  /** The pass whose payments these are. */
  private final ScheduleRules rules;

  /** Which later steps assess a day the standard pass refuses. */
  private final Fallback fallback;

  /** How far a day the standard pass refuses is taken (LLD section 26.4). */
  enum Fallback {
    NONE,
    SECOND_PASS,
    DERIVED_REPAYMENT
  }

  private AccrualTimeline(
      YieldInputs inputs, ResolvedPayments resolved, ScheduleRules rules, Fallback fallback) {
    this.inputs = inputs;
    this.resolved = resolved;
    this.rules = rules;
    this.fallback = fallback;
    this.coupons = resolved.coupons();
  }

  /**
   * Resolves a bond's payments and coupon dates once; every method reuses them.
   *
   * @param inputs the bond's stored inputs
   * @return the timeline
   */
  public static AccrualTimeline of(YieldInputs inputs) {
    return of(inputs, ResolvedPayments.of(inputs.cashFlows()));
  }

  /** The timeline of payments already resolved from {@code inputs}. */
  static AccrualTimeline of(YieldInputs inputs, ResolvedPayments resolved) {
    return of(inputs, resolved, ScheduleRules.STANDARD);
  }

  /** The timeline of one pass's payments. */
  static AccrualTimeline of(YieldInputs inputs, ResolvedPayments resolved, ScheduleRules rules) {
    return new AccrualTimeline(inputs, resolved, rules, Fallback.NONE);
  }

  /**
   * This timeline with days the standard pass refuses assessed by the later steps (LLD section
   * 26.4): the second pass (decision 0034) or also the derived repayment (decision 0040).
   */
  AccrualTimeline relaxed(Fallback steps) {
    return new AccrualTimeline(inputs, resolved, rules, steps);
  }

  /** Whether the close price can change what a day builds. */
  boolean readsClose() {
    return fallback != Fallback.NONE;
  }

  /**
   * The timeline of one settlement date: on the repaired payments when the schedule check repairs
   * that day's (section 28.3), so accrual, the cumulative test and coupon periods see the added
   * coupons; otherwise this one.
   */
  AccrualTimeline on(LocalDate settlement, @Nullable BigDecimal faceValue) {
    return on(settlement, faceValue, null);
  }

  /** As {@link #on(LocalDate, BigDecimal)}, with the close that bounds a unit redemption. */
  AccrualTimeline on(
      LocalDate settlement, @Nullable BigDecimal faceValue, @Nullable BigDecimal close) {
    if (inputs.couponTerms() == null && fallback == Fallback.NONE) {
      return this;
    }
    YieldCashFlows.Checked checked = checked(settlement, faceValue, close);
    // Built cash flows carrying a repair are the ones built on repaired payments.
    boolean changed =
        checked.flows().scheduleRepair() != null || checked.rules() == ScheduleRules.SECOND;
    return checked.flows().reason() != null || !changed
        ? this
        : of(inputs, checked.day(), checked.rules());
  }

  /** The build of one day, by this timeline's steps; a day without a price has no bound. */
  private YieldCashFlows.Checked checked(
      LocalDate settlement, @Nullable BigDecimal faceValue, @Nullable BigDecimal close) {
    YieldPrices prices = probe(settlement, faceValue);
    return switch (fallback) {
      case NONE -> YieldCashFlows.checked(inputs, resolved, prices, settlement, rules);
      case SECOND_PASS -> YieldCashFlows.twoPass(inputs, resolved, prices, settlement, close);
      case DERIVED_REPAYMENT ->
          YieldCashFlows.allPasses(inputs, resolved, prices, settlement, close);
    };
  }

  /**
   * A placeholder summary: a build reads only the face value; the settlement date stands in for the
   * trade date, unread by build.
   */
  private static YieldPrices probe(LocalDate settlement, @Nullable BigDecimal faceValue) {
    return new YieldPrices(
        Isin.of("INE000000001"), settlement, "BSE", BigDecimal.ONE, faceValue, null, null);
  }

  /**
   * The breakpoints of LLD section 26.4, ascending: every resolved payment's due date and record
   * date, the redemption date, and, with coupon terms, every date the schedule check could add and
   * every stored due date resolution dropped as moved.
   */
  List<LocalDate> breakpoints() {
    List<LocalDate> dates = new ArrayList<>();
    for (StoredCashFlow flow : resolved.payments()) {
      dates.add(Objects.requireNonNull(flow.dueDate()));
      if (flow.recordDate() != null) {
        dates.add(flow.recordDate());
      }
    }
    if (inputs.redemptionDate() != null) {
      dates.add(inputs.redemptionDate());
    }
    CouponTerms terms = inputs.couponTerms();
    if (terms != null) {
      dates.addAll(ScheduleCheck.possibleDates(terms, resolved.payments()));
      // A bond with a moved payment is not checked until the date it moved from passes (28.2).
      CashFlowScheduler.latestPerEvent(inputs.cashFlows())
          .forEach(flow -> dates.add(Objects.requireNonNull(flow.dueDate())));
    }
    dates.sort(null);
    return dates;
  }

  /** The coupon dates after a settlement date, ex-interest ones included. */
  List<LocalDate> couponDatesAfter(LocalDate settlement) {
    return coupons.stream()
        .map(coupon -> Objects.requireNonNull(coupon.dueDate()))
        .filter(date -> date.isAfter(settlement))
        .toList();
  }

  /**
   * The coupon period of a settlement date (section 24.4), as {@link #accruedAt} reads it, on the
   * scaled payments when the day's face value proves them issue-level (section 24.3, step 5.0).
   */
  Optional<AccruedInterest> periodAt(LocalDate settlement, @Nullable BigDecimal faceValue) {
    return period(settlement, faceValue);
  }

  /**
   * Returns the issue-level scale of a settlement date and face value (LLD section 24.3, step 5.0),
   * or empty when the kept payments are not proven issue-level, or a full or partial redemption is
   * due, or has its record date, on or before settlement (the face value may be stale, so {@code k}
   * would be wrong). Never throws.
   *
   * @param settlement the settlement date
   * @param faceValue the summary's face value, or {@code null}
   * @return the scale, or empty
   */
  Optional<IssueLevelScale> scaleAt(LocalDate settlement, @Nullable BigDecimal faceValue) {
    List<StoredCashFlow> kept = resolved.keptAfter(settlement);
    boolean repaid = hasRepaidOrExInterestRedemption(resolved, settlement);
    if (faceValue == null
        || faceValue.signum() <= 0
        || (repaid && (rules == ScheduleRules.STANDARD || resolved.tiedRedemption()))
        || !redeemsAboveBand(kept, faceValue)) {
      return Optional.empty();
    }
    List<LocalDate> dates =
        coupons.stream()
            .map(coupon -> Objects.requireNonNull(coupon.dueDate()))
            .distinct()
            .toList();
    InterestFrequency frequency =
        InterestSchedule.of(dates, settlement).frequency(inputs.redemptionDate(), settlement);
    Optional<IssueLevelScale> scale =
        IssueLevelScale.of(
            kept, faceValue, inputs.couponRate(), frequency, cumulativeAt(settlement));
    return repaid
        ? scale.filter(found -> found.agreesWithRepaid(repaid(settlement), faceValue))
        : scale;
  }

  /** The redemptions repaid or ex-interest at settlement, in date order. */
  private List<StoredCashFlow> repaid(LocalDate settlement) {
    return resolved.payments().stream()
        .filter(flow -> isRepaidOrExInterestRedemption(flow, settlement))
        .toList();
  }

  /**
   * Whether the known kept redemptions total above five times the face value, which a whole factor
   * above 5 needs; read first so most days never classify their frequency.
   */
  private static boolean redeemsAboveBand(List<StoredCashFlow> kept, BigDecimal faceValue) {
    BigDecimal total = BigDecimal.ZERO;
    for (StoredCashFlow flow : kept) {
      PaymentKind kind = PaymentKind.of(flow.eventType());
      if ((kind == PaymentKind.FULL_REDEMPTION || kind == PaymentKind.PARTIAL_REDEMPTION)
          && flow.amount() != null) {
        total = total.add(flow.amount());
      }
    }
    return total.compareTo(faceValue.multiply(BAND_LIMIT)) > 0;
  }

  /**
   * Whether any principal is repaid or ex-interest at settlement: a resolved full or partial
   * redemption due on or before settlement, or with a record date on or before it. The summary's
   * face value may then be stale (LLD section 24.3, steps 5.0 and 5.5; decision 0031).
   */
  static boolean hasRepaidOrExInterestRedemption(ResolvedPayments payments, LocalDate settlement) {
    return payments.payments().stream()
        .anyMatch(flow -> isRepaidOrExInterestRedemption(flow, settlement));
  }

  private static boolean isRepaidOrExInterestRedemption(StoredCashFlow flow, LocalDate settlement) {
    PaymentKind kind = PaymentKind.of(flow.eventType());
    @Nullable LocalDate record = flow.recordDate();
    return (kind == PaymentKind.FULL_REDEMPTION || kind == PaymentKind.PARTIAL_REDEMPTION)
        && (!Objects.requireNonNull(flow.dueDate()).isAfter(settlement)
            || (record != null && !record.isAfter(settlement)));
  }

  /** The resolved payments of a day: scaled to one bond when step 5.0 proves them issue-level. */
  ResolvedPayments resolvedAt(LocalDate settlement, @Nullable BigDecimal faceValue) {
    return scaleAt(settlement, faceValue).map(resolved::scaledBy).orElse(resolved);
  }

  /** Whether the bond has a coupon date at all; a bond without one is zero-coupon. */
  boolean hasCouponDate() {
    return !coupons.isEmpty();
  }

  /**
   * Tells whether a settlement date builds: {@link YieldCashFlows#build} gives cash flows (not
   * {@code NO_CASH_FLOWS}, {@code MATURED}, {@code INCONSISTENT_SCHEDULE} or {@code
   * MISSING_FUTURE_AMOUNTS}), and then its accrued interest is defined. The price enters only
   * through the face value, which the amount checks of section 24.3 read. The payments are not
   * resolved again. See {@link #accruedAt}: call this first.
   *
   * @param settlement the settlement date
   * @param faceValue the summary's face value, or {@code null}
   * @return whether cash flows exist at that settlement date
   */
  public boolean buildsAt(LocalDate settlement, @Nullable BigDecimal faceValue) {
    return buildsAt(settlement, faceValue, null);
  }

  /** As {@link #buildsAt(LocalDate, BigDecimal)}, with the close that bounds a unit redemption. */
  boolean buildsAt(
      LocalDate settlement, @Nullable BigDecimal faceValue, @Nullable BigDecimal close) {
    return checked(settlement, faceValue, close).flows().reason() == null;
  }

  /**
   * Returns the accrued interest of section 24.4, rounded half-even to paise: 0 for a bond
   * cumulative at the settlement date, negative when the seller keeps the next coupon. Empty with
   * {@link #buildsAt} true means 0; empty also means the day does not build, so callers must check
   * {@code buildsAt} first.
   *
   * <p>On a day whose face value proves the schedule issue-level (section 24.3, step 5.0) the
   * interest is that of the scaled payments, as {@link YieldCashFlows#build} computes it.
   *
   * @param settlement the settlement date
   * @param faceValue the summary's face value, or {@code null}
   * @return the interest, or empty when no kept payment is a coupon date, the first kept coupon has
   *     no amount, or no period start exists
   */
  public Optional<BigDecimal> accruedAt(LocalDate settlement, @Nullable BigDecimal faceValue) {
    AccrualTimeline day = on(settlement, faceValue);
    if (day.cumulativeAt(settlement)) {
      return Optional.of(BigDecimal.ZERO);
    }
    return day.period(settlement, faceValue)
        .filter(found -> found.amount() != null)
        .map(found -> found.at(settlement));
  }

  /**
   * Returns {@code N}, the first kept coupon date of a settlement date (section 24.4).
   *
   * @param settlement the settlement date
   * @param faceValue the summary's face value, or {@code null}
   * @return the date, or empty when no kept payment is a coupon date or the period has no start
   */
  public Optional<LocalDate> periodOf(LocalDate settlement, @Nullable BigDecimal faceValue) {
    return on(settlement, faceValue).period(settlement, faceValue).map(AccruedInterest::next);
  }

  /**
   * Tells whether the bond is cumulative at a settlement date (section 24.3, step 3, decision
   * 0029): every coupon date after it, ex-interest ones included, is the due date of the final
   * redemption (step 2a, decision 0031: the latest full redemption, otherwise the latest partial
   * one), there is at least one, and the final interest period is not a regular coupon period: no
   * earlier coupon date, or the latest one more than 375 days before, or a final interest above
   * 0.50 a year of the kept redemptions. Coupons dated after the final redemption are not
   * considered a regular period's coupon: any coupon after it makes the bond not cumulative. It
   * reads no face value: its date is step 2a's and its ratio is the same scaled or not.
   *
   * @param settlement the settlement date
   * @return whether the bond accrues nothing there
   */
  public boolean cumulativeAt(LocalDate settlement) {
    FinalRedemption last = resolved.finalRedemption();
    if (last == null) {
      return false;
    }
    LocalDate lastFull = last.dueDate();
    List<StoredCashFlow> after =
        coupons.stream()
            .filter(coupon -> Objects.requireNonNull(coupon.dueDate()).isAfter(settlement))
            .toList();
    if (after.isEmpty() || !after.stream().allMatch(coupon -> lastFull.equals(coupon.dueDate()))) {
      return false;
    }
    Optional<LocalDate> previous =
        coupons.stream()
            .map(coupon -> Objects.requireNonNull(coupon.dueDate()))
            .filter(date -> date.isBefore(lastFull))
            .reduce((earlier, later) -> later);
    if (previous.isEmpty()) {
      return true;
    }
    long days = ChronoUnit.DAYS.between(previous.get(), lastFull);
    return days > LONGEST_REGULAR_PERIOD_DAYS
        || finalInterestIsLarge(finalInterest(after), settlement, previous.get(), lastFull);
  }

  /**
   * The final interest {@code I}: the sum of the interest amounts due on the final date, or {@code
   * null} if any of them is not stored. Resolution keeps one {@code INTEREST} entry per due date
   * today, but the rule does not depend on it.
   *
   * @param onFinalDate the coupons due on the final date
   * @return {@code I}, or {@code null} when unknown
   */
  static @Nullable BigDecimal finalInterest(List<StoredCashFlow> onFinalDate) {
    if (onFinalDate.stream().anyMatch(coupon -> coupon.amount() == null)) {
      return null;
    }
    return ResolvedPayments.total(onFinalDate);
  }

  /** Whether {@code I × 365 ÷ (R × days)} is above 0.50, with {@code R} the kept redemptions. */
  private boolean finalInterestIsLarge(
      @Nullable BigDecimal interest, LocalDate settlement, LocalDate previous, LocalDate last) {
    List<StoredCashFlow> redemptions =
        resolved.keptAfter(settlement).stream()
            .filter(flow -> PaymentKind.of(flow.eventType()) != PaymentKind.INTEREST)
            .filter(flow -> PaymentKind.of(flow.eventType()) != PaymentKind.OTHER)
            .filter(flow -> !Objects.requireNonNull(flow.dueDate()).isAfter(last))
            .filter(flow -> Objects.requireNonNull(flow.dueDate()).isAfter(previous))
            .toList();
    if (interest == null || redemptions.stream().anyMatch(flow -> flow.amount() == null)) {
      return false;
    }
    BigDecimal redeemed = ResolvedPayments.total(redemptions);
    if (redeemed.signum() <= 0) {
      return false;
    }
    BigDecimal denominator =
        redeemed.multiply(BigDecimal.valueOf(ChronoUnit.DAYS.between(previous, last)));
    return interest
            .multiply(DAYS_IN_YEAR)
            .divide(denominator, new MathContext(20, RoundingMode.HALF_EVEN))
            .compareTo(LARGEST_REGULAR_RATE)
        > 0;
  }

  private Optional<AccruedInterest> period(LocalDate settlement, @Nullable BigDecimal faceValue) {
    ResolvedPayments day = resolvedAt(settlement, faceValue);
    return AccruedInterest.periodAround(
        day.coupons(), day.keptAfter(settlement), inputs.allotmentDate());
  }
}
