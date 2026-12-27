package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.Converged;
import com.bondplatform.dataprocessing.bondyield.domain.SolveOutcome.OutOfRange;
import com.bondplatform.dataprocessing.bondyield.domain.YieldCashFlows.CashFlow;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Computes the three yield figures of one daily market summary (LLD sections 24.3 to 24.6): the
 * headline XIRR at the close price, the street yield at the coupon frequency, and the XIRR at the
 * volume-weighted price, each read on the bond's price basis (section 24.4, decision 0028) and
 * solved on the dirty price. The record's version 3 flags come from the close's build, or the
 * VWAP's when the close built nothing (LLD section 24.1). Every data condition is a reason, never a
 * yield of 0. An {@link ArithmeticException} in one figure's solve gives that figure {@code
 * NOT_CONVERGED} and leaves the others; any other exception is a defect, which the application
 * layer contains per bond. Stateless. It is the calculation before {@link NegativeYieldRule}
 * (decision 0035), the proximity rule of {@link MaturityProximityRule} (decision 0032) and {@link
 * PriceBasisUnknownRule} (decision 0041), which the write paths apply to its record.
 */
public final class BondYieldCalculator {
  /** The version of the calculation, stored with every record (LLD section 22.1). */
  public static final int VERSION = 8;

  private static final int PAISE_SCALE = 2;

  private final DecimalMath math;
  private final YieldSolver solver;

  /**
   * Creates the calculator.
   *
   * @param math the logarithm and exponential the present values use
   * @param solver the root finder
   */
  public BondYieldCalculator(DecimalMath math, YieldSolver solver) {
    this.math = math;
    this.solver = solver;
  }

  /**
   * Calculates one summary's record.
   *
   * @param prices the summary's key and prices
   * @param inputs the bond's stored inputs
   * @param decision the bond's price basis decision; its basis and source are stored on the record
   * @return the record with every figure or its reason
   * @throws IllegalArgumentException if the inputs break an invariant of the record or of a present
   *     value (a defect)
   */
  public BondYieldRecord calculate(
      YieldPrices prices, YieldInputs inputs, PriceBasisDecision decision) {
    LocalDate settlement = SettlementDate.of(prices.tradeDate());
    BigDecimal close = positive(prices.closePrice());
    BigDecimal vwap = vwapPrice(prices);
    YieldCashFlows flows =
        YieldCashFlows.buildWithSecondPass(inputs, withClose(prices, close), settlement);
    YieldCashFlows vwapFlows = flows;
    if (flows.reason() == YieldReason.NO_PRICE && vwap != null) {
      vwapFlows =
          YieldCashFlows.buildWithSecondPass(inputs, withClose(prices, positive(vwap)), settlement);
    }
    BigDecimal accrued = accruedOf(flows, vwapFlows);
    boolean clean = decision.basis() == PriceBasis.CLEAN;
    BigDecimal dirty = clean ? plus(close, accrued) : close;
    BigDecimal cleanPrice = clean ? close : cleanOf(close, accrued);
    YieldCashFlows built = flows.reason() == YieldReason.NO_PRICE ? vwapFlows : flows;
    Optional<StreetPeriods> street =
        flows.reason() == null
            ? StreetPeriods.of(flows, settlement, inputs.allotmentDate(), inputs.redemptionDate())
            : Optional.empty();
    return new BondYieldRecord(
        prices.isin(),
        prices.tradeDate(),
        prices.exchangeName(),
        VERSION,
        settlement,
        cleanPrice,
        accrued,
        dirty,
        vwap,
        street.map(StreetPeriods::compounding).orElse(null),
        xirr(flows, settlement, dirty),
        streetYield(flows, street, dirty),
        vwapYield(vwapFlows, settlement, vwap, clean),
        decision.basis(),
        decision.source(),
        built.partialAsFinal(),
        built.scaled(),
        built.lowRedemptionTotal(),
        built.finalRedemptionDate(),
        built.scheduleRepair(),
        built.unitRedemption());
  }

  /** The close plus the accrued interest, or {@code null} without either. */
  private static @Nullable BigDecimal plus(
      @Nullable BigDecimal price, @Nullable BigDecimal accrued) {
    return price == null || accrued == null ? null : price.add(accrued);
  }

  /** A dirty close less the accrued interest; {@code null} without either or below 0. */
  private static @Nullable BigDecimal cleanOf(
      @Nullable BigDecimal close, @Nullable BigDecimal accrued) {
    if (close == null || accrued == null) {
      return null;
    }
    BigDecimal clean = close.subtract(accrued);
    return clean.signum() < 0 ? null : clean;
  }

