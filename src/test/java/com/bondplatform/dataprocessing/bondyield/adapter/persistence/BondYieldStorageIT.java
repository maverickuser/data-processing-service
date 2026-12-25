package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.StreetCompounding;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Test cases I-DB-01 (the thirteenth table and the new role) and I-YLD-08: V15's table, checks and
 * grants, and every statement of the two adapters run logged in as {@code
 * processing_yield_recompute}.
 */
class BondYieldStorageIT extends PostgresIntegrationTest {

  private static final String ROLE = "processing_yield_recompute";
  private static final String PASSWORD = "yield-recompute";
  private static final String ISIN = "INE000000001";
  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 12, 18);
  private static final Instant COMPUTED_AT = Instant.parse("2026-12-21T10:00:00Z");

  @Value("${spring.datasource.url}")
  private String databaseUrl;

  @Value("${spring.datasource.username}")
  private String masterUser;

  @Value("${spring.datasource.password}")
  private String masterPassword;

  private final List<Session> sessions = new ArrayList<>();

  @AfterEach
  void closeSessions() {
    sessions.forEach(session -> session.dataSource.destroy());
  }

  @BeforeEach
  void seedOneBseSummaryAndSetTheRolePassword() {
    jdbc.sql("ALTER ROLE " + ROLE + " PASSWORD '" + PASSWORD + "'").update();
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, allotment_date, redemption_date,"
                + " coupon_rate_value, coupon_rate_unit, coupon_basis, coupon_rate_text,"
                + " interest_frequency_text, day_count_convention, created_at, updated_at)"
                + " VALUES (:isin, DATE '2020-01-01', DATE '2030-01-01', 9.45, 'PERCENT',"
                + " 'Fixed Interest', '9.45%', 'Yearly on 30 June, annually', 'Actual/actual',"
                + " now(), now())")
        .param("isin", ISIN)
        .update();
    insertSummary(ISIN, "BSE", TRADE_DATE, "98.50");
    insertSummary(ISIN, "NSE", TRADE_DATE, "98.00");
    jdbc.sql(
            "INSERT INTO securities_data.security_cash_flows (id, isin, event_type, due_date,"
                + " record_date, amount_payable, source_request_id, source_file, source_location,"
                + " first_recorded_at, source_category)"
                + " VALUES (gen_random_uuid(), :isin, 'Interest', DATE '2027-06-30',"
                + " DATE '2027-06-15', 45.50, :request, 'f.json', '$', now(), :category)")
        .param("isin", ISIN)
        .param("request", UUID.randomUUID())
        .param("category", "SCHEDULE")
        .update();
    jdbc.sql(
            "INSERT INTO securities_data.security_cash_flows (id, isin, event_type, due_date,"
                + " amount_payable, source_request_id, source_file, source_location,"
                + " first_recorded_at, source_category)"
                + " VALUES (gen_random_uuid(), :isin, 'Interest', DATE '2027-07-30', 1,"
                + " :request, 'f.json', '$', now(), 'INTEREST')")
        .param("isin", ISIN)
        .param("request", UUID.randomUUID())
        .update();
  }

  // I-DB-01
  @Test
  void migrationAddsTheThirteenthTableWithEveryColumnOfTheDesign() {
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema IN"
                        + " ('securities_data', 'data_processing')"
                        + " AND table_name <> 'flyway_schema_history'")
                .query(Long.class)
                .single())
        .as("V16 makes fourteen, V17 sixteen, V18 (decision 0033) seventeen")
        .isEqualTo(17);
    assertThat(
            jdbc.sql("SELECT count(*) FROM pg_roles WHERE rolname = :role")
                .param("role", ROLE)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT column_name || ' ' || data_type"
                        + " || CASE WHEN is_nullable = 'NO' THEN ' NOT NULL' ELSE '' END"
                        + " FROM information_schema.columns WHERE table_schema = 'securities_data'"
                        + " AND table_name = 'security_yields' ORDER BY ordinal_position")
                .query(String.class)
                .list())
        .containsExactly(
            "isin text NOT NULL",
            "trade_date date NOT NULL",
            "exchange_name text NOT NULL",
            "calculation_version integer NOT NULL",
            "settlement_date date NOT NULL",
            "clean_price numeric",
            "accrued_interest numeric",
            "dirty_price numeric",
            "vwap_price numeric",
            "street_yield_compounding text",
            "xirr numeric",
            "xirr_reason text",
            "street_yield numeric",
            "street_yield_reason text",
            "vwap_yield numeric",
            "vwap_yield_reason text",
            "computed_at timestamp with time zone NOT NULL",
            // V17 (decision 0028)
            "price_basis text",
            "price_basis_source text",
            // V20 (decision 0038)
            "schedule_repair jsonb");
  }

  // I-YLD-08, AC-1
  @Test
  void storesOneRecordPerSummaryWithEveryColumnAndReplacesItOnARerun() {
    JdbcBondYieldStore store = new JdbcBondYieldStore(asRecompute().template);
    BondYieldRecord record = fullRecord();

    store.upsert(List.of(record), COMPUTED_AT);
    store.upsert(List.of(record), COMPUTED_AT.plusSeconds(60));

    Map<String, Object> stored =
        jdbc.sql("SELECT * FROM securities_data.security_yields").query().singleRow();
    assertThat(stored)
        .containsEntry("isin", ISIN)
        .containsEntry("exchange_name", "BSE")
        .containsEntry("calculation_version", 2)
        .containsEntry("price_basis", "DIRTY")
        .containsEntry("price_basis_source", "SOURCE")
        .containsEntry("street_yield_compounding", "QUARTERLY")
        .containsEntry("xirr_reason", null)
        .containsEntry("street_yield_reason", "OUT_OF_RANGE")
        .containsEntry("vwap_yield_reason", "NOT_CONVERGED");
    assertThat(stored.get("settlement_date")).hasToString("2026-12-21");
    assertThat((BigDecimal) stored.get("clean_price")).isEqualByComparingTo("98.50");
    assertThat((BigDecimal) stored.get("accrued_interest")).isEqualByComparingTo("1.25");
    assertThat((BigDecimal) stored.get("dirty_price")).isEqualByComparingTo("99.75");
    assertThat((BigDecimal) stored.get("vwap_price")).isEqualByComparingTo("98.40");
    assertThat((BigDecimal) stored.get("xirr")).isEqualByComparingTo("0.091234567890");
    assertThat((BigDecimal) stored.get("street_yield")).isEqualByComparingTo("0.600000000000");
    assertThat(stored.get("vwap_yield")).isNull();
    assertThat(
            jdbc.sql(
                    "SELECT computed_at = TIMESTAMPTZ '2026-12-21 10:01:00+00'"
                        + " FROM securities_data.security_yields")
                .query(Boolean.class)
                .single())
        .as("the second upsert replaced computed_at")
        .isTrue();
  }

  // I-DB-20 (decision 0038): the upsert leaves no stale repair behind
  @Test
  void upsertOverStoredRepairWritesNull() {
    insertValidYield();
    jdbc.sql(
            "UPDATE securities_data.security_yields"
                + " SET schedule_repair = '{\"frequency\":1}'::jsonb")
        .update();

    new JdbcBondYieldStore(asRecompute().template).upsert(List.of(fullRecord()), COMPUTED_AT);

    assertThat(
            jdbc.sql("SELECT schedule_repair IS NULL FROM securities_data.security_yields")
                .query(Boolean.class)
                .single())
        .isTrue();
  }

  // I-YLD-08
  @Test
  void recordWithNothingButReasonsIsStored() {
    new JdbcBondYieldStore(asRecompute().template)
        .upsert(
            List.of(
                BondYieldRecord.failed(
                    prices(), LocalDate.of(2026, 12, 21), PriceBasisDecision.cleanDefault())),
            COMPUTED_AT);

    assertThat(
            jdbc.sql("SELECT xirr_reason FROM securities_data.security_yields")
                .query(String.class)
                .single())
        .isEqualTo("CALCULATION_ERROR");
  }

  // I-YLD-08
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          xirr = NULL, xirr_reason = NULL|a figure with neither value nor reason
          xirr_reason = 'NO_PRICE'|a value with a reason that is not OUT_OF_RANGE
          xirr = NULL, xirr_reason = 'IRREGULAR_SCHEDULE'|IRREGULAR_SCHEDULE on the XIRR
          xirr = NULL, xirr_reason = 'NOT_YET_COMPUTED'|a reason that is never stored
          street_yield = NULL, street_yield_reason = NULL|a street yield with neither
          street_yield_reason = 'MATURED'|a street yield with a value and MATURED
          vwap_yield = NULL, vwap_yield_reason = NULL|a VWAP yield with neither
          vwap_yield = NULL, vwap_yield_reason = 'IRREGULAR_SCHEDULE'|IRREGULAR_SCHEDULE on the VWAP yield
          vwap_yield_reason = 'NO_CASH_FLOWS'|a VWAP yield with a value and a reason
          accrued_interest = 1.255, dirty_price = 99.755|accrued interest with 3 decimal places
          dirty_price = 99.76|a dirty price that is not the sum
          vwap_price = 98.405|a VWAP price with 3 decimal places
          vwap_price = -1|a negative VWAP price
          clean_price = -98.5, dirty_price = -97.25|a negative clean price
          calculation_version = 0|a calculation version below 1
          street_yield_compounding = 'WEEKLY'|an unknown compounding
          """)
  void theDatabaseRefusesWhatBondYieldRecordRefuses(String change, String reason) {
    insertValidYield();
    String update =
        "UPDATE securities_data.security_yields SET " + change + " WHERE isin = '" + ISIN + "'";

    assertThatThrownBy(() -> jdbc.sql(update).update())
        .as(reason)
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // I-YLD-08
  @Test
  void theDatabaseAcceptsWhatTheRecordAllows() {
    insertValidYield();

    assertThat(
            jdbc.sql(
                    "UPDATE securities_data.security_yields SET xirr_reason = 'OUT_OF_RANGE',"
                        + " street_yield_reason = 'IRREGULAR_SCHEDULE', street_yield = NULL,"
                        + " vwap_yield = NULL, vwap_yield_reason = 'MISSING_FUTURE_AMOUNTS',"
                        + " dirty_price = NULL, accrued_interest = 1.2, clean_price = 0,"
                        + " vwap_price = 0")
                .update())
        .isEqualTo(1);
  }

  // I-YLD-08
  @Test
  void recordNeedsItsSummary() {
    JdbcBondYieldStore store = new JdbcBondYieldStore(asRecompute().template);
    BondYieldRecord orphan =
        BondYieldRecord.failed(
            new YieldPrices(Isin.of(ISIN), TRADE_DATE.minusDays(1), "BSE", null, null, null, null),
            LocalDate.of(2026, 12, 21),
            PriceBasisDecision.cleanDefault());

    assertThatThrownBy(() -> store.upsert(List.of(orphan), COMPUTED_AT))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // I-YLD-08
  @Test
  void summaryWithRecordCannotBeDeleted() {
    insertValidYield();

    assertThatThrownBy(
            () ->
                jdbc.sql(
                        "DELETE FROM securities_data.security_daily_market_summaries"
                            + " WHERE exchange_name = 'BSE'")
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // I-YLD-08
  @Test
  void theAdaptersRunEveryStatementAsTheRecomputeRole() {
    Session session = asRecompute();
    JdbcBondYieldInputs inputs = new JdbcBondYieldInputs(session.template);
    JdbcBondYieldStore store = new JdbcBondYieldStore(session.template);
    assertThat(
            session
                .template
                .getJdbcOperations()
                .queryForObject("SELECT current_user", String.class))
        .isEqualTo(ROLE);

    new TransactionTemplate(session.transactions)
        .executeWithoutResult(
            status -> {
              assertThat(store.lockSecurity(Isin.of(ISIN))).isTrue();
              assertThat(store.lockSecurity(Isin.of("INE000000009"))).isFalse();
              Map<Isin, YieldInputs> read =
                  inputs.inputsFor(List.of(Isin.of(ISIN), Isin.of("INE000000009")));
              YieldInputs bond = Objects.requireNonNull(read.get(Isin.of(ISIN)));
              assertThat(bond.cashFlows())
                  .as("only the scheduled list, with its record date")
                  .singleElement()
                  .satisfies(
                      flow -> {
                        assertThat(flow.recordDate()).isEqualTo(LocalDate.of(2027, 6, 15));
                        assertThat(flow.amount()).isEqualByComparingTo("45.50");
                      });
              assertThat(bond.allotmentDate()).isEqualTo(LocalDate.of(2020, 1, 1));
              assertThat(bond.redemptionDate()).isEqualTo(LocalDate.of(2030, 1, 1));
              assertThat(bond.couponRate()).isEqualByComparingTo("0.0945");
              assertThat(Objects.requireNonNull(bond.couponTerms()).frequency()).isEqualTo(1);
              assertThat(inputs.bseSummaries(Isin.of(ISIN), null))
                  .as("BSE only")
                  .singleElement()
                  .satisfies(
                      prices -> assertThat(prices.closePrice()).isEqualByComparingTo("98.50"));
              assertThat(inputs.bseSummaries(Isin.of(ISIN), TRADE_DATE)).isEmpty();
              assertThat(inputs.isinsWithBseSummaries(null, 10)).containsExactly(Isin.of(ISIN));
              assertThat(inputs.isinsWithBseSummaries(Isin.of(ISIN), 10)).isEmpty();
              assertThat(inputs.anchorDate()).contains(TRADE_DATE);
              store.upsert(List.of(fullRecord()), COMPUTED_AT);
            });

    assertThat(
            jdbc.sql("SELECT count(*) FROM securities_data.security_yields")
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  // U-YLD-20 (the SQL window of LLD 26.6) and I-YLD-08: the history read as the recompute role
  @ParameterizedTest
  @CsvSource({"2028-02-29, 2027-02-28", "2027-03-31, 2026-03-31"})
  void historyReadReturnsTheBondsOwnTwelveMonthsWithReportedPrices(
      String latest, String startExclusive) {
    LocalDate start = LocalDate.parse(startExclusive);
    jdbc.sql("DELETE FROM securities_data.security_daily_market_summaries").update();
    insertSummary(ISIN, "BSE", start, "97.00");
    insertSummary(ISIN, "BSE", start.plusDays(1), "98.00");
    insertSummary(ISIN, "BSE", LocalDate.parse(latest), "99.00");
    insertSummary(ISIN, "NSE", LocalDate.parse(latest).plusDays(1), "99.50");
    jdbc.sql(
            "INSERT INTO securities_data.security_reported_trade_summaries (isin, trade_date,"
                + " exchange_name, weighted_average_price, source_request_id, source_file,"
                + " source_location, created_at, updated_at) VALUES (:isin, :date, 'BSE', 98.7500,"
                + " :request, 'icdm.csv', '2', now(), now())")
        .param("isin", ISIN)
        .param("date", start.plusDays(1))
        .param("request", UUID.randomUUID())
        .update();
    Session session = asRecompute();
    JdbcBondYieldInputs inputs = new JdbcBondYieldInputs(session.template);

    Map<Isin, List<BasisEvidenceDay>> read =
        new TransactionTemplate(session.transactions)
            .execute(status -> inputs.evidenceFor(List.of(Isin.of(ISIN), Isin.of("INE000000009"))));

    List<BasisEvidenceDay> days = Objects.requireNonNull(read).get(Isin.of(ISIN));
    assertThat(days)
        .extracting(BasisEvidenceDay::tradeDate)
        .as("after %s, BSE only, oldest first", startExclusive)
        .containsExactly(start.plusDays(1), LocalDate.parse(latest));
    assertThat(Objects.requireNonNull(days).getFirst().weightedAveragePrice())
        .isEqualByComparingTo("98.75");
    assertThat(days.getLast().weightedAveragePrice()).isNull();
    assertThat(read.get(Isin.of("INE000000009"))).isEmpty();
  }

  // I-YLD-08, failure injection: a lock held elsewhere
  @Test
  void rowLockHeldByPublicationEndsTheRecomputeAtItsLockTimeout() throws Exception {
    try (Connection publication =
        new DriverManagerDataSource(databaseUrl, masterUser, masterPassword).getConnection()) {
      publication.setAutoCommit(false);
      try (var statement = publication.createStatement()) {
        statement.execute(
            "SELECT isin FROM securities_data.securities WHERE isin = '" + ISIN + "' FOR UPDATE");
        Session session = asRecompute();
        JdbcBondYieldStore store = new JdbcBondYieldStore(session.template);

        assertThatThrownBy(
                () ->
                    new TransactionTemplate(session.transactions)
                        .executeWithoutResult(
                            status -> {
                              session
                                  .template
                                  .getJdbcOperations()
                                  .execute("SET LOCAL lock_timeout = '300ms'");
                              store.lockSecurity(Isin.of(ISIN));
                            }))
            .hasRootCauseInstanceOf(PSQLException.class)
            .rootCause()
            .extracting(cause -> ((PSQLException) cause).getSQLState())
            .as("lock_not_available, the state the recompute run catches")
            .isEqualTo("55P03");
      } finally {
        publication.rollback();
      }
    }
  }

  // I-YLD-08
  @Test
  void theRecomputeRoleHoldsNoOtherPrivilege() {
    Session session = asRecompute();
    JdbcClient asRole = JdbcClient.create(session.dataSource);

    assertThatThrownBy(
            () -> asRole.sql("UPDATE securities_data.securities SET issuer_name = 'x'").update())
        .rootCause()
        .hasMessageContaining("permission denied");
    assertThatThrownBy(
            () ->
                asRole
                    .sql("SELECT count(*) FROM data_processing.outbox_events")
                    .query()
                    .listOfRows())
        .rootCause()
        .hasMessageContaining("permission denied");
    assertThatThrownBy(
            () ->
                asRole
                    .sql("INSERT INTO securities_data.security_cash_flows (isin) VALUES ('x')")
                    .update())
        .rootCause()
        .hasMessageContaining("permission denied");
    assertThatThrownBy(() -> asRole.sql("DELETE FROM securities_data.security_yields").update())
        .rootCause()
        .hasMessageContaining("permission denied");
    assertThat(
            jdbc.sql(
                    "SELECT a.attname FROM pg_attribute a WHERE a.attrelid ="
                        + " 'securities_data.securities'::regclass AND a.attnum > 0"
                        + " AND NOT a.attisdropped"
                        + " AND has_column_privilege(:role, a.attrelid, a.attnum, 'UPDATE')")
                .param("role", ROLE)
                .query(String.class)
                .list())
        .containsExactly("updated_at");
  }

  // I-YLD-08
  @Test
  void workerWritesAndReaderOnlyReadsTheRecords() {
    for (String role : List.of("processing_worker", "processing_reader")) {
      jdbc.sql("ALTER ROLE " + role + " PASSWORD '" + PASSWORD + "'").update();
    }
    insertValidYield();
    JdbcClient worker = clientFor("processing_worker");
    JdbcClient reader = clientFor("processing_reader");

    assertThat(
            worker
                .sql("UPDATE securities_data.security_yields SET calculation_version = 2")
                .update())
        .isEqualTo(1);
    assertThat(
            reader
                .sql("SELECT count(*) FROM securities_data.security_yields")
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThatThrownBy(
            () ->
                reader
                    .sql("UPDATE securities_data.security_yields SET calculation_version = 3")
                    .update())
        .hasMessageMatching("(?s).*(permission denied|read-only transaction).*");
    assertThatThrownBy(() -> worker.sql("DELETE FROM securities_data.security_yields").update())
        .rootCause()
        .hasMessageContaining("permission denied");
  }

  // I-DB-09
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          price_basis = 'CLEAN', price_basis_source = NULL|a basis without a source
          price_basis = NULL, price_basis_source = 'DEFAULT'|a source without a basis
          price_basis = 'NET', price_basis_source = 'DEFAULT'|an unknown basis
          price_basis = 'CLEAN', price_basis_source = 'GUESSED'|an unknown source
          """)
  void theDatabaseRefusesABasisWithoutItsSourceAndTheReverse(String change, String reason) {
    insertValidYield();

    assertThatThrownBy(
            () -> jdbc.sql("UPDATE securities_data.security_yields SET " + change).update())
        .as(reason)
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(
            jdbc.sql(
                    "UPDATE securities_data.security_yields SET price_basis = 'ACCRETED',"
                        + " price_basis_source = 'INFERRED'")
                .update())
        .isEqualTo(1);
  }

  // I-DB-09, AC-1 failure mode: the previous release's version 1 upsert after a rollback
  @Test
  void versionOneUpsertOverVersionTwoRowSucceedsAndKeepsTheBasis() {
    insertValidYield();
    jdbc.sql(
            "UPDATE securities_data.security_yields SET calculation_version = 2,"
                + " price_basis = 'DIRTY', price_basis_source = 'SOURCE'")
        .update();

    OffsetDateTime computedAt = OffsetDateTime.parse("2026-12-21T10:00:00Z");

    asRecompute()
        .template
        .update(PREVIOUS_RELEASE_UPSERT, previousReleaseParameters(versionOneRecord(), computedAt));

    Map<String, Object> stored =
        jdbc.sql("SELECT * FROM securities_data.security_yields").query().singleRow();
    assertThat(stored)
        .containsEntry("price_basis", "DIRTY")
        .containsEntry("price_basis_source", "SOURCE")
        .containsEntry("isin", ISIN)
        .containsEntry("exchange_name", "BSE")
        .containsEntry("calculation_version", 1)
        .containsEntry("street_yield_compounding", "HALF_YEARLY")
        .containsEntry("xirr_reason", null)
        .containsEntry("street_yield_reason", "OUT_OF_RANGE")
        .containsEntry("vwap_yield", null)
        .containsEntry("vwap_yield_reason", "NO_PRICE");
    assertThat(((java.sql.Date) Objects.requireNonNull(stored.get("trade_date"))).toLocalDate())
        .isEqualTo(TRADE_DATE);
    assertThat(
            ((java.sql.Date) Objects.requireNonNull(stored.get("settlement_date"))).toLocalDate())
        .isEqualTo(LocalDate.of(2026, 12, 22));
    assertThat((BigDecimal) stored.get("clean_price")).isEqualByComparingTo("97.10");
    assertThat((BigDecimal) stored.get("accrued_interest")).isEqualByComparingTo("0.40");
    assertThat((BigDecimal) stored.get("dirty_price")).isEqualByComparingTo("97.50");
    assertThat((BigDecimal) stored.get("vwap_price")).isEqualByComparingTo("97.05");
    assertThat((BigDecimal) stored.get("xirr")).isEqualByComparingTo("0.081234567890");
    assertThat((BigDecimal) stored.get("street_yield")).isEqualByComparingTo("0.650000000000");
    assertThat(((java.sql.Timestamp) Objects.requireNonNull(stored.get("computed_at"))).toInstant())
        .isEqualTo(computedAt.toInstant());
  }

  // I-DB-09, I-YLD-08: least privilege on the two new tables
  @Test
  void onlyTheWorkerAndTheRecomputeRoleReachTheNewTables() {
    for (String role : List.of("processing_worker", "processing_reader")) {
      jdbc.sql("ALTER ROLE " + role + " PASSWORD '" + PASSWORD + "'").update();
    }
    for (String table : List.of("security_reported_trade_summaries", "security_price_bases")) {
      String select = "SELECT count(*) FROM securities_data." + table;
      assertThatThrownBy(() -> clientFor("processing_reader").sql(select).query().listOfRows())
          .as("reader on " + table)
          .rootCause()
          .hasMessageContaining("permission denied");
      assertThat(clientFor("processing_worker").sql(select).query(Long.class).single()).isZero();
      assertThat(JdbcClient.create(asRecompute().dataSource).sql(select).query(Long.class).single())
          .isZero();
      for (String role : List.of("processing_worker", ROLE)) {
        assertThat(
                jdbc.sql("SELECT has_table_privilege(:role, :table, 'DELETE')")
                    .param("role", role)
                    .param("table", "securities_data." + table)
                    .query(Boolean.class)
                    .single())
            .as(role + " DELETE on " + table)
            .isFalse();
      }
    }
    assertThat(
            jdbc.sql("SELECT has_table_privilege(:role, :table, 'INSERT')")
                .param("role", ROLE)
                .param("table", "securities_data.security_reported_trade_summaries")
                .query(Boolean.class)
                .single())
        .as("the recompute role only reads reported trades")
        .isFalse();
  }

  private JdbcClient clientFor(String role) {
    return JdbcClient.create(new DriverManagerDataSource(databaseUrl, role, PASSWORD));
  }

  private Session asRecompute() {
    Session session = new Session(databaseUrl, ROLE, PASSWORD);
    sessions.add(session);
    return session;
  }

  /** One connection logged in as the recompute role, as the Lambda holds one. */
  private static final class Session {
    final SingleConnectionDataSource dataSource;
    final NamedParameterJdbcTemplate template;
    final DataSourceTransactionManager transactions;

    Session(String url, String user, String password) {
      this.dataSource = new SingleConnectionDataSource(url, user, password, true);
      this.template = new NamedParameterJdbcTemplate(dataSource);
      this.transactions = new DataSourceTransactionManager(dataSource);
    }
  }

  private void insertSummary(String isin, String exchange, LocalDate date, String close) {
    jdbc.sql(
            "INSERT INTO securities_data.security_daily_market_summaries (isin, trade_date,"
                + " exchange_name, close_price, source_request_id, source_file, source_location,"
                + " created_at, updated_at) VALUES (:isin, :date, :exchange, :close::numeric,"
                + " :request, 'BSE.csv', '2', now(), now())")
        .param("isin", isin)
        .param("date", date)
        .param("exchange", exchange)
        .param("close", close)
        .param("request", UUID.randomUUID())
        .update();
  }

  private void insertValidYield() {
    jdbc.sql(
            "INSERT INTO securities_data.security_yields (isin, trade_date, exchange_name,"
                + " calculation_version, settlement_date, clean_price, accrued_interest,"
                + " dirty_price, vwap_price, street_yield_compounding, xirr, street_yield,"
                + " vwap_yield, computed_at) VALUES (:isin, :date, 'BSE', 1, DATE '2026-12-21',"
                + " 98.50, 1.25, 99.75, 98.40, 'QUARTERLY', 0.09, 0.091, 0.092, now())")
        .param("isin", ISIN)
        .param("date", TRADE_DATE)
        .update();
  }

  private static YieldPrices prices() {
    return new YieldPrices(Isin.of(ISIN), TRADE_DATE, "BSE", null, null, null, null);
  }

  /**
   * The previous release's version 1 upsert, {@code BondYieldSql.UPSERT} copied verbatim from main
   * at 36da161 (before D-2a2): it names neither basis column.
   */
  private static final String PREVIOUS_RELEASE_UPSERT =
      """
      INSERT INTO securities_data.security_yields
        (isin, trade_date, exchange_name, calculation_version, settlement_date, clean_price,
         accrued_interest, dirty_price, vwap_price, street_yield_compounding,
         xirr, xirr_reason, street_yield, street_yield_reason, vwap_yield, vwap_yield_reason,
         computed_at)
      VALUES
        (:isin, :tradeDate, :exchangeName, :calculationVersion, :settlementDate, :cleanPrice,
         :accruedInterest, :dirtyPrice, :vwapPrice, :streetYieldCompounding,
         :xirr, :xirrReason, :streetYield, :streetYieldReason, :vwapYield, :vwapYieldReason,
         :computedAt)
      ON CONFLICT (isin, trade_date, exchange_name) DO UPDATE SET
        calculation_version = EXCLUDED.calculation_version,
        settlement_date = EXCLUDED.settlement_date,
        clean_price = EXCLUDED.clean_price,
        accrued_interest = EXCLUDED.accrued_interest,
        dirty_price = EXCLUDED.dirty_price,
        vwap_price = EXCLUDED.vwap_price,
        street_yield_compounding = EXCLUDED.street_yield_compounding,
        xirr = EXCLUDED.xirr,
        xirr_reason = EXCLUDED.xirr_reason,
        street_yield = EXCLUDED.street_yield,
        street_yield_reason = EXCLUDED.street_yield_reason,
        vwap_yield = EXCLUDED.vwap_yield,
        vwap_yield_reason = EXCLUDED.vwap_yield_reason,
        computed_at = EXCLUDED.computed_at
      """;

  /** The previous release's bindings, copied from main's {@code JdbcBondYieldStore}. */
  private static MapSqlParameterSource previousReleaseParameters(
      BondYieldRecord record, OffsetDateTime computedAt) {
    return new MapSqlParameterSource()
        .addValue("isin", record.isin().value())
        .addValue("tradeDate", record.tradeDate())
        .addValue("exchangeName", record.exchangeName())
        .addValue("calculationVersion", record.calculationVersion())
        .addValue("settlementDate", record.settlementDate())
        .addValue("cleanPrice", record.cleanPrice())
        .addValue("accruedInterest", record.accruedInterest())
        .addValue("dirtyPrice", record.dirtyPrice())
        .addValue("vwapPrice", record.vwapPrice())
        .addValue("streetYieldCompounding", nameOf(record.streetYieldCompounding()))
        .addValue("xirr", record.xirr().value())
        .addValue("xirrReason", nameOf(record.xirr().reason()))
        .addValue("streetYield", record.streetYield().value())
        .addValue("streetYieldReason", nameOf(record.streetYield().reason()))
        .addValue("vwapYield", record.vwapYield().value())
        .addValue("vwapYieldReason", nameOf(record.vwapYield().reason()))
        .addValue("computedAt", computedAt);
  }

  private static @Nullable String nameOf(@Nullable Enum<?> value) {
    return value == null ? null : value.name();
  }

  /** A version 1 record, as the previous release built it: no basis. */
  private static BondYieldRecord versionOneRecord() {
    return new BondYieldRecord(
        Isin.of(ISIN),
        TRADE_DATE,
        "BSE",
        1,
        LocalDate.of(2026, 12, 22),
        new BigDecimal("97.10"),
        new BigDecimal("0.40"),
        new BigDecimal("97.50"),
        new BigDecimal("97.05"),
        StreetCompounding.HALF_YEARLY,
        YieldFigure.shown(new BigDecimal("0.081234567890")),
        YieldFigure.outOfRange(new BigDecimal("0.650000000000")),
        YieldFigure.absent(YieldReason.NO_PRICE),
        null,
        null);
  }

  private static BondYieldRecord fullRecord() {
    return new BondYieldRecord(
        Isin.of(ISIN),
        TRADE_DATE,
        "BSE",
        2,
        LocalDate.of(2026, 12, 21),
        new BigDecimal("98.50"),
        new BigDecimal("1.25"),
        new BigDecimal("99.75"),
        new BigDecimal("98.40"),
        StreetCompounding.QUARTERLY,
        YieldFigure.shown(new BigDecimal("0.091234567890")),
        YieldFigure.outOfRange(new BigDecimal("0.600000000000")),
        YieldFigure.absent(YieldReason.NOT_CONVERGED),
        PriceBasis.DIRTY,
        PriceBasisSource.SOURCE);
  }
}
