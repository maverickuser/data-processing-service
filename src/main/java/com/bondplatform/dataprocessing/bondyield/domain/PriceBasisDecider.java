package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import org.jspecify.annotations.Nullable;

/**
 * Decides how a bond's BSE close is quoted (LLD section 26.4) from its stored inputs only: no
 * coupon or no building day gives {@code CLEAN}/{@code DEFAULT}; a bond cumulative at its latest
 * building day is {@code ACCRETED}/{@code INFERRED}; then BSE's reported clean prices vote ({@code
 * SOURCE}); then the price path is fitted ({@code INFERRED}); then the yield range ({@code
 * DIRTY}/{@code INFERRED}); otherwise {@code CLEAN}/{@code DEFAULT}. The thresholds are the
 * constants below (section 26.9). Pure and deterministic: the order of the days does not matter.
 */
public final class PriceBasisDecider {

  /** A day votes only when at least ₹1 per ₹100 has accrued. */
  static final BigDecimal MINIMUM_ACCRUED = BigDecimal.ONE;

  /** The half-width of the clean band around 0 and the dirty band around 1 of {@code r}. */
  static final BigDecimal VOTE_BAND = new BigDecimal("0.35");

  /** The fewest votes, together, that can decide. */
  static final int MINIMUM_VOTES = 2;

  /** The winning votes must be at least this many times the losing ones. */
  static final int MAJORITY = 2;

  /** The fewest points of a fit. */
  static final int MINIMUM_POINTS = 8;

  /** The fewest accrual periods holding {@link #MINIMUM_POINTS_PER_PERIOD} points each. */
  static final int MINIMUM_PERIODS = 2;

  /** The fewest points of a period that counts towards {@link #MINIMUM_PERIODS}. */
  static final int MINIMUM_POINTS_PER_PERIOD = 2;

  /** The standard errors on each side of {@code β} that must lie inside one band. */
  static final BigDecimal STANDARD_ERRORS = new BigDecimal("2");

  static final BigDecimal DIRTY_LOW = new BigDecimal("0.7");
  static final BigDecimal DIRTY_HIGH = new BigDecimal("1.3");
  static final BigDecimal CLEAN_LOW = new BigDecimal("-0.3");
  static final BigDecimal CLEAN_HIGH = new BigDecimal("0.3");

  /** The widest gap between the XIRR on {@code DIRTY} and the coupon rate for step 5, inclusive. */
  static final BigDecimal RANGE_COUPON_GAP = new BigDecimal("0.03");

  /** A noisy day has at most this many trades and bonds traded. */
  private static final BigInteger NOISY_AT_MOST = BigInteger.ONE;

  private static final int EVIDENCE_SCALE = 4;
  private static final MathContext CONTEXT = new MathContext(20, RoundingMode.HALF_EVEN);
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  private static final BigDecimal DAYS_IN_YEAR = BigDecimal.valueOf(365);

  /** The two bases the range step computes the XIRR on (step 5). */
  private static final PriceBasisDecision RANGE_CLEAN = PriceBasisDecision.cleanDefault();

  private static final PriceBasisDecision RANGE_DIRTY =
      new PriceBasisDecision(
          PriceBasis.DIRTY, PriceBasisSource.INFERRED, null, 0, 0, 0, null, null);

  /** A placeholder summary key for the range step's XIRRs; the calculation does not read it. */
  private static final Isin RANGE_PROBE = Isin.of("INE000000001");

  private final BondYieldCalculator calculator;

  /**
   * Creates the decider; it holds no state.
   *
   * @param calculator the calculator whose XIRR the range step reads
   */
  public PriceBasisDecider(BondYieldCalculator calculator) {
    this.calculator = calculator;
  }

  /**
   * Decides one bond's price basis from its inputs and its BSE summaries. Only the days of the
   * window {@code (L − 12 months, L]}, {@code L} the latest of {@code days}, are read; the decision
   * names {@code L} as its {@code evidenceThrough}.
   *
   * @param inputs the bond's stored inputs
   * @param days the bond's BSE summaries, at least one, one per trade date, in any order
   * @return the decision with its evidence
   * @throws IllegalArgumentException when {@code days} is empty or repeats a trade date
   */
  public PriceBasisDecision decide(YieldInputs inputs, Collection<BasisEvidenceDay> days) {
    return decide(inputs, days, PriceBasisDecider::assess);
  }

