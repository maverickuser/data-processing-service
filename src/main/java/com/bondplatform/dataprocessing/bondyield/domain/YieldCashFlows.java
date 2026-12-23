package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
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
 */
public record YieldCashFlows(
    @Nullable YieldReason reason,
    List<CashFlow> cashFlows,
    List<LocalDate> couponDates,
    boolean cumulative,
    BigDecimal accrued) {

  /** The kept redemptions total from half to five times the summary's face value. */
  private static final BigDecimal HALF = new BigDecimal("0.5");

  private static final BigDecimal FIVE = new BigDecimal("5");
  private static final BigDecimal INSTALMENT_LIMIT = new BigDecimal("1.25");

  /** The final due date may differ from the redemption date by up to this many days. */
  private static final long REDEMPTION_TOLERANCE_DAYS = 14;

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

  /**
   * Builds a bond's cash flows by the ordered checks of LLD section 24.3; the first reason that
   * applies is the result.
   *
   * @param inputs the bond's stored inputs
   * @param prices the summary whose close price and face value are checked
   * @param settlement the settlement date
   * @return the cash flows, or the reason: {@code NO_PRICE}, {@code NO_CASH_FLOWS}, {@code
   *     MATURED}, {@code INCONSISTENT_SCHEDULE} by dates and kinds, {@code MISSING_FUTURE_AMOUNTS},
   *     then {@code INCONSISTENT_SCHEDULE} by amounts
   */
  public static YieldCashFlows build(YieldInputs inputs, YieldPrices prices, LocalDate settlement) {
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
    if (resolved.payments().isEmpty()) {
      return refused(YieldReason.NO_CASH_FLOWS);
    }
    List<StoredCashFlow> kept = resolved.keptAfter(settlement);
    LocalDate redemptionDate = inputs.redemptionDate();
    boolean allExSeller = kept.isEmpty() && !resolved.dueAfter(settlement).isEmpty();
    if ((redemptionDate != null && !redemptionDate.isAfter(settlement)) || allExSeller) {
      return refused(YieldReason.MATURED);
    }
    List<StoredCashFlow> coupons = resolved.coupons();
    boolean cumulative =
        coupons.isEmpty() || AccrualTimeline.of(inputs, resolved).cumulativeAt(settlement);
    Optional<AccruedInterest> period =
        AccruedInterest.periodAround(coupons, kept, inputs.allotmentDate());
    if (resolved.tied()
        || !datesAndKindsAreConsistent(kept, redemptionDate)
        || (!cumulative && period.isEmpty() && keptHasCoupon(coupons, kept))) {
      return refused(YieldReason.INCONSISTENT_SCHEDULE);
    }
    if (kept.stream().anyMatch(flow -> flow.amount() == null)) {
      return refused(YieldReason.MISSING_FUTURE_AMOUNTS);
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
    return new YieldCashFlows(null, cashFlows(kept), couponDates, cumulative, accrued);
  }

  private static YieldCashFlows refused(YieldReason reason) {
    return new YieldCashFlows(reason, List.of(), List.of(), false, BigDecimal.ZERO);
  }

  private static boolean keptHasCoupon(List<StoredCashFlow> coupons, List<StoredCashFlow> kept) {
    return coupons.stream().anyMatch(kept::contains);
  }

  /** The date and kind checks of step 5.3, apart from a tie and the accrual start. */
  private static boolean datesAndKindsAreConsistent(
      List<StoredCashFlow> kept, @Nullable LocalDate redemptionDate) {
    List<StoredCashFlow> fullRedemptions = ofKind(kept, PaymentKind.FULL_REDEMPTION);
    if (kept.isEmpty() || fullRedemptions.isEmpty()) {
      return false;
    }
    LocalDate lastFull = Objects.requireNonNull(fullRedemptions.getLast().dueDate());
    boolean afterLastFull =
        kept.stream().anyMatch(flow -> Objects.requireNonNull(flow.dueDate()).isAfter(lastFull));
    boolean farFromRedemption =
        redemptionDate != null
            && Math.abs(ChronoUnit.DAYS.between(lastFull, redemptionDate))
                > REDEMPTION_TOLERANCE_DAYS;
    return !afterLastFull && !farFromRedemption;
  }

  /** The amount checks of step 5.5; every kept amount is known. */
  private static boolean amountsAreConsistent(
      List<StoredCashFlow> kept, @Nullable BigDecimal faceValue) {
    if (kept.stream().anyMatch(flow -> Objects.requireNonNull(flow.amount()).signum() < 0)) {
      return false;
    }
    @Nullable BigDecimal face = faceValue != null && faceValue.signum() > 0 ? faceValue : null;
    List<StoredCashFlow> fulls = ofKind(kept, PaymentKind.FULL_REDEMPTION);
    BigDecimal redeemed =
        ResolvedPayments.total(ofKind(kept, PaymentKind.PARTIAL_REDEMPTION))
            .add(ResolvedPayments.total(fulls));
    if (face != null
        && (redeemed.compareTo(face.multiply(HALF)) < 0
            || redeemed.compareTo(face.multiply(FIVE)) > 0)) {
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
