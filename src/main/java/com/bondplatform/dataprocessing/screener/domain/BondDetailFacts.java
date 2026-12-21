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
 */
public record BondDetailFacts(
    @Nullable LocalDate allotmentDate,
    @Nullable BigDecimal originalFaceValue,
    @Nullable String assetCoverageBasis,
    @Nullable BigDecimal assetCoverage,
    List<CollateralAsset> collateralAssets,
    List<StoredCashFlow> scheduledCashFlows,
    @Nullable BondYield yieldRecord) {

  /** Keeps unmodifiable copies of the lists. */
  public BondDetailFacts {
    collateralAssets = List.copyOf(collateralAssets);
    scheduledCashFlows = List.copyOf(scheduledCashFlows);
  }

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
