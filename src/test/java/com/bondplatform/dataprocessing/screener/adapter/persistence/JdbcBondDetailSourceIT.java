package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.screener.application.BondDetailSource;
import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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

    BondDetailFacts facts = source.read(Isin.of(BOND));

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

    List<StoredCashFlow> flows = source.read(Isin.of(BOND)).scheduledCashFlows();

    assertThat(flows)
        .extracting(StoredCashFlow::eventType, StoredCashFlow::recordDate)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("Interest", LocalDate.parse("2026-05-18")),
            org.assertj.core.groups.Tuple.tuple("Full Redemption", null));
  }

  @Test
  void securityWithoutDetailsOrRowsReadsAsEmpty() {
    security(OTHER);

    BondDetailFacts facts = source.read(Isin.of(OTHER));

    assertThat(facts)
        .isEqualTo(
            new BondDetailFacts(null, null, null, null, java.util.List.of(), java.util.List.of()));
    assertThat(source.read(Isin.of("INE000000Z01")).scheduledCashFlows()).isEmpty();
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

      assertThatThrownBy(() -> source.read(Isin.of(OTHER)))
          .isInstanceOf(QueryTimeoutException.class);
      assertThat(Duration.ofNanos(System.nanoTime() - started))
          .isBetween(Duration.ofSeconds(4), Duration.ofSeconds(15));
      locker.rollback();
    }
    assertThat(source.read(Isin.of(OTHER)).collateralAssets()).isEmpty();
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

      assertThatThrownBy(() -> source.read(Isin.of(OTHER)))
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
