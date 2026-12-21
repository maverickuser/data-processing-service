package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-YLD-14: settlement is the next weekday after the trade date (LLD section 24.2). */
class SettlementDateTest {

  @ParameterizedTest(name = "{0} -> {1}")
  @CsvSource({
    "2026-09-28, 2026-09-29", // Monday
    "2026-09-29, 2026-09-30", // Tuesday
    "2026-09-30, 2026-10-01", // Wednesday, into a new month
    "2026-10-01, 2026-10-02", // Thursday
    "2026-10-02, 2026-10-05", // Friday
    "2026-10-03, 2026-10-05", // Saturday
    "2026-10-04, 2026-10-05", // Sunday
    "2026-12-31, 2027-01-01", // Thursday, into a new year
    "2027-12-31, 2028-01-03", // Friday, year end
    "2026-07-31, 2026-08-03", // Friday, month end
    "2028-02-29, 2028-03-01" // Tuesday, leap day
  })
  void givesTheNextWeekday(LocalDate tradeDate, LocalDate settlement) {
    assertThat(SettlementDate.of(tradeDate)).isEqualTo(settlement);
  }
}