  /** {@link #decide} with the days assessed by {@code assessor}; tests pass the per-day methods. */
  PriceBasisDecision decide(
      YieldInputs inputs,
      Collection<BasisEvidenceDay> days,
      BiFunction<AccrualTimeline, List<BasisEvidenceDay>, List<Assessed>> assessor) {
    List<BasisEvidenceDay> window = window(days);
    LocalDate through = window.getLast().tradeDate();
    AccrualTimeline timeline = AccrualTimeline.of(inputs);
    List<Point> building = new ArrayList<>();
    boolean latestCumulative = false;
    if (timeline.hasCouponDate()) {
      for (Assessed day : assessor.apply(timeline, window)) {
        BigDecimal accrued = day.accrued();
        if (day.builds() && accrued != null) {
          building.add(Point.of(day.day(), day.settlement(), day.period(), accrued));
          latestCumulative = day.cumulative();
        }
      }
    }
    if (building.isEmpty()) {
      return decision(PriceBasis.CLEAN, PriceBasisSource.DEFAULT, through, 0, 0, null);
    }
    if (latestCumulative) {
      return decision(PriceBasis.ACCRETED, PriceBasisSource.INFERRED, through, 0, 0, null);
    }
    List<PriceBasis> votes = building.stream().flatMap(point -> point.vote().stream()).toList();
    int clean = (int) votes.stream().filter(PriceBasis.CLEAN::equals).count();
    int dirty = votes.size() - clean;
    Optional<PriceBasis> reported = majority(clean, dirty);
    if (reported.isPresent()) {
      return decision(reported.get(), PriceBasisSource.SOURCE, through, clean, dirty, null);
    }
    Fit fit = fit(building);
    Optional<PriceBasis> inferred =
        fit == null
            ? Optional.empty()
            : basisOf(fit.slope(), fit.slopeError())
                .filter(basis -> (basis == PriceBasis.DIRTY ? clean : dirty) == 0);
    if (inferred.isPresent()) {
      return decision(inferred.get(), PriceBasisSource.INFERRED, through, clean, dirty, fit);
    }
    return clean == 0 && outOfRangeOnlyClean(inputs, building.getLast())
        ? decision(PriceBasis.DIRTY, PriceBasisSource.INFERRED, through, clean, dirty, fit)
        : decision(PriceBasis.CLEAN, PriceBasisSource.DEFAULT, through, clean, dirty, fit);
  }

  /**
   * The decision in use (calculation version 7, LLD section 26.4): as {@link #decide(YieldInputs,
   * Collection)}, with a bond none of whose days build in the standard pass assessed on the second
   * pass's days (decision 0034), and one with none of those either on the derived repayment's days
   * (decision 0040). A bond with a standard building day is decided as before.
   *
   * @param inputs the bond's stored inputs
   * @param days the bond's BSE summaries, at least one, one per trade date, in any order
   * @return the decision with its evidence
   * @throws IllegalArgumentException when {@code days} is empty or repeats a trade date
   */
  public PriceBasisDecision decideWithSecondPass(
      YieldInputs inputs, Collection<BasisEvidenceDay> days) {
    return decide(inputs, days, PriceBasisDecider::assessInTiers);
  }

  /** The window's days by the first of the three tiers in which any day builds. */
  private static List<Assessed> assessInTiers(
      AccrualTimeline standard, List<BasisEvidenceDay> window) {
    List<Assessed> assessed = assess(standard, window);
    for (AccrualTimeline.Fallback steps :
        List.of(AccrualTimeline.Fallback.SECOND_PASS, AccrualTimeline.Fallback.DERIVED_REPAYMENT)) {
      if (assessed.stream().anyMatch(Assessed::builds)) {
        break;
      }
      assessed = assess(standard.relaxed(steps), window);
    }
    return assessed;
  }

  /**
   * The range step's price conditions on the latest building day (LLD section 26.4, step 5): {@code
   * a ≥ 1.0} per ₹100, the XIRR of the close on {@code CLEAN} is {@code OUT_OF_RANGE} and on {@code
   * DIRTY} is shown, each as {@link BondYieldCalculator#calculate} gives it, and the XIRR on {@code
   * DIRTY} is within {@link #RANGE_COUPON_GAP} of the coupon rate, edges included; a bond without a
   * coupon rate, or with a rate of 0, is not decided by this step.
   */
  boolean outOfRangeOnlyClean(YieldInputs inputs, Point latest) {
    BigDecimal accrued = latest.accrued();
    BigDecimal coupon = inputs.couponRate();
    if (coupon == null
        || coupon.signum() == 0
        || accrued == null
        || accrued.compareTo(MINIMUM_ACCRUED) < 0) {
      return false;
    }
    BasisEvidenceDay day = latest.day();
    YieldPrices prices =
        new YieldPrices(
            RANGE_PROBE,
            day.tradeDate(),
            "BSE",
            day.closePrice(),
            day.faceValue(),
            day.tradedVolume(),
            null);
    YieldFigure onClean = calculator.calculate(prices, inputs, RANGE_CLEAN).xirr();
    YieldFigure onDirty = calculator.calculate(prices, inputs, RANGE_DIRTY).xirr();
    BigDecimal dirty = onDirty.value();
    return onClean.reason() == YieldReason.OUT_OF_RANGE
        && onDirty.reason() == null
        && dirty != null
        && dirty.subtract(coupon).abs().compareTo(RANGE_COUPON_GAP) <= 0;
  }

