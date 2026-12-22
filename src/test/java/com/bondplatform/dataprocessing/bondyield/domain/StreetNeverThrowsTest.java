package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.full;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.inputs;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.partial;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Test case U-YLD-16: the street yield never throws for a valid schedule (LLD section 24.5, the
 * first production recompute's one {@code CALCULATION_ERROR}, a partial redemption late in a short
 * stub). A fixed seed generates schedules of every frequency with irregular dates, partial
 * redemptions off the cycle, a full redemption off the last interest date, a missing allotment date
 * and a missing redemption date.
 */
class StreetNeverThrowsTest {
  private static final int SCHEDULES = 20_000;
  private static final int[] MONTHS = {1, 3, 6, 12};

  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  private static YieldPrices prices(LocalDate tradeDate) {
    return new YieldPrices(
        Isin.of("INE000000001"),
        tradeDate,
        "BSE",
        new BigDecimal("98000"),
        new BigDecimal("100000"),
        null,
        null);
  }

  @Test
  void partialRedemptionLateInShortStubComputesTheStreetYield() {
    // A half-yearly bond whose last coupon gap is a 92-day stub with a partial redemption in it
    YieldInputs bond =
        inputs(
            "2026-04-19",
            "2027-10-05",
            interest("2026-07-05", "5000"),
            interest("2027-01-05", "5000"),
            interest("2027-07-05", "5000"),
            partial("2027-09-20", "30000"),
            interest("2027-10-05", "2500"),
            full("2027-10-05", "70000"));

    BondYieldRecord stored =
        calculator.calculate(prices(date("2026-10-16")), bond, PriceBasisDecision.cleanDefault());

    assertThat(stored.streetYield().reason()).isNull();
    assertThat(stored.streetYield().value()).isNotNull();
  }

  @Test
  void streetYieldNeverThrowsForValidSchedules() {
    Random random = new Random(20261222L);
    int street = 0;
    for (int n = 0; n < SCHEDULES; n++) {
      LocalDate trade = date("2026-10-28").plusDays(random.nextInt(300) - 150L);
      YieldInputs bond = randomBond(random, trade);
      BondYieldRecord stored =
          calculator.calculate(prices(trade), bond, PriceBasisDecision.cleanDefault());
      assertThat(stored.xirr().reason()).isNotEqualTo(YieldReason.CALCULATION_ERROR);
      if (stored.streetYield().reason() == null) {
        street++;
      }
    }
    // Not vacuous: most generated schedules compute a street yield
    assertThat(street).isGreaterThan(SCHEDULES / 10);
  }

  private static YieldInputs randomBond(Random random, LocalDate trade) {
    int months = MONTHS[random.nextInt(MONTHS.length)];
    LocalDate first = trade.minusDays(random.nextInt(500)).withDayOfMonth(1 + random.nextInt(28));
    List<StoredCashFlow> flows = new ArrayList<>();
    LocalDate last = first;
    int count = 1 + random.nextInt(12);
    for (int i = 0; i < count; i++) {
      LocalDate due = first.plusMonths((long) months * i);
      if (random.nextInt(5) == 0) {
        due = due.plusDays(random.nextInt(80) - 40L);
      }
      if (random.nextInt(8) != 0) {
        flows.add(interest(due.toString(), "5000"));
        last = due;
      }
    }
    int partials = random.nextInt(5);
    long span = Math.max(1, ChronoUnit.DAYS.between(first, last) + 1);
    for (int i = 0; i < partials; i++) {
      flows.add(partial(first.plusDays(random.nextInt((int) span)).toString(), "30000"));
    }
    LocalDate redeemed = random.nextInt(6) == 0 ? last.plusDays(random.nextInt(10) - 5L) : last;
    flows.add(full(redeemed.toString(), "70000"));
    return new YieldInputs(
        flows,
        random.nextInt(3) == 0
            ? null
            : first.minusMonths(months).plusDays(random.nextInt(30) - 15L),
        random.nextInt(4) == 0 ? null : redeemed);
  }
}
