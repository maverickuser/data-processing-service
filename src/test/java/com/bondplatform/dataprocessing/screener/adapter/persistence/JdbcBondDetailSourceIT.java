package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.screener.application.BondDetailSource;
import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.screener.domain.BondYield;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldCompounding;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Test case I-SCR-16, decision 0014: one bond's details read from the real schema (LLD section
 * 20.12): the scalars of {@code securities}, its collateral assets in recording order, and only its
 * scheduled cash flows, each {@code NUMERIC} with its stored scale.
 */
class JdbcBondDetailSourceIT extends PostgresIntegrationTest {

  private static final String BOND = "INE0O7U07046";
  private static final String OTHER = "INE831R08076";
  private static final LocalDate TRADE_DATE = LocalDate.parse("2026-06-15");

  @Autowired private BondDetailSource source;

  @Value("${spring.datasource.url}")
  private String databaseUrl;

  @Value("${spring.datasource.username}")
  private String databaseUser;

  @Value("${spring.datasource.password}")
  private String databasePassword;

  @Test
  void readsTheSecurityItsCollateralAssetsAndOnlyItsScheduledCashFlows() {
    jdbc.sql(
            """
            INSERT INTO securities_data.securities
              (isin, allotment_date, original_face_value, asset_coverage_basis,
               asset_coverage_value, asset_coverage_unit, created_at, updated_at)
            VALUES (:isin, DATE '2024-04-02', 10000.00, 'Principal and interest', 125.50,
                    'PERCENT', now(), now())
            """)
        .param("isin", BOND)
        .update();
    security(OTHER);
    asset(BOND, "Receivables", "Book debts", null, "2026-02-01T00:00:00Z");
    asset(BOND, "Land", null, "First charge", "2026-01-01T00:00:00Z");
    asset(OTHER, "Shares", null, null, "2026-01-01T00:00:00Z");
    cashFlow(BOND, "SCHEDULE", "Partial Redemption", "2026-07-02", "1340.41", "8750.00");
    cashFlow(BOND, "SCHEDULE", "Interest", "2026-06-02", "93.42", null);
    cashFlow(BOND, "INTEREST", "Interest", "2026-06-02", "4.47", null);
    cashFlow(OTHER, "SCHEDULE", "Interest", "2026-06-10", "89400.0", null);

    BondDetailFacts facts = source.read(Isin.of(BOND), TRADE_DATE);

    assertThat(facts.allotmentDate()).isEqualTo(LocalDate.parse("2024-04-02"));
    assertThat(facts.originalFaceValue()).isEqualTo(new BigDecimal("10000.00"));
    assertThat(facts.assetCoverageBasis()).isEqualTo("Principal and interest");
    assertThat(facts.assetCoverage()).isEqualTo(new BigDecimal("125.50"));
    assertThat(facts.collateralAssets())
        .containsExactly(
            new BondDetailFacts.CollateralAsset("Land", null, "First charge"),
            new BondDetailFacts.CollateralAsset("Receivables", "Book debts", null));
    assertThat(facts.scheduledCashFlows())
        .extracting(StoredCashFlow::eventType, StoredCashFlow::dueDate, StoredCashFlow::amount)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                "Interest", LocalDate.parse("2026-06-02"), new BigDecimal("93.42")),
            org.assertj.core.groups.Tuple.tuple(
                "Partial Redemption", LocalDate.parse("2026-07-02"), new BigDecimal("1340.41")));
    assertThat(facts.scheduledCashFlows().get(1).newFaceValue())
        .isEqualTo(new BigDecimal("8750.00"));
    assertThat(facts.scheduledCashFlows().getFirst().firstRecordedAt())
        .isBefore(Instant.now().plusSeconds(1));
  }

  /** Decision 0020, task D-1b: the scheduled cash flows carry their record date, null if absent. */
  @Test
  void scheduledCashFlowsCarryTheirRecordDateOrNull() {
    security(BOND);
    cashFlow(BOND, "SCHEDULE", "Interest", "2026-06-02", "93.42", null);
    cashFlow(BOND, "SCHEDULE", "Full Redemption", "2026-12-02", "1000", null);
    jdbc.sql(
            "UPDATE securities_data.security_cash_flows SET record_date = DATE '2026-05-18'"
                + " WHERE event_type = 'Interest'")
        .update();

    List<StoredCashFlow> flows = source.read(Isin.of(BOND), TRADE_DATE).scheduledCashFlows();

    assertThat(flows)
        .extracting(StoredCashFlow::eventType, StoredCashFlow::recordDate)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("Interest", LocalDate.parse("2026-05-18")),
            org.assertj.core.groups.Tuple.tuple("Full Redemption", null));
  }

  @Test
  void securityWithoutDetailsOrRowsReadsAsEmpty() {
    security(OTHER);

    BondDetailFacts facts = source.read(Isin.of(OTHER), TRADE_DATE);

    assertThat(facts)
        .isEqualTo(
            new BondDetailFacts(
                null, null, null, null, java.util.List.of(), java.util.List.of(), null));
    assertThat(source.read(Isin.of("INE000000Z01"), TRADE_DATE).scheduledCashFlows()).isEmpty();
  }

  /** Review R1: a statement held past the 5-second timeout fails as a timeout, then reads again. */
  @Test
  void statementOverTheTimeoutFailsAsATimeout() throws SQLException {
    security(OTHER);
    try (Connection locker =
        new DriverManagerDataSource(databaseUrl, databaseUser, databasePassword).getConnection()) {
      locker.setAutoCommit(false);
      try (Statement lock = locker.createStatement()) {
        lock.execute(
            "LOCK TABLE securities_data.security_collateral_assets IN ACCESS EXCLUSIVE MODE");
      }
      long started = System.nanoTime();

      assertThatThrownBy(() -> source.read(Isin.of(OTHER), TRADE_DATE))
          .isInstanceOf(QueryTimeoutException.class);
      assertThat(Duration.ofNanos(System.nanoTime() - started))
          .isBetween(Duration.ofSeconds(4), Duration.ofSeconds(15));
      locker.rollback();
    }
    assertThat(source.read(Isin.of(OTHER), TRADE_DATE).collateralAssets()).isEmpty();
  }

  /** Review R1: a stored cash flow without its recording time fails naming the column only. */
  @Test
  void cashFlowWithoutItsRecordingTimeFailsNamingTheColumn() {
    security(OTHER);
    cashFlow(OTHER, "SCHEDULE", "Interest", "2026-06-10", "1", null);
    jdbc.sql(
            "ALTER TABLE securities_data.security_cash_flows"
                + " ALTER COLUMN first_recorded_at DROP NOT NULL")
        .update();
    try {
      jdbc.sql("UPDATE securities_data.security_cash_flows SET first_recorded_at = NULL").update();

      assertThatThrownBy(() -> source.read(Isin.of(OTHER), TRADE_DATE))
          .isInstanceOf(DataRetrievalFailureException.class)
          .hasMessage("Column first_recorded_at has no value");
    } finally {
      jdbc.sql("DELETE FROM securities_data.security_cash_flows").update();
      jdbc.sql(
              "ALTER TABLE securities_data.security_cash_flows"
                  + " ALTER COLUMN first_recorded_at SET NOT NULL")
          .update();
    }
  }

  /**
   * Decision 0020, task D-4a: the fourth statement reads the stored yield record of the given trade
   * date with every column at its stored scale, a negative accrued interest and an {@code
   * OUT_OF_RANGE} figure with its value included.
   */
  @Test
  void readsTheStoredYieldRecordOfTheTradeDateWithItsStoredScale() {
    security(BOND);
    summary(BOND, "2026-06-15", "BSE");
    jdbc.sql(
            """
            INSERT INTO securities_data.security_yields
              (isin, trade_date, exchange_name, calculation_version, settlement_date,
               clean_price, accrued_interest, dirty_price, vwap_price, street_yield_compounding,
               xirr, xirr_reason, street_yield, street_yield_reason, vwap_yield,
               vwap_yield_reason, computed_at)
            VALUES (:isin, DATE '2026-06-15', 'BSE', 1, DATE '2026-06-16', 101.2500, -1.50,
                    99.7500, 100.00, 'HALF_YEARLY', 0.081234567890, NULL, 0.600000000000,
                    'OUT_OF_RANGE', NULL, 'NO_PRICE', TIMESTAMPTZ '2026-06-15 12:00:00+00')
            """)
        .param("isin", BOND)
        .update();

    BondYield record = source.read(Isin.of(BOND), TRADE_DATE).yieldRecord();

    assertThat(record)
        .isEqualTo(
            new BondYield(
                1,
                LocalDate.parse("2026-06-16"),
                new BigDecimal("101.2500"),
                new BigDecimal("-1.50"),
                new BigDecimal("99.7500"),
                new BigDecimal("100.00"),
                YieldCompounding.HALF_YEARLY,
                YieldFigure.shown(new BigDecimal("0.081234567890")),
                YieldFigure.outOfRange(new BigDecimal("0.600000000000")),
                YieldFigure.absent(YieldReason.NO_PRICE),
                Instant.parse("2026-06-15T12:00:00Z")));
  }

  @Test
  void yieldRecordOfAnotherIsinTradeDateOrExchangeIsNotRead() {
    security(BOND);
    security(OTHER);
    summary(BOND, "2026-06-12", "BSE");
    summary(BOND, "2026-06-15", "NSE");
    summary(OTHER, "2026-06-15", "BSE");
    minimalYield(BOND, "2026-06-12", "BSE");
    minimalYield(BOND, "2026-06-15", "NSE");
    minimalYield(OTHER, "2026-06-15", "BSE");

    assertThat(source.read(Isin.of(BOND), TRADE_DATE).yieldRecord()).isNull();
  }

  @Test
  void securityWithoutYieldRecordReadsNone() {
    security(OTHER);

    assertThat(source.read(Isin.of(OTHER), TRADE_DATE).yieldRecord()).isNull();
  }

  /** A stored reason the enum does not know fails without showing the stored text. */
  @Test
  void unknownStoredReasonFailsWithoutShowingIt() {
    security(BOND);
    summary(BOND, "2026-06-15", "BSE");
    minimalYield(BOND, "2026-06-15", "BSE");
    Map<String, Object> check =
        jdbc.sql(
                "SELECT conname, pg_get_constraintdef(oid) AS definition FROM pg_constraint"
                    + " WHERE conrelid = 'securities_data.security_yields'::regclass"
                    + " AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%xirr_reason = ANY%'"
                    + " AND pg_get_constraintdef(oid) NOT LIKE '% OR %'")
            .query()
            .singleRow();
    String name = (String) check.get("conname");
    jdbc.sql("ALTER TABLE securities_data.security_yields DROP CONSTRAINT " + name).update();
    try {
      jdbc.sql("UPDATE securities_data.security_yields SET xirr_reason = 'SECRET_REASON_TEXT'")
          .update();

      assertThatThrownBy(() -> source.read(Isin.of(BOND), TRADE_DATE))
          .isInstanceOf(DataRetrievalFailureException.class)
          .hasMessage("A stored yield column has an unknown value");
    } finally {
      jdbc.sql("UPDATE securities_data.security_yields SET xirr_reason = 'NO_PRICE'").update();
      jdbc.sql(
              "ALTER TABLE securities_data.security_yields ADD CONSTRAINT "
                  + name
                  + " "
                  + check.get("definition"))
          .update();
    }
  }

  private void summary(String isin, String tradeDate, String exchange) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_daily_market_summaries
              (isin, trade_date, exchange_name, security_code, close_price, traded_volume,
               face_value, source_request_id, source_file, source_location, created_at,
               updated_at)
            VALUES (:isin, CAST(:tradeDate AS DATE), :exchange, '974000', 101.2500, 10, 1000,
                    :request, 'f.csv', '1', now(), now())
            """)
        .param("isin", isin)
        .param("tradeDate", tradeDate)
        .param("exchange", exchange)
        .param("request", UUID.randomUUID())
        .update();
  }

  /** A record whose three figures are all {@code NO_PRICE}. */
  private void minimalYield(String isin, String tradeDate, String exchange) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_yields
              (isin, trade_date, exchange_name, calculation_version, settlement_date,
               xirr_reason, street_yield_reason, vwap_yield_reason, computed_at)
            VALUES (:isin, CAST(:tradeDate AS DATE), :exchange, 1, DATE '2026-06-16',
                    'NO_PRICE', 'NO_PRICE', 'NO_PRICE', now())
            """)
        .param("isin", isin)
        .param("tradeDate", tradeDate)
        .param("exchange", exchange)
        .update();
  }

  private void security(String isin) {
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                + " VALUES (:isin, now(), now())")
        .param("isin", isin)
        .update();
  }

  private void asset(
      String isin,
      String type,
      @Nullable String description,
      @Nullable String remarks,
      String recordedAt) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_collateral_assets
              (id, isin, asset_type, collateral_description, remarks, source_request_id,
               source_file, source_location, first_recorded_at)
            VALUES (:id, :isin, :type, :description, :remarks, :request, 'a.json', '$.a',
                    CAST(:recordedAt AS TIMESTAMPTZ))
            """)
        .param("id", UUID.randomUUID())
        .param("isin", isin)
        .param("type", type)
        .param("description", description)
        .param("remarks", remarks)
        .param("request", UUID.randomUUID())
        .param("recordedAt", recordedAt)
        .update();
  }

  private void cashFlow(
      String isin,
      String category,
      String eventType,
      String dueDate,
      String amount,
      @Nullable String newFaceValue) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_cash_flows
              (id, isin, source_category, event_type, due_date, amount_payable, new_face_value,
               source_request_id, source_file, source_location, first_recorded_at)
            VALUES (:id, :isin, :category, :eventType, CAST(:dueDate AS DATE),
                    CAST(:amount AS NUMERIC), CAST(:newFaceValue AS NUMERIC), :request,
                    'a.json', '$.c', now())
            """)
        .param("id", UUID.randomUUID())
        .param("isin", isin)
        .param("category", category)
        .param("eventType", eventType)
        .param("dueDate", dueDate)
        .param("amount", amount)
        .param("newFaceValue", newFaceValue)
        .param("request", UUID.randomUUID())
        .update();
  }
}
