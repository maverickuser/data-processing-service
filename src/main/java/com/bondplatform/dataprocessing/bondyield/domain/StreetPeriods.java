package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.bondyield.domain.YieldCashFlows.CashFlow;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.InterestSchedule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The ISMA periods {@code tᵢ} from settlement to each cash flow, and the compounding they go with
 * (LLD section 24.5), aligned with QuantLib's {@code ActualActual(ISMA, schedule)}. Pure.
 *
 * @param compounding how often the street yield compounds
 * @param periods the periods to each cash flow, in the order of the cash flows, positive and
 *     ascending, at 25 significant digits
 */
public record StreetPeriods(StreetCompounding compounding, List<BigDecimal> periods) {

  private static final int ANNUAL_MONTHS = 12;

  /** Keeps an unmodifiable copy of the periods. */
  public StreetPeriods {
    periods = List.copyOf(periods);
  }

  /**
   * Builds the periods of a bond whose cash flows exist.
   *
   * @param flows the cash flows, with a null reason
   * @param settlement the settlement date
   * @param allotmentDate the start of the first period when no coupon date precedes settlement, or
   *     {@code null}
   * @param redemptionDate the redemption date, or {@code null}
   * @return the compounding and periods, or empty when the interest dates fit no regular frequency
   *     (reason {@code IRREGULAR_SCHEDULE}, no street yield)
   * @throws IllegalArgumentException when {@code flows} has none
   */
  public static Optional<StreetPeriods> of(
      YieldCashFlows flows,
      LocalDate settlement,
      @Nullable LocalDate allotmentDate,
      @Nullable LocalDate redemptionDate) {
    if (flows.cashFlows().isEmpty()) {
      throw new IllegalArgumentException("a bond with cash flows is required");
    }
    List<LocalDate> dates = flows.cashFlows().stream().map(CashFlow::dueDate).toList();
    if (flows.cumulative()) {
      return Optional.of(yearly(settlement, dates));
    }
    InterestFrequency frequency =
        InterestSchedule.of(flows.couponDates(), settlement).frequency(redemptionDate, settlement);
    return StreetCompounding.of(frequency)
        .map(
            compounding ->
                frequency == InterestFrequency.AT_MATURITY
                    ? yearly(settlement, dates)
                    : new StreetPeriods(
                        compounding,
                        couponPeriods(
                            compounding,
                            frequency,
                            flows.couponDates(),
                            dates,
                            settlement,
                            allotmentDate)));
  }

  /** Zero-coupon and paid-at-maturity bonds: whole years back from each date plus a share. */
  private static StreetPeriods yearly(LocalDate settlement, List<LocalDate> dates) {
    return new StreetPeriods(
        StreetCompounding.YEARLY,
        dates.stream().map(date -> isma(settlement, date, ANNUAL_MONTHS)).toList());
  }

  /** Periods along the coupon dates, with the partial periods of off-cycle cash flows. */
  private static List<BigDecimal> couponPeriods(
      StreetCompounding compounding,
      InterestFrequency frequency,
      List<LocalDate> couponDates,
      List<LocalDate> dates,
      LocalDate settlement,
      @Nullable LocalDate allotmentDate) {
    int months = compounding.months();
    List<LocalDate> after = couponDates.stream().filter(date -> date.isAfter(settlement)).toList();
    if (after.isEmpty()) {
      return dates.stream().map(date -> isma(settlement, date, months)).toList();
    }
    @Nullable LocalDate start =
        couponDates.stream()
            .filter(date -> !date.isAfter(settlement))
            .reduce((earlier, later) -> later)
            .orElse(allotmentDate);
    LocalDate first = after.getFirst();
    List<BigDecimal> at = new ArrayList<>();
    if (start != null && isRegular(frequency, start, first)) {
      at.add(share(settlement, first, start, first));
    } else {
      at.add(isma(settlement, first, months));
    }
    for (int i = 1; i < after.size(); i++) {
      LocalDate previous = after.get(i - 1);
      BigDecimal step =
          isRegular(frequency, previous, after.get(i))
              ? BigDecimal.ONE
              : isma(previous, after.get(i), months);
      at.add(at.get(i - 1).add(step));
    }
    List<BigDecimal> periods = new ArrayList<>();
    for (LocalDate date : dates) {
      periods.add(periodAt(date, after, at, start, months));
    }
    return stubbed(periods, dates, after, at);
  }

