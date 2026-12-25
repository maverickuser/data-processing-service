package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What the bond details read from the database for one security beyond its screener row (LLD
 * section 20.12, decision 0014), values as stored.
 *
 * @param allotmentDate the {@code allotment_date}, shown as the issue date
 * @param originalFaceValue the {@code original_face_value}, where the cash-flow schedule starts
 * @param assetCoverageBasis the {@code asset_coverage_basis}
 * @param assetCoverage the {@code asset_coverage_value} in percentage points
 * @param collateralAssets the recorded collateral assets, by recording time
 * @param scheduledCashFlows the cash flows of NSDL's scheduled list, in any order
 * @param yieldRecord the stored yield record of the bond's last trade date, or {@code null} when
 *     none is stored (decision 0020)
 * @param page the stored bond page fields (decision 0024); {@link BondPageFacts#NONE} when the
 *     security is no longer stored
 * @param guarantors the stored guarantees as guarantors, in recording order (decision 0024)
 * @param scheduleRepair the schedule repair stored with the yield record, or {@code null}
 */
public record BondDetailFacts(
    @Nullable LocalDate allotmentDate,
    @Nullable BigDecimal originalFaceValue,
    @Nullable String assetCoverageBasis,
    @Nullable BigDecimal assetCoverage,
    List<CollateralAsset> collateralAssets,
    List<StoredCashFlow> scheduledCashFlows,
    @Nullable BondYield yieldRecord,
    BondPageFacts page,
    List<Guarantor> guarantors,
    @Nullable ScheduleRepair scheduleRepair,
    @Nullable NoYieldSecurity noYield) {

  /** Keeps unmodifiable copies of the lists. */
  public BondDetailFacts {
    collateralAssets = List.copyOf(collateralAssets);
    scheduledCashFlows = List.copyOf(scheduledCashFlows);
    guarantors = List.copyOf(guarantors);
  }

  /** Facts without what only the no-yield rules read. */
  public BondDetailFacts(
      @Nullable LocalDate allotmentDate,
      @Nullable BigDecimal originalFaceValue,
      @Nullable String assetCoverageBasis,
      @Nullable BigDecimal assetCoverage,
      List<CollateralAsset> collateralAssets,
      List<StoredCashFlow> scheduledCashFlows,
      @Nullable BondYield yieldRecord,
      BondPageFacts page,
      List<Guarantor> guarantors,
      @Nullable ScheduleRepair scheduleRepair) {
    this(
        allotmentDate,
        originalFaceValue,
        assetCoverageBasis,
        assetCoverage,
        collateralAssets,
        scheduledCashFlows,
        yieldRecord,
        page,
        guarantors,
        scheduleRepair,
        null);
  }

  /**
   * The security's stored values only the no-yield rules read (LLD section 29.3).
   *
   * @param nsdlRecordStored whether a name, instrument type, allotment or redemption date is stored
   * @param redemptionDate the redemption date, or {@code null}
   * @param couponRatePercent the coupon rate in percent, or {@code null}
   * @param perpetualText {@code perpetual_in_nature}, or {@code null}
   */
  public record NoYieldSecurity(
      boolean nsdlRecordStored,
      @Nullable LocalDate redemptionDate,
      @Nullable BigDecimal couponRatePercent,
      @Nullable String perpetualText) {}

  /**
   * A recorded collateral asset, as stored.
   *
   * @param assetType the {@code asset_type}
   * @param description the {@code collateral_description}
   * @param remarks the {@code remarks}
   */
  public record CollateralAsset(
      @Nullable String assetType, @Nullable String description, @Nullable String remarks) {}
}
