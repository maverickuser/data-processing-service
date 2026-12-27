package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.Adjustment;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.AdjustmentCode;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.Mismatch;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair.MismatchCode;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Judges a bond's published coupons against its terms and repairs only what they prove (LLD section
 * 28.3, decision 0038). Pure: {@link #check} is the only entry and keeps no state between calls.
 */
public final class ScheduleCheck {

  private static final BigDecimal ONE_PAISA = new BigDecimal("0.01");

  /** A coupon this many days or fewer before the redemption is the final one. */
  private static final long FINAL_WINDOW_DAYS = 14;

  /** An off-grid final coupon's stub starts more than this many days before it. */
  private static final long GRID_SLACK_DAYS = 10;

  private static final long LONGEST_RECORD_OFFSET_DAYS = 60;

  private static final String ADDED_EVENT = "Interest";

  /** Where a judged date stands: the final coupon date, or one before it. */
  private enum Position {
    EARLIER,
    FINAL
  }

  /** One coupon date: a published interest, or the excess inside the redemption. */
  private record Coupon(
      LocalDate date, @Nullable BigDecimal amount, @Nullable LocalDate recordDate) {}

  /** A coupon to add or correct, before its record date is known. */
  private record Planned(
      LocalDate date,
      AdjustmentCode code,
      @Nullable Coupon published,
      BigDecimal amount,
      LocalDate periodStart) {}

  private final CouponTerms terms;
  private final TermsArithmetic arithmetic;
  private final List<StoredCashFlow> payments;
  private final LocalDate settlement;
  private final StoredCashFlow redemption;
  private final LocalDate redemptionDue;

  /** The redemption less the face value when that is a coupon or a premium, otherwise null. */
  private final @Nullable BigDecimal excess;

  private final BigDecimal face;
  private final List<Planned> planned = new ArrayList<>();
  private final List<Mismatch> mismatches = new ArrayList<>();

  private ScheduleCheck(
      CouponTerms terms, BigDecimal face, List<StoredCashFlow> payments, LocalDate settlement) {
    this.terms = terms;
    this.face = face;
    this.arithmetic = new TermsArithmetic(terms, face);
    this.payments = payments;
    this.settlement = settlement;
    this.redemption =
        payments.stream()
            .filter(flow -> PaymentKind.of(flow.eventType()) == PaymentKind.FULL_REDEMPTION)
            .filter(this::isKept)
            .reduce((earlier, later) -> later)
            .orElseThrow(() -> new IllegalArgumentException("No kept full redemption"));
    this.redemptionDue = Objects.requireNonNull(redemption.dueDate());
    BigDecimal over = Objects.requireNonNull(redemption.amount()).subtract(face);
    this.excess = over.compareTo(ONE_PAISA) > 0 ? over : null;
  }

  /**
   * Checks a bond the conditions of section 28.2 cover.
   *
   * @param terms the bond's complete terms
   * @param face the face value of one bond, above 0
   * @param payments the resolved payments in payment order, past ones included
   * @param settlement the settlement date
   * @return whether the excess is a premium, the schedule agrees, is repaired, or is refused
   * @throws IllegalArgumentException if no full redemption is kept (a defect of the caller)
   */
  public static ScheduleOutcome check(
      CouponTerms terms, BigDecimal face, List<StoredCashFlow> payments, LocalDate settlement) {
    return new ScheduleCheck(terms, face, payments, settlement).run();
  }

  /**
   * Every date on which a check of these payments can add a coupon or an added coupon's record date
   * can fall, so a caller reusing results across settlement dates can split at them.
   *
   * @param terms the bond's complete terms
   * @param payments the resolved payments in payment order
   * @return the dates, in no particular order
   */
  static List<LocalDate> possibleDates(CouponTerms terms, List<StoredCashFlow> payments) {
    List<LocalDate> published =
        payments.stream()
            .filter(ScheduleCheck::isCouponOrRedemption)
            .map(flow -> Objects.requireNonNull(flow.dueDate()))
            .distinct()
            .sorted()
            .toList();
    List<LocalDate> added = new ArrayList<>();
    int months = 12 / terms.frequency();
    for (int i = 1; i < published.size(); i++) {
      LocalDate from = published.get(i - 1);
      LocalDate to = published.get(i);
      added.add(to);
      for (int j = 1; from.plusMonths((long) j * months).isBefore(to); j++) {
        added.add(from.plusMonths((long) j * months));
      }
    }
    List<LocalDate> dates = new ArrayList<>(added);
    recordOffset(payments)
        .ifPresent(offset -> added.forEach(date -> dates.add(date.minusDays(offset))));
    return dates;
  }

  private static boolean isCouponOrRedemption(StoredCashFlow flow) {
    PaymentKind kind = PaymentKind.of(flow.eventType());
    BigDecimal amount = flow.amount();
    return kind == PaymentKind.FULL_REDEMPTION
        || (kind == PaymentKind.INTEREST && (amount == null || amount.signum() > 0));
  }

  private ScheduleOutcome run() {
    if (isPremium()) {
      return new ScheduleOutcome.NotChecked();
    }
    List<Coupon> coupons = coupons();
    judgeAll(coupons);
    if (terms.singleRate() && !planned.isEmpty()) {
      requireProof(coupons);
    }
    Optional<Mismatch> earliest = mismatches.stream().min(Comparator.comparing(Mismatch::dueDate));
    if (earliest.isPresent()) {
      return new ScheduleOutcome.Mismatched(
          new ScheduleRepair(terms.frequency(), List.of(), earliest.get()));
    }
    if (planned.isEmpty()) {
      return new ScheduleOutcome.Agrees();
    }
    List<Adjustment> adjustments =
        planned.stream().map(this::adjustment).sorted(byDueDate()).toList();
    return new ScheduleOutcome.Repaired(
        new ScheduleRepair(terms.frequency(), adjustments, null), repaired(adjustments));
  }

  private static Comparator<Adjustment> byDueDate() {
    return Comparator.comparing(Adjustment::dueDate);
  }

  private boolean isKept(StoredCashFlow flow) {
    LocalDate record = flow.recordDate();
    return Objects.requireNonNull(flow.dueDate()).isAfter(settlement)
        && (record == null || record.isAfter(settlement));
  }

  /** Judged whether or not ex-interest: the seller's coupon still bounds the periods after it. */
  private boolean isDue(Coupon coupon) {
    return coupon.date().isAfter(settlement);
  }

  /**
   * Whether the excess over the face value is not a coupon (section 28.2, condition 5): interest is
   * due near the redemption, the redemptions file was not read, or it is above one full coupon.
   */
  private boolean isPremium() {
    return excess != null
        && (payments.stream()
                .anyMatch(
                    flow ->
                        PaymentKind.of(flow.eventType()) == PaymentKind.INTEREST
                            && inFinalWindow(Objects.requireNonNull(flow.dueDate())))
            || !terms.redemptionTypeStored()
            || arithmetic.aboveFull(excess));
  }

  private boolean inFinalWindow(LocalDate date) {
    return !date.isAfter(redemptionDue)
        && !date.isBefore(redemptionDue.minusDays(FINAL_WINDOW_DAYS));
  }

  /** The coupon dates, ascending: interest above 0 or not stored, and the excess as one. */
  private List<Coupon> coupons() {
    List<Coupon> coupons = new ArrayList<>();
    for (StoredCashFlow flow : payments) {
      BigDecimal amount = flow.amount();
      if (PaymentKind.of(flow.eventType()) == PaymentKind.INTEREST
          && (amount == null || amount.signum() > 0)) {
        coupons.add(new Coupon(Objects.requireNonNull(flow.dueDate()), amount, flow.recordDate()));
      }
    }
    if (excess != null) {
      coupons.add(new Coupon(redemptionDue, excess, redemption.recordDate()));
    }
    coupons.sort(Comparator.comparing(Coupon::date));
    return coupons;
  }

  private void judgeAll(List<Coupon> coupons) {
    @Nullable Coupon last =
        coupons.stream()
            .filter(coupon -> inFinalWindow(coupon.date()))
            .reduce((earlier, later) -> later)
            .orElse(null);
    LocalDate finalDate = last == null ? redemptionDue : last.date();
    for (Coupon coupon : coupons) {
      if (coupon.date().isBefore(finalDate) && isDue(coupon)) {
        judge(coupons, coupon.date(), coupon, Position.EARLIER);
      }
    }
    if (last == null || isDue(last)) {
      judge(coupons, finalDate, last, Position.FINAL);
    }
  }

  /** Applies the first row of section 28.3's table that fits one judged date. */
  private void judge(
      List<Coupon> coupons, LocalDate date, @Nullable Coupon published, Position position) {
    Optional<LocalDate> previous =
        coupons.stream()
            .map(Coupon::date)
            .filter(other -> other.isBefore(date))
            .reduce((earlier, later) -> later);
    // A coupon without a stored amount (only an ex-interest one reaches the check) bounds the
    // periods around it, but nothing is judged on its date.
    if (previous.isEmpty() || (published != null && published.amount() == null)) {
      return;
    }
    LocalDate start = previous.get();
    BigDecimal amount =
        published == null ? BigDecimal.ZERO : Objects.requireNonNull(published.amount());
    if (terms.singleRate()) {
      judgeSingle(start, date, published, amount, position);
    } else {
      judgeNotSingle(start, date, amount, position);
    }
  }

  private void judgeSingle(
      LocalDate start,
      LocalDate date,
      @Nullable Coupon published,
      BigDecimal amount,
      Position position) {
    long days = ChronoUnit.DAYS.between(start, date);
    boolean missing = amount.signum() == 0;
    boolean full = arithmetic.nearFull(amount);
    if (!missing && arithmetic.spans(days, 1) && (full || arithmetic.proRata(amount, days))) {
      return;
    }
    if (arithmetic.spans(days, 1) && missing && position == Position.FINAL) {
      planned.add(
          new Planned(date, AdjustmentCode.FINAL_COUPON_ADDED, null, arithmetic.full(), start));
      return;
    }
    int periods = arithmetic.gapPeriods(days);
    if (!missing && periods > 0 && full) {
      addGrid(start, periods - 1);
      return;
    }
    if (arithmetic.isLong(days)) {
      judgeLong(start, date, published, amount, position);
      return;
    }
    if (!arithmetic.isShort(days)) {
      refuse(MismatchCode.COUPON_AMOUNT, date, amount, arithmetic.full());
      return;
    }
    if (position == Position.EARLIER) {
      refuse(MismatchCode.PAYMENT_DATES, date, amount, null);
      return;
    }
    BigDecimal stub = arithmetic.stub(start, date);
    if (missing) {
      planned.add(new Planned(date, AdjustmentCode.FINAL_COUPON_ADDED, null, stub, start));
    } else if (full && arithmetic.belowFull(stub)) {
      planned.add(new Planned(date, AdjustmentCode.FINAL_COUPON_PRORATED, published, stub, start));
    } else if (!arithmetic.proRata(amount, days)) {
      refuse(MismatchCode.COUPON_AMOUNT, date, amount, stub);
    }
  }

  /** A period above a regular one that is not a gap of full coupons. */
  private void judgeLong(
      LocalDate start,
      LocalDate date,
      @Nullable Coupon published,
      BigDecimal amount,
      Position position) {
    if (position == Position.FINAL
        && amount.signum() > 0
        && arithmetic.proRata(amount, ChronoUnit.DAYS.between(start, date))) {
      return;
    }
    int grid = position == Position.FINAL ? gridDatesBefore(start, date) : 0;
    if (grid > 0
        && published != null
        && arithmetic.nearStub(amount, arithmetic.gridDate(start, grid), date)) {
      addGrid(start, grid);
      return;
    }
    refuse(MismatchCode.LONG_PERIOD, date, amount, null);
  }

  /**
   * Amounts are not judged (section 28.3, a rate that is not single): only a missing date, and a
   * final full coupon on a short period, are refused, the rest by their dates.
   */
  private void judgeNotSingle(
      LocalDate start, LocalDate date, BigDecimal amount, Position position) {
    long days = ChronoUnit.DAYS.between(start, date);
    if (position == Position.FINAL && amount.signum() == 0) {
      refuse(MismatchCode.RATE_NOT_SINGLE, date, amount, null);
    } else if (arithmetic.spans(days, 1)) {
      return;
    } else if (arithmetic.isShort(days)) {
      if (position == Position.EARLIER) {
        refuse(MismatchCode.PAYMENT_DATES, date, amount, null);
      } else if (arithmetic.nearFull(amount)) {
        refuse(MismatchCode.RATE_NOT_SINGLE, date, amount, null);
      }
    } else if (position == Position.EARLIER || !arithmetic.proRata(amount, days)) {
      int grid = position == Position.FINAL ? gridDatesBefore(start, date) : 0;
      boolean gap =
          arithmetic.gapPeriods(days) > 0
              || (grid > 0 && arithmetic.nearStub(amount, arithmetic.gridDate(start, grid), date));
      refuse(gap ? MismatchCode.RATE_NOT_SINGLE : MismatchCode.LONG_PERIOD, date, amount, null);
    }
  }

  /** The regular coupon dates after the start and more than the slack before the end. */
  private int gridDatesBefore(LocalDate start, LocalDate end) {
    int count = 0;
    while (arithmetic.gridDate(start, count + 1).isBefore(end.minusDays(GRID_SLACK_DAYS))) {
      count++;
    }
    return count;
  }

  private void addGrid(LocalDate start, int count) {
    for (int j = 1; j <= count; j++) {
      planned.add(
          new Planned(
              arithmetic.gridDate(start, j),
              AdjustmentCode.MISSING_COUPON_ADDED,
              null,
              arithmetic.full(),
              arithmetic.gridDate(start, j - 1)));
    }
  }

  private void refuse(
      MismatchCode code, LocalDate date, BigDecimal published, @Nullable BigDecimal expected) {
    mismatches.add(new Mismatch(code, date, published.signum() == 0 ? null : published, expected));
  }

  /**
   * The proofs a repair needs: a rate confirmed by the stored coupon rate and a published coupon,
   * and a record date for each added coupon.
   */
  private void requireProof(List<Coupon> coupons) {
    LocalDate first =
        planned.stream().map(Planned::date).min(Comparator.naturalOrder()).orElseThrow();
    if (!terms.couponRateStored() || !rateConfirmed(coupons)) {
      refuse(MismatchCode.RATE_NOT_CONFIRMED, first, BigDecimal.ZERO, null);
    }
    if (recordOffset(payments).isEmpty()) {
      planned.stream()
          .filter(this::needsRecordDate)
          .map(Planned::date)
          .min(Comparator.naturalOrder())
          .ifPresent(date -> refuse(MismatchCode.NO_RECORD_DATE, date, BigDecimal.ZERO, null));
    }
  }

  /** An added coupon after settlement; a corrected one keeps its own record date. */
  private boolean needsRecordDate(Planned coupon) {
    return coupon.published() == null && coupon.date().isAfter(settlement);
  }

  /**
   * Whether the latest published coupon of a regular period, other than a corrected one, is a full
   * coupon or the period's pro rata.
   */
  private boolean rateConfirmed(List<Coupon> coupons) {
    for (int index = coupons.size() - 1; index > 0; index--) {
      Coupon coupon = coupons.get(index);
      BigDecimal amount = coupon.amount();
      long days = ChronoUnit.DAYS.between(coupons.get(index - 1).date(), coupon.date());
      boolean corrected =
          planned.stream().map(Planned::published).anyMatch(published -> coupon.equals(published));
      if (amount != null && !corrected && arithmetic.spans(days, 1)) {
        return arithmetic.nearFull(amount) || arithmetic.proRata(amount, days);
      }
    }
    return false;
  }

  /** The offset of the latest published interest with a record date, when from 0 to 60 days. */
  private static Optional<Long> recordOffset(List<StoredCashFlow> payments) {
    return payments.stream()
        .filter(flow -> PaymentKind.of(flow.eventType()) == PaymentKind.INTEREST)
        .filter(flow -> flow.recordDate() != null)
        .reduce((earlier, later) -> later)
        .map(
            flow ->
                ChronoUnit.DAYS.between(
                    Objects.requireNonNull(flow.recordDate()),
                    Objects.requireNonNull(flow.dueDate())))
        .filter(days -> days >= 0 && days <= LONGEST_RECORD_OFFSET_DAYS);
  }

  /**
   * The due date less the published offset, but never later than the record date of a payment
   * published after it: a buyer too late for that one is too late for this earlier coupon.
   */
  private LocalDate addedRecordDate(LocalDate due) {
    LocalDate offset = due.minusDays(recordOffset(payments).orElseThrow());
    return payments.stream()
        .filter(ScheduleCheck::isCouponOrRedemption)
        .filter(flow -> Objects.requireNonNull(flow.dueDate()).isAfter(due))
        .map(StoredCashFlow::recordDate)
        .filter(Objects::nonNull)
        .map(Objects::requireNonNull)
        .filter(later -> later.isBefore(offset))
        .min(Comparator.naturalOrder())
        .orElse(offset);
  }

  private Adjustment adjustment(Planned coupon) {
    Coupon published = coupon.published();
    @Nullable LocalDate recordDate = null;
    if (published != null) {
      recordDate = published.recordDate();
    } else if (needsRecordDate(coupon)) {
      recordDate = addedRecordDate(coupon.date());
    }
    return new Adjustment(
        coupon.date(),
        coupon.code(),
        published == null ? null : published.amount(),
        coupon.amount(),
        recordDate,
        coupon.periodStart(),
        Math.toIntExact(ChronoUnit.DAYS.between(coupon.periodStart(), coupon.date())),
        terms.largestRate());
  }

  /**
   * The payments with the adjustments applied: an interest row of the date is replaced; a coupon
   * corrected inside the redemption leaves the redemption the face value.
   */
  private List<StoredCashFlow> repaired(List<Adjustment> adjustments) {
    List<StoredCashFlow> repaired = new ArrayList<>(payments);
    for (Adjustment adjustment : adjustments) {
      boolean removed =
          repaired.removeIf(
              flow ->
                  PaymentKind.of(flow.eventType()) == PaymentKind.INTEREST
                      && adjustment.dueDate().equals(flow.dueDate()));
      if (adjustment.code() == AdjustmentCode.FINAL_COUPON_PRORATED && !removed) {
        repaired.set(repaired.indexOf(redemption), withAmount(redemption, face));
      }
      repaired.add(
          new StoredCashFlow(
              ADDED_EVENT,
              adjustment.dueDate(),
              adjustment.recordDate(),
              adjustment.coupon(),
              null,
              redemption.firstRecordedAt()));
    }
    repaired.sort(
        Comparator.comparing((StoredCashFlow flow) -> Objects.requireNonNull(flow.dueDate()))
            .thenComparing(flow -> PaymentKind.of(flow.eventType())));
    return repaired;
  }

  private static StoredCashFlow withAmount(StoredCashFlow flow, BigDecimal amount) {
    return new StoredCashFlow(
        flow.eventType(),
        flow.dueDate(),
        flow.recordDate(),
        amount,
        flow.newFaceValue(),
        flow.firstRecordedAt());
  }
}