  /**
   * Re-places the cash flows inside a coupon gap that the share of the gap would carry to or past
   * the gap's end. The share of a gap lies in 0 to 1, but the gap's own step {@code at(next) -
   * at(previous)} is shorter than 1 for a short stub, so an off-cycle cash flow late in a stub got
   * a period at or after the next coupon date's and the periods stopped ascending. In such a gap
   * every cash flow gets {@code at(previous) + share · step} instead, so each stays strictly inside
   * the gap; a gap where no cash flow overshoots keeps the periods it had.
   */
  private static List<BigDecimal> stubbed(
      List<BigDecimal> periods, List<LocalDate> dates, List<LocalDate> after, List<BigDecimal> at) {
    List<BigDecimal> placed = new ArrayList<>(periods);
    for (int next = 1; next < after.size(); next++) {
      LocalDate from = after.get(next - 1);
      LocalDate to = after.get(next);
      List<Integer> inside = new ArrayList<>();
      boolean overshoots = false;
      for (int i = 0; i < dates.size(); i++) {
        if (dates.get(i).isAfter(from) && dates.get(i).isBefore(to)) {
          inside.add(i);
          overshoots |= periods.get(i).compareTo(at.get(next)) >= 0;
        }
      }
      if (overshoots) {
        BigDecimal step = at.get(next).subtract(at.get(next - 1));
        for (int i : inside) {
          placed.set(i, at.get(next - 1).add(share(from, dates.get(i), from, to).multiply(step)));
        }
      }
    }
    return placed;
  }

  /** The period of one cash flow date given the periods of the coupon dates after settlement. */
  private static BigDecimal periodAt(
      LocalDate date,
      List<LocalDate> after,
      List<BigDecimal> at,
      @Nullable LocalDate start,
      int months) {
    int next = 0;
    while (next < after.size() && after.get(next).isBefore(date)) {
      next++;
    }
    if (next < after.size() && after.get(next).equals(date)) {
      return at.get(next);
    }
    if (next == after.size()) {
      return at.getLast().add(isma(after.getLast(), date, months));
    }
    if (next > 0) {
      return at.get(next - 1)
          .add(share(after.get(next - 1), date, after.get(next - 1), after.get(next)));
    }
    BigDecimal back =
        start == null
            ? isma(date, after.getFirst(), months)
            : share(date, after.getFirst(), start, after.getFirst());
    BigDecimal period = at.getFirst().subtract(back);
    // A first period far from regular can put the share past the start; the ISMA count never does.
    return period.signum() > 0
        ? period
        : at.getFirst().subtract(isma(date, after.getFirst(), months));
  }

  private static boolean isRegular(InterestFrequency frequency, LocalDate from, LocalDate to) {
    return InterestFrequency.forGap(ChronoUnit.DAYS.between(from, to))
        .filter(frequency::equals)
        .isPresent();
  }

  /**
   * The days from {@code from} to {@code to} as a share of the days from {@code lo} to {@code hi}.
   */
  private static BigDecimal share(LocalDate from, LocalDate to, LocalDate lo, LocalDate hi) {
    return BigDecimal.valueOf(ChronoUnit.DAYS.between(from, to))
        .divide(BigDecimal.valueOf(ChronoUnit.DAYS.between(lo, hi)), DecimalMath.FUNCTION_CONTEXT);
  }

  /**
   * {@code B(x, d)}: whole notional periods of {@code months} counted back from {@code d} while
   * they stay after {@code x}, plus the share of the notional period containing {@code x}. End of
   * month is clipped.
   *
   * @param x the earlier date
   * @param d the later date, after {@code x}
   * @param months the length of a period
   * @return the number of periods
   */
  static BigDecimal isma(LocalDate x, LocalDate d, int months) {
    // Starts one period short, which never overshoots, then walks to the last period after x.
    int whole = (int) Math.max(0, ChronoUnit.MONTHS.between(x, d) / months - 1);
    while (d.minusMonths((long) months * (whole + 1)).isAfter(x)) {
      whole++;
    }
    LocalDate high = d.minusMonths((long) months * whole);
    LocalDate low = d.minusMonths((long) months * (whole + 1));
    return BigDecimal.valueOf(whole).add(share(x, high, low, high));
  }
}