  /**
   * The vote of one {@code r = (c − w) ÷ a}: clean within {@link #VOTE_BAND} of 0, dirty within it
   * of 1, else none; both edges included.
   */
  static Optional<PriceBasis> voteOf(BigDecimal ratio) {
    if (ratio.abs().compareTo(VOTE_BAND) <= 0) {
      return Optional.of(PriceBasis.CLEAN);
    }
    return ratio.subtract(BigDecimal.ONE).abs().compareTo(VOTE_BAND) <= 0
        ? Optional.of(PriceBasis.DIRTY)
        : Optional.empty();
  }

  /** The basis the votes decide: enough votes, and the larger at least twice the smaller. */
  static Optional<PriceBasis> majority(int clean, int dirty) {
    if (clean + dirty < MINIMUM_VOTES) {
      return Optional.empty();
    }
    if (clean >= MAJORITY * dirty) {
      return Optional.of(PriceBasis.CLEAN);
    }
    return dirty >= MAJORITY * clean ? Optional.of(PriceBasis.DIRTY) : Optional.empty();
  }

  /** The basis whose band holds the whole interval {@code β ± 2σβ}, edges included. */
  static Optional<PriceBasis> basisOf(BigDecimal slope, BigDecimal slopeError) {
    BigDecimal margin = STANDARD_ERRORS.multiply(slopeError);
    BigDecimal low = slope.subtract(margin);
    BigDecimal high = slope.add(margin);
    if (low.compareTo(DIRTY_LOW) >= 0 && high.compareTo(DIRTY_HIGH) <= 0) {
      return Optional.of(PriceBasis.DIRTY);
    }
    return low.compareTo(CLEAN_LOW) >= 0 && high.compareTo(CLEAN_HIGH) <= 0
        ? Optional.of(PriceBasis.CLEAN)
        : Optional.empty();
  }

  /**
   * Fits {@code c = α + γ·t + β·a} by least squares over the points that are not noisy, with {@code
   * σβ} from the residual variance on {@code n − 3} degrees of freedom; centred sums keep the 20
   * digits for the variation. Empty without enough points, without a coupon boundary, or when the
   * fit is singular.
   */
  static @Nullable Fit fit(List<Point> building) {
    List<Point> points = new ArrayList<>();
    Map<LocalDate, Integer> perPeriod = new HashMap<>();
    for (Point point : building) {
      LocalDate period = point.period();
      if (point.fits() && period != null) {
        points.add(point);
        perPeriod.merge(period, 1, Integer::sum);
      }
    }
    long periods = perPeriod.values().stream().filter(n -> n >= MINIMUM_POINTS_PER_PERIOD).count();
    if (points.size() < MINIMUM_POINTS || periods < MINIMUM_PERIODS) {
      return null;
    }
    return fitted(points);
  }

  /** The least-squares fit of the points, or empty when singular or not computable. */
  static @Nullable Fit fitted(List<Point> points) {
    try {
      return solved(points);
    } catch (ArithmeticException singular) {
      return null;
    }
  }