  /** The accrued interest of whichever cash flows exist; both are built from the same inputs. */
  private static @Nullable BigDecimal accruedOf(YieldCashFlows flows, YieldCashFlows vwapFlows) {
    if (flows.reason() == null) {
      return flows.accrued();
    }
    return vwapFlows.reason() == null ? vwapFlows.accrued() : null;
  }

  /** The XIRR at the close price. */
  private YieldFigure xirr(YieldCashFlows flows, LocalDate settlement, @Nullable BigDecimal dirty) {
    return flows.reason() != null || dirty == null
        ? YieldFigure.absent(reasonOf(flows))
        : xirrFigure(flows, settlement, dirty);
  }

  /**
   * The XIRR at the volume-weighted price, with the cash flows built for it; on a clean basis the
   * accrued interest is added, otherwise the price is already dirty.
   */
  private YieldFigure vwapYield(
      YieldCashFlows flows, LocalDate settlement, @Nullable BigDecimal vwap, boolean clean) {
    if (vwap == null || vwap.signum() == 0) {
      return YieldFigure.absent(YieldReason.NO_PRICE);
    }
    return flows.reason() != null
        ? YieldFigure.absent(flows.reason())
        : xirrFigure(flows, settlement, clean ? vwap.add(flows.accrued()) : vwap);
  }

  private static YieldReason reasonOf(YieldCashFlows flows) {
    return flows.reason() == null ? YieldReason.NO_PRICE : flows.reason();
  }

  private YieldFigure xirrFigure(YieldCashFlows flows, LocalDate settlement, BigDecimal dirty) {
    List<BigDecimal> amounts = flows.cashFlows().stream().map(CashFlow::amount).toList();
    List<Integer> days =
        flows.cashFlows().stream()
            .map(flow -> Math.toIntExact(ChronoUnit.DAYS.between(settlement, flow.dueDate())))
            .toList();
    XirrPresentValue present = new XirrPresentValue(math, amounts, days);
    return solved(dirty, present, present::guess);
  }

  /** The street yield, or its reason: the cash flows', or an irregular schedule. */
  private YieldFigure streetYield(
      YieldCashFlows flows, Optional<StreetPeriods> street, @Nullable BigDecimal dirty) {
    if (flows.reason() != null || dirty == null) {
      return YieldFigure.absent(reasonOf(flows));
    }
    if (street.isEmpty()) {
      return YieldFigure.absent(YieldReason.IRREGULAR_SCHEDULE);
    }
    List<BigDecimal> amounts = flows.cashFlows().stream().map(CashFlow::amount).toList();
    StreetPresentValue present =
        new StreetPresentValue(math, street.get().compounding(), amounts, street.get().periods());
    return solved(dirty, present, present::guess);
  }

  /** Solves a present value at a dirty price; arithmetic that fails is {@code NOT_CONVERGED}. */
  private YieldFigure solved(
      BigDecimal dirty, PresentValue present, Function<BigDecimal, BigDecimal> guess) {
    try {
      SolveOutcome outcome = solver.solve(present, dirty, guess.apply(dirty));
      if (outcome instanceof Converged converged) {
        return YieldRange.isShown(converged.rate())
            ? YieldFigure.shown(converged.rate())
            : YieldFigure.outOfRange(converged.rate());
      }
      return YieldFigure.absent(
          outcome instanceof OutOfRange ? YieldReason.OUT_OF_RANGE : YieldReason.NOT_CONVERGED);
    } catch (ArithmeticException failure) {
      return YieldFigure.absent(YieldReason.NOT_CONVERGED);
    }
  }

  /** The turnover over the traded volume in paise, or {@code null} without a usable pair. */
  private static @Nullable BigDecimal vwapPrice(YieldPrices prices) {
    if (prices.tradedVolume() == null
        || prices.turnover() == null
        || prices.tradedVolume().signum() <= 0
        || prices.turnover().signum() < 0) {
      return null;
    }
    return prices
        .turnover()
        .divide(new BigDecimal(prices.tradedVolume()), PAISE_SCALE, RoundingMode.HALF_EVEN);
  }

  private static @Nullable BigDecimal positive(@Nullable BigDecimal price) {
    return price == null || price.signum() <= 0 ? null : price;
  }

  private static YieldPrices withClose(YieldPrices prices, @Nullable BigDecimal close) {
    return new YieldPrices(
        prices.isin(),
        prices.tradeDate(),
        prices.exchangeName(),
        close,
        prices.faceValue(),
        prices.tradedVolume(),
        prices.turnover());
  }
}
