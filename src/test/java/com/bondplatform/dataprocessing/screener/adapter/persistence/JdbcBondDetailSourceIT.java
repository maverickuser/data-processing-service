package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.screener.application.BondDetailSource;
import com.bondplatform.dataprocessing.screener.domain.BondDetail;
import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.screener.domain.BondPageFacts;
import com.bondplatform.dataprocessing.screener.domain.BondYield;
import com.bondplatform.dataprocessing.screener.domain.Guarantor;
import com.bondplatform.dataprocessing.screener.domain.GuarantorKind;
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
import java.util.Objects;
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
                null,
                null,
                null,
                null,
                List.of(),
                List.of(),
                null,
                BondPageFacts.NONE,
                List.of(),
                null,
                new BondDetailFacts.NoYieldSecurity(false, null, null, null)));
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
                null,
                null,
                YieldFigure.shown(new BigDecimal("0.081234567890")),
                YieldFigure.outOfRange(new BigDecimal("0.600000000000")),
                YieldFigure.absent(YieldReason.NO_PRICE),
                Instant.parse("2026-06-15T12:00:00Z")));
  }

  // U-SCR-42: stored values beside TOO_CLOSE_TO_MATURITY, and the reason without one, are read
  @Test
  void readsFiguresTooCloseToMaturity() {
    security(BOND);
    summary(BOND, "2026-06-15", "BSE");
    minimalYield(BOND, "2026-06-15", "BSE");
    jdbc.sql(
            "UPDATE securities_data.security_yields SET xirr = 0.332600000000,"
                + " xirr_reason = 'TOO_CLOSE_TO_MATURITY',"
                + " street_yield_reason = 'TOO_CLOSE_TO_MATURITY'")
        .update();

    BondYield record = source.read(Isin.of(BOND), TRADE_DATE).yieldRecord();

    Objects.requireNonNull(record);
    assertThat(record.xirr())
        .isEqualTo(YieldFigure.tooCloseToMaturity(new BigDecimal("0.332600000000")));
    assertThat(record.streetYield()).isEqualTo(YieldFigure.tooCloseToMaturity(null));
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

  /**
   * I-SCR-20, task D-4b1 (decision 0024): the first statement reads the fields of LLD 15.3 as
   * stored, and the fifth the security's guarantees in recording order, each a {@link Guarantor}
   * whose personal guarantor holds no name, nature text or details; another security's guarantees
   * are not read.
   */
  @Test
  void readsTheBondPageFieldsAndTheGuaranteesInRecordingOrder() {
    jdbc.sql(
            """
            INSERT INTO securities_data.securities
              (isin, issuer_cin, issuer_nature, industry_macro, industry_sector, industry,
               industry_basic, issue_mode, subscription_opening_date,
               subscription_scheduled_closing_date, subscription_actual_closing_date,
               income_tax_section, guarantee_status, redemption_type, defaulted_redemption,
               call_option_dates, call_option_deadline, call_option_notice,
               call_option_price_basis, put_option_dates, put_option_deadline, put_option_notice,
               put_option_price_basis, tax_free, created_at, updated_at)
            VALUES (:isin, 'U65922MH2008PLC000001', 'NBFC', 'Financial Services',
                    'Financial Services', 'Finance', 'Housing Finance Company', 'Public Issue',
                    DATE '2024-03-01', DATE '2024-03-15', DATE '2024-03-12',
                    'Under Section 10(15)(iv)(h)', 'Guaranteed', 'Full Redemption',
                    'Not applicable', '16.03.2027', '16.03.2027', 'NA', 'Par',
                    'NA;NA;NA;As per Term Sheet', 'NA', 'NA', 'Premium', 'No', now(), now())
            """)
        .param("isin", BOND)
        .update();
    security(OTHER);
    guarantee(BOND, "A Person", "Personal", "Personal deed", "25", "2026-03-01T00:00:00Z");
    guarantee(BOND, "Parent Limited", "Corporate", "Deed", "100", "2026-02-01T00:00:00Z");
    guarantee(BOND, "Govt of India", "Goverment ", null, "50", "2026-04-01T00:00:00Z");
    guarantee(OTHER, "Other Limited", "Corporate", null, "100", "2026-01-01T00:00:00Z");

    BondDetailFacts facts = source.read(Isin.of(BOND), TRADE_DATE);

    assertThat(facts.page())
        .isEqualTo(
            new BondPageFacts(
                "U65922MH2008PLC000001",
                "NBFC",
                new BondDetail.IndustryLevels(
                    "Financial Services",
                    "Financial Services",
                    "Finance",
                    "Housing Finance Company"),
                new BondDetail.Issue(
                    "Public Issue",
                    LocalDate.parse("2024-03-01"),
                    LocalDate.parse("2024-03-15"),
                    LocalDate.parse("2024-03-12")),
                "Under Section 10(15)(iv)(h)",
                "Guaranteed",
                "Full Redemption",
                "Not applicable",
                new BondPageFacts.StoredOption("16.03.2027", "16.03.2027", "NA", "Par"),
                new BondPageFacts.StoredOption(
                    "NA;NA;NA;As per Term Sheet", "NA", "NA", "Premium")));
    assertThat(facts.guarantors())
        .containsExactly(
            new Guarantor(
                GuarantorKind.CORPORATE,
                "Parent Limited",
                "Corporate",
                new BigDecimal("100"),
                "Deed"),
            new Guarantor(GuarantorKind.PERSONAL, null, null, new BigDecimal("25"), null),
            new Guarantor(
                GuarantorKind.GOVERNMENT,
                "Govt of India",
                "Goverment ",
                new BigDecimal("50"),
                null));
    assertThat(source.read(Isin.of(OTHER), TRADE_DATE).page()).isEqualTo(BondPageFacts.NONE);
  }

  /** Task D-4b1: the guarantee read is bounded by the same 5-second statement timeout. */
  @Test
  void guaranteeReadOverTheTimeoutFailsAsATimeout() throws SQLException {
    security(OTHER);
    try (Connection locker =
        new DriverManagerDataSource(databaseUrl, databaseUser, databasePassword).getConnection()) {
      locker.setAutoCommit(false);
      try (Statement lock = locker.createStatement()) {
        lock.execute("LOCK TABLE securities_data.security_guarantees IN ACCESS EXCLUSIVE MODE");
      }

      assertThatThrownBy(() -> source.read(Isin.of(OTHER), TRADE_DATE))
          .isInstanceOf(QueryTimeoutException.class);
      locker.rollback();
    }
    assertThat(source.read(Isin.of(OTHER), TRADE_DATE).guarantors()).isEmpty();
  }

  private void guarantee(
      String isin,
      String guaranteedBy,
      String nature,
      @Nullable String details,
      String percent,
      String recordedAt) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_guarantees
              (id, isin, guaranteed_by, guarantee_nature, other_details, guarantee_percent,
               source_request_id, source_file, source_location, first_recorded_at)
            VALUES (:id, :isin, :by, :nature, :details, CAST(:percent AS NUMERIC), :request,
                    'a.json', '$.g', CAST(:recordedAt AS TIMESTAMPTZ))
            """)
        .param("id", UUID.randomUUID())
        .param("isin", isin)
        .param("by", guaranteedBy)
        .param("nature", nature)
        .param("details", details)
        .param("percent", percent)
        .param("request", UUID.randomUUID())
        .param("recordedAt", recordedAt)
        .update();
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