  private static @Nullable Fit solved(List<Point> points) {
    LocalDate first = points.getFirst().day().tradeDate();
    int n = points.size();
    BigDecimal[] t = new BigDecimal[n];
    BigDecimal[] a = new BigDecimal[n];
    BigDecimal[] c = new BigDecimal[n];
    for (int i = 0; i < n; i++) {
      Point point = points.get(i);
      t[i] =
          BigDecimal.valueOf(ChronoUnit.DAYS.between(first, point.day().tradeDate()))
              .divide(DAYS_IN_YEAR, CONTEXT);
      a[i] = point.accrued();
      c[i] = point.close();
    }
    centre(t);
    centre(a);
    centre(c);
    BigDecimal stt = dot(t, t);
    BigDecimal saa = dot(a, a);
    BigDecimal sta = dot(t, a);
    BigDecimal stc = dot(t, c);
    BigDecimal sac = dot(a, c);
    BigDecimal determinant = stt.multiply(saa, CONTEXT).subtract(sta.multiply(sta, CONTEXT));
    if (determinant.signum() == 0) {
      return null;
    }
    BigDecimal slope =
        stt.multiply(sac, CONTEXT)
            .subtract(sta.multiply(stc, CONTEXT))
            .divide(determinant, CONTEXT);
    BigDecimal trend =
        saa.multiply(stc, CONTEXT)
            .subtract(sta.multiply(sac, CONTEXT))
            .divide(determinant, CONTEXT);
    BigDecimal residuals = BigDecimal.ZERO;
    for (int i = 0; i < n; i++) {
      BigDecimal residual =
          c[i].subtract(trend.multiply(t[i], CONTEXT)).subtract(slope.multiply(a[i], CONTEXT));
      residuals = residuals.add(residual.multiply(residual, CONTEXT), CONTEXT);
    }
    BigDecimal variance =
        residuals
            .divide(BigDecimal.valueOf(n - 3L), CONTEXT)
            .multiply(stt, CONTEXT)
            .divide(determinant, CONTEXT);
    return new Fit(n, slope, variance.max(BigDecimal.ZERO).sqrt(CONTEXT));
  }

  private static void centre(BigDecimal[] values) {
    BigDecimal sum = BigDecimal.ZERO;
    for (BigDecimal value : values) {
      sum = sum.add(value, CONTEXT);
    }
    BigDecimal mean = sum.divide(BigDecimal.valueOf(values.length), CONTEXT);
    for (int i = 0; i < values.length; i++) {
      values[i] = values[i].subtract(mean, CONTEXT);
    }
  }

  private static BigDecimal dot(BigDecimal[] left, BigDecimal[] right) {
    BigDecimal sum = BigDecimal.ZERO;
    for (int i = 0; i < left.length; i++) {
      sum = sum.add(left[i].multiply(right[i], CONTEXT), CONTEXT);
    }
    return sum;
  }

  /**
   * Assesses each day of a window, oldest first, as {@link AccrualTimeline}'s per-day methods would
   * (LLD section 26.4, "Days and runs"): the days are split into runs of one build key (the
   * breakpoints on or before {@code S}, the face value and the coupon dates after {@code S}); the
   * build check, the cumulative test and the coupon period are computed at each run's first day and
   * reused for the run; {@code A} is evaluated at each day's own {@code S}.
   */
  static List<Assessed> assess(AccrualTimeline timeline, List<BasisEvidenceDay> window) {
    List<LocalDate> breakpoints = timeline.breakpoints();
    List<Assessed> assessed = new ArrayList<>();
    int passed = 0;
    @Nullable RunKey key = null;
    boolean builds = false;
    boolean cumulative = false;
    Optional<AccruedInterest> period = Optional.empty();
    for (BasisEvidenceDay day : window) {
      LocalDate settlement = SettlementDate.of(day.tradeDate());
      while (passed < breakpoints.size() && !breakpoints.get(passed).isAfter(settlement)) {
        passed++;
      }
      // A later step bounds a unit redemption by the close, so its bound is part of the key.
      @Nullable BigDecimal close = timeline.readsClose() ? day.closePrice() : null;
      boolean plausible =
          day.faceValue() == null || UnitRedemption.priceIsPlausible(close, day.faceValue());
      RunKey next =
          new RunKey(passed, day.faceValue(), timeline.couponDatesAfter(settlement), plausible);
      if (!next.equals(key)) {
        key = next;
        builds = timeline.buildsAt(settlement, day.faceValue(), close);
        AccrualTimeline onDay = timeline.on(settlement, day.faceValue(), close);
        cumulative = onDay.cumulativeAt(settlement);
        period = onDay.periodAt(settlement, day.faceValue());
      }
      BigDecimal accrued =
          cumulative
              ? BigDecimal.ZERO
              : period
                  .filter(found -> found.amount() != null)
                  .map(found -> found.at(settlement))
                  .orElse(null);
      assessed.add(
          new Assessed(
              day,
              settlement,
              builds,
              cumulative,
              period.map(AccruedInterest::next).orElse(null),
              accrued));
    }
    return assessed;
  }

