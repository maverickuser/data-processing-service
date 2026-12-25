package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The stored data the no-yield rules read for one bond without a yield (LLD section 29.1).
 *
 * @param isin the security
 * @param reason the headline yield's reason
 * @param cashFlows the {@code SCHEDULE} cash flows; empty when the reason needs none
 * @param datedFlowStored whether a {@code SCHEDULE} cash flow with a due date is stored, read for
 *     {@code NO_CASH_FLOWS}
 * @param nsdlRecordStored whether an NSDL record is stored for the bond
 * @param allotmentDate the allotment date, or {@code null}
 * @param redemptionDate the redemption date, or {@code null}
 * @param couponRatePercent the stored coupon rate in percent, or {@code null}
 * @param perpetualText the stored {@code perpetual_in_nature} text, or {@code null}
 * @param priceDate the latest summary's trade date
 * @param faceValue the latest summary's face value, or {@code null}
 * @param settlementDate the yield record's settlement date, or {@code null}
 * @param cleanPrice the record's clean price, or {@code null}
 * @param dirtyPrice the record's dirty price, or {@code null}
 * @param priceBasis the record's price basis, or {@code null}
 * @param priceBasisSource the record's price basis source, or {@code null}
 * @param scheduleRepair the stored schedule repair, or {@code null}
 * @param asOfDate the date the sentence is read on: the copy's as-of date, on details the request's
 */
public record NoYieldFacts(
    Isin isin,
    YieldReason reason,
    List<StoredCashFlow> cashFlows,
    boolean nsdlRecordStored,
    boolean datedFlowStored,
    @Nullable LocalDate allotmentDate,
    @Nullable LocalDate redemptionDate,
    @Nullable BigDecimal couponRatePercent,
    @Nullable String perpetualText,
    LocalDate priceDate,
    @Nullable BigDecimal faceValue,
    @Nullable LocalDate settlementDate,
    @Nullable BigDecimal cleanPrice,
    @Nullable BigDecimal dirtyPrice,
    @Nullable PriceBasis priceBasis,
    @Nullable PriceBasisSource priceBasisSource,
    @Nullable ScheduleRepair scheduleRepair,
    LocalDate asOfDate) {

  /** Keeps an unmodifiable copy of the cash flows. */
  public NoYieldFacts {
    cashFlows = List.copyOf(cashFlows);
  }

  /**
   * Returns these facts with the bond's payments.
   *
   * @param flows the {@code SCHEDULE} cash flows
   * @return the facts
   */
  public NoYieldFacts withCashFlows(List<StoredCashFlow> flows) {
    return new NoYieldFacts(
        isin,
        reason,
        flows,
        nsdlRecordStored,
        datedFlowStored,
        allotmentDate,
        redemptionDate,
        couponRatePercent,
        perpetualText,
        priceDate,
        faceValue,
        settlementDate,
        cleanPrice,
        dirtyPrice,
        priceBasis,
        priceBasisSource,
        scheduleRepair,
        asOfDate);
  }
}
