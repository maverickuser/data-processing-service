package com.bondplatform.dataprocessing.shared.adapter.database;

import java.util.List;

/**
 * The first step of the migration function's repair mode (LLD section 22.1): drops each index of
 * migrations V12 to V14 that a failed concurrent build left {@code INVALID}, so the next {@code
 * migrate} builds it again. A valid index, and any index outside those three, is never dropped.
 */
public final class ScreenerIndexRepair {

  /** The indexes that migrations V12, V13 and V14 build, schema-qualified. */
  static final List<String> SCREENER_INDEXES =
      List.of(
          "securities_data.security_daily_market_summaries_bse_by_isin",
          "securities_data.security_cash_flows_interest_by_due_date",
          "securities_data.security_cash_flows_partial_redemptions");

  private final IndexCatalog catalog;

  /** Creates a repair that reads and drops indexes through the catalog. */
  public ScreenerIndexRepair(IndexCatalog catalog) {
    this.catalog = catalog;
  }

  /** Drops every invalid V12 to V14 index and returns their names, in name order. */
  public List<String> dropInvalidIndexes() {
    List<String> invalid =
        catalog.invalidIndexes().stream().filter(SCREENER_INDEXES::contains).toList();
    invalid.forEach(catalog::dropConcurrently);
    return invalid;
  }
}
