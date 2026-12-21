package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.RECORDED;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.SETTLEMENT;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.flow;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.full;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.inputs;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.prices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test case U-YLD-03 (LLD section 24.4): ex-interest payments and accrued interest. Settlement is 2
 * October 2026; the coupon of 25 falls due on 15 October, the one before on 15 July.
 */
class AccruedInterestTest {

  private static YieldCashFlows build(String recordDate) {
    return YieldCashFlows.build(
        inputs(
            "2026-07-15",
            "2027-01-15",
            interest("2026-07-15", "25"),
            flow("Interest", "2026-10-15", recordDate, "25", RECORDED),
            interest("2027-01-15", "25"),
            full("2027-01-15", "1000")),
        prices("100", "1000"),
        SETTLEMENT);
  }

  @ParameterizedTest(name = "record date {0}")
  @CsvSource({"2026-10-02", "2026-10-01", "2026-09-30"})
  void recordDateOnSettlementOrBeforeLeavesThePaymentOutAndAccrualRestartsFromIt(String record) {
    YieldCashFlows result = build(record);

    assertThat(result.reason()).isNull();
    assertThat(result.cashFlows())
        .extracting(YieldCashFlows.CashFlow::dueDate)
        .containsExactly(date("2027-01-15"));
    // L is the ex-interest coupon on 15 Oct, after settlement: (2 Oct - 15 Oct) / (15 Jan - 15 Oct)
    // of 25
    assertThat(result.accrued()).isEqualByComparingTo("-3.53");
  }

  @ParameterizedTest(name = "record date {0}")
  @CsvSource(
      nullValues = "NULL",
      value = {"2026-10-03", "NULL"})
  void recordDateAfterSettlementOrNoneKeepsThePayment(String record) {
    YieldCashFlows result = build(record);

    assertThat(result.cashFlows())
        .extracting(YieldCashFlows.CashFlow::dueDate)
        .containsExactly(date("2026-10-15"), date("2027-01-15"));
    assertThat(result.accrued()).isEqualByComparingTo("21.47");
  }

  @ParameterizedTest(name = "{0} days elapsed of 8 is {1}")
  @CsvSource({"1, 0.12", "3, 0.38", "0, 0.00", "8, 1.00"})
  void roundsHalfEvenToPaise(long elapsed, String expected) {
    LocalDate previous = date("2026-09-01");
    AccruedInterest period =
        new AccruedInterest(previous, previous.plusDays(8), new BigDecimal("1"));

    BigDecimal accrued = period.at(previous.plusDays(elapsed));

    assertThat(accrued).isEqualTo(new BigDecimal(expected));
  }

  @Test
  void periodWithoutAnAmountCannotAccrue() {
    AccruedInterest period = new AccruedInterest(date("2026-07-15"), date("2026-10-15"), null);

    assertThatIllegalStateException().isThrownBy(() -> period.at(SETTLEMENT));
  }

  @Test
  void theFirstPeriodStartsAtAllotmentAndNeedsOne() {
    List<StoredCashFlow> coupons = List.of(interest("2026-10-15", "25"));

    assertThat(AccruedInterest.periodAround(coupons, coupons, date("2026-07-15")))
        .map(AccruedInterest::previous)
        .contains(date("2026-07-15"));
    assertThat(AccruedInterest.periodAround(coupons, coupons, null)).isEmpty();
    assertThat(AccruedInterest.periodAround(coupons, coupons, date("2026-10-15"))).isEmpty();
    assertThat(AccruedInterest.periodAround(coupons, List.of(), date("2026-07-15")))
        .isEqualTo(Optional.empty());
  }

  @Test
  void theDirtyPriceIsExactlyThePricePlusTheRoundedAccrual() {
    YieldCashFlows result = build("2026-10-15");

    BigDecimal dirty = new BigDecimal("101.35").add(result.accrued());

    assertThat(dirty).isEqualTo(new BigDecimal("122.82"));
  }
}