  /**
   * The build key of a run: the breakpoints on or before {@code S}, the face value (by {@code
   * equals}, scale included), the coupon dates after {@code S} and whether the close passes the
   * unit redemption's bound.
   */
  private record RunKey(
      int breakpointsPassed,
      @Nullable BigDecimal faceValue,
      List<LocalDate> couponsAfter,
      boolean closePlausible) {}

  /**
   * One day as the per-day methods of {@link AccrualTimeline} see it.
   *
   * @param day the summary
   * @param settlement its settlement date {@code S}
   * @param builds {@link AccrualTimeline#buildsAt}
   * @param cumulative {@link AccrualTimeline#cumulativeAt}
   * @param period {@link AccrualTimeline#periodOf}, or {@code null}
   * @param accrued {@link AccrualTimeline#accruedAt}, or {@code null}
   */
  record Assessed(
      BasisEvidenceDay day,
      LocalDate settlement,
      boolean builds,
      boolean cumulative,
      @Nullable LocalDate period,
      @Nullable BigDecimal accrued) {}

  /** The days of the window, oldest first. */
  private static List<BasisEvidenceDay> window(Collection<BasisEvidenceDay> days) {
    List<BasisEvidenceDay> sorted =
        days.stream().sorted(Comparator.comparing(BasisEvidenceDay::tradeDate)).toList();
    if (sorted.isEmpty()) {
      throw new IllegalArgumentException("A price basis decision needs a BSE summary");
    }
    for (int i = 1; i < sorted.size(); i++) {
      if (sorted.get(i).tradeDate().equals(sorted.get(i - 1).tradeDate())) {
        throw new IllegalArgumentException("A trade date is repeated");
      }
    }
    LocalDate start = VolumePeriod.TWELVE_MONTHS.windowStartExclusive(sorted.getLast().tradeDate());
    return sorted.stream().filter(day -> day.tradeDate().isAfter(start)).toList();
  }

  private static PriceBasisDecision decision(
      PriceBasis basis,
      PriceBasisSource source,
      LocalDate through,
      int clean,
      int dirty,
      @Nullable Fit fit) {
    return new PriceBasisDecision(
        basis,
        source,
        through,
        clean,
        dirty,
        fit == null ? 0 : fit.points(),
        fit == null ? null : fit.slope().setScale(EVIDENCE_SCALE, RoundingMode.HALF_EVEN),
        fit == null ? null : fit.slopeError().setScale(EVIDENCE_SCALE, RoundingMode.HALF_EVEN));
  }

  /** A fit's points, {@code β} and {@code σβ}, unrounded. */
  record Fit(int points, BigDecimal slope, BigDecimal slopeError) {}

  /**
   * A building day: its coupon period {@code N}, its close {@code c} and accrued interest {@code a}
   * per ₹100 of face value ({@code null} without a close or a face value above 0), and its reported
   * price {@code w}.
   */
  record Point(
      BasisEvidenceDay day,
      LocalDate settlement,
      @Nullable LocalDate period,
      @Nullable BigDecimal close,
      @Nullable BigDecimal accrued) {

    static Point of(
        BasisEvidenceDay day,
        LocalDate settlement,
        @Nullable LocalDate period,
        BigDecimal accruedInterest) {
      BigDecimal face = day.faceValue();
      if (face == null || face.signum() <= 0) {
        return new Point(day, settlement, period, null, null);
      }
      BigDecimal close = day.closePrice();
      return new Point(
          day,
          settlement,
          period,
          close == null ? null : close.multiply(HUNDRED).divide(face, CONTEXT),
          accruedInterest.multiply(HUNDRED).divide(face, CONTEXT));
    }

    /** The day's vote: {@code c}, {@code w} above 0 and {@code a ≥ 1.0}, else none. */
    Optional<PriceBasis> vote() {
      BigDecimal reported = day.weightedAveragePrice();
      if (close == null
          || accrued == null
          || reported == null
          || close.signum() <= 0
          || reported.signum() <= 0
          || accrued.compareTo(MINIMUM_ACCRUED) < 0) {
        return Optional.empty();
      }
      return voteOf(close.subtract(reported).divide(accrued, CONTEXT));
    }

    /** Whether the day enters the fit: {@code c} above 0 and not noisy. */
    boolean fits() {
      BigInteger trades = day.numberOfTrades();
      BigInteger volume = day.tradedVolume();
      boolean noisy =
          trades == null
              || volume == null
              || (trades.compareTo(NOISY_AT_MOST) <= 0 && volume.compareTo(NOISY_AT_MOST) <= 0);
      return !noisy && close != null && close.signum() > 0;
    }
  }
}
