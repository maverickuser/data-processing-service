package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.MaturityProximityRule;
import com.bondplatform.dataprocessing.bondyield.domain.NegativeYieldRule;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisUnknownRule;
import com.bondplatform.dataprocessing.bondyield.domain.SettlementDate;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.publication.domain.ScheduleChecked;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the pure yield calculation of each summary, then {@link NegativeYieldRule} (decision 0035),
 * the proximity rule of {@link MaturityProximityRule} (decision 0032) and {@link
 * PriceBasisUnknownRule} (decision 0041), so that a defect in one bond never fails a publication
 * (LLD sections 24.7 and 24.9). Any {@link RuntimeException} from the calculator or a rule, or from
 * building a record (an invariant violation), gives that summary the {@code CALCULATION_ERROR}
 * record and the rest compute. An {@link Error} is not caught. Only the calculation is inside: it
 * calls no port, so a database failure is never caught here. Stateless; the failures of one call
 * are local to it.
 */
public class ContainedCalculation {

  private static final Logger LOG = LoggerFactory.getLogger(ContainedCalculation.class);
  private static final YieldInputs NO_INPUTS = new YieldInputs(List.of(), null, null);

  /** Asks the calculator to read a price as including interest; never stored (decision 0041). */
  private static final PriceBasisDecision DIRTY_READING =
      new PriceBasisDecision(
          PriceBasis.DIRTY, PriceBasisSource.INFERRED, null, 0, 0, 0, null, null);

  private final BondYieldCalculator calculator;

  /** Creates the wrapper around the calculator. */
  public ContainedCalculation(BondYieldCalculator calculator) {
    this.calculator = calculator;
  }

  /**
   * Calculates the record of every summary and logs one {@code Yield calculation failed} line per
   * bond that had a failure.
   *
   * @param prices the summaries
   * @param inputs the stored inputs per bond; a bond without an entry has none
   * @param decisions the price basis decision per bond; a bond without an entry is {@link
   *     PriceBasisDecision#cleanDefault()}
   * @return one record per summary, in the order of {@code prices}
   */
  public List<BondYieldRecord> calculate(
      List<YieldPrices> prices,
      Map<Isin, YieldInputs> inputs,
      Map<Isin, PriceBasisDecision> decisions) {
    List<BondYieldRecord> records = new ArrayList<>(prices.size());
    Map<Isin, Failure> failures = new LinkedHashMap<>();
    for (YieldPrices summary : prices) {
      PriceBasisDecision decision =
          decisions.getOrDefault(summary.isin(), PriceBasisDecision.cleanDefault());
      try {
        records.add(
            calculateOne(summary, inputs.getOrDefault(summary.isin(), NO_INPUTS), decision));
      } catch (RuntimeException failure) {
        failures.compute(summary.isin(), (isin, seen) -> Failure.add(seen, summary, failure));
        records.add(
            BondYieldRecord.failed(summary, SettlementDate.of(summary.tradeDate()), decision));
      }
    }
    failures.forEach(ContainedCalculation::log);
    return records;
  }

  /**
   * One summary's record with the rules applied. The {@code DIRTY} reading of decision 0041 is
   * calculated only for a record it could hide.
   */
  private BondYieldRecord calculateOne(
      YieldPrices summary, YieldInputs bond, PriceBasisDecision decision) {
    BondYieldRecord record =
        MaturityProximityRule.applyTo(
            NegativeYieldRule.applyTo(calculator.calculate(summary, bond, decision)));
    if (!PriceBasisUnknownRule.needsDirtyReading(record, bond.couponRate())) {
      return record;
    }
    return PriceBasisUnknownRule.applyTo(
        record, bond.couponRate(), calculator.calculate(summary, bond, DIRTY_READING));
  }

  /**
   * Counts the records by headline outcome: {@code AVAILABLE} when the XIRR has no reason, else its
   * reason; and how many carry each version 3 flag ({@code partialAsFinal}, {@code scaledAmounts},
   * {@code lowRedemptionTotal}, LLD section 24.9), schedule check (section 28.6) and how many were
   * built on a unit redemption or a derived repayment (section 30.5).
   *
   * @param records the records written
   * @return the counts
   */
  public static YieldCounts countsOf(List<BondYieldRecord> records) {
    return YieldCounts.of(
            records.stream()
                .map(
                    record -> {
                      YieldReason reason = record.xirr().reason();
                      return reason == null ? YieldCounts.AVAILABLE : reason.name();
                    })
                .toList())
        .withRules(
            (int) records.stream().filter(BondYieldRecord::partialAsFinal).count(),
            (int) records.stream().filter(BondYieldRecord::scaledAmounts).count(),
            (int) records.stream().filter(BondYieldRecord::lowRedemptionTotal).count())
        .withSchedule(
            countSchedule(records, false), countSchedule(records, true), checksOf(records))
        .withReadings(
            (int) records.stream().filter(BondYieldRecord::unitRedemption).count(),
            (int) records.stream().filter(ContainedCalculation::derived).count());
  }

  private static boolean derived(BondYieldRecord record) {
    ScheduleRepair repair = record.scheduleRepair();
    return repair != null && repair.repayment() != null;
  }

  private static int countSchedule(List<BondYieldRecord> records, boolean mismatched) {
    return (int)
        records.stream()
            .map(BondYieldRecord::scheduleRepair)
            .filter(repair -> repair != null && (repair.mismatch() != null) == mismatched)
            .count();
  }

  /** One check per record holding a repair or a mismatch; a repair is named by its first code. */
  private static List<ScheduleChecked> checksOf(List<BondYieldRecord> records) {
    List<ScheduleChecked> checks = new ArrayList<>();
    for (BondYieldRecord record : records) {
      ScheduleRepair repair = record.scheduleRepair();
      if (repair == null) {
        continue;
      }
      ScheduleRepair.Mismatch mismatch = repair.mismatch();
      ScheduleRepair.Repayment repayment = repair.repayment();
      String code;
      if (mismatch != null) {
        code = mismatch.code().name();
      } else if (repayment != null) {
        code = repayment.code().name();
      } else if (!repair.adjustments().isEmpty()) {
        code = repair.adjustments().getFirst().code().name();
      } else {
        code = Objects.requireNonNull(repair.perBond()).code().name();
      }
      checks.add(
          new ScheduleChecked(
              record.isin().value(),
              mismatch == null ? "REPAIRED" : "MISMATCH",
              code,
              record.tradeDate()));
    }
    return checks;
  }

  /** Logs one bond's failures; never the message, a price, an amount or a yield. */
  private static void log(Isin isin, Failure failure) {
    LOG.warn(
        "Yield calculation failed, isin={}, summaries={}, firstTradeDate={}, exceptionClass={},"
            + " topFrame={}",
        isin.value(),
        failure.count(),
        failure.firstTradeDate(),
        failure.exceptionClass(),
        failure.topFrame());
  }

  /** The failures of one bond in one call: how many, and the first one's date and origin. */
  private record Failure(
      int count, LocalDate firstTradeDate, String exceptionClass, String topFrame) {

    static Failure add(@Nullable Failure seen, YieldPrices summary, RuntimeException failure) {
      if (seen != null) {
        return new Failure(
            seen.count() + 1, seen.firstTradeDate(), seen.exceptionClass(), seen.topFrame());
      }
      StackTraceElement[] stack = failure.getStackTrace();
      String frame =
          stack.length == 0 ? "unknown" : stack[0].getClassName() + "." + stack[0].getMethodName();
      return new Failure(1, summary.tradeDate(), failure.getClass().getName(), frame);
    }
  }
}
