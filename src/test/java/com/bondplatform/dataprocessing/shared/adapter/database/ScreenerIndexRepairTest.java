package com.bondplatform.dataprocessing.shared.adapter.database;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

// I-DB-07 (which indexes repair drops; the IT drops a real one)
class ScreenerIndexRepairTest {

  @Test
  void dropsEveryInvalidScreenerIndexAndNoOtherInvalidIndex() {
    List<String> invalid = new ArrayList<>(ScreenerIndexRepair.SCREENER_INDEXES);
    invalid.add("securities_data.security_listings_other");
    invalid.add("data_processing.security_cash_flows_partial_redemptions");
    List<String> dropped = new ArrayList<>();

    List<String> reported = new ScreenerIndexRepair(catalog(invalid, dropped)).dropInvalidIndexes();

    assertThat(dropped).containsExactlyElementsOf(ScreenerIndexRepair.SCREENER_INDEXES);
    assertThat(reported).isEqualTo(dropped);
  }

  @Test
  void dropsNothingWhenNoScreenerIndexIsInvalid() {
    List<String> dropped = new ArrayList<>();

    assertThat(
            new ScreenerIndexRepair(
                    catalog(List.of("securities_data.security_listings_other"), dropped))
                .dropInvalidIndexes())
        .isEmpty();
    assertThat(dropped).isEmpty();
  }

  private static IndexCatalog catalog(List<String> invalid, List<String> dropped) {
    return new IndexCatalog() {
      @Override
      public List<String> invalidIndexes() {
        return invalid;
      }

      @Override
      public void dropConcurrently(String qualifiedIndexName) {
        dropped.add(qualifiedIndexName);
      }
    };
  }
}
