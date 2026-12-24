package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.bondyield.application.ContainedCalculation;
import com.bondplatform.dataprocessing.bondyield.application.PriceBasisReview;
import com.bondplatform.dataprocessing.bondyield.application.ReviewPriceBases;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Test case I-YLD-10 (LLD section 26.6): the review through the real JDBC adapters, logged in as
 * {@code processing_yield_recompute}, in one transaction. A basis change recomputes every stored
 * BSE summary of the bond, one older than 12 months before the anchor included; a source-only
 * change relabels and changes no figure; a store failure rolls back the decisions and the records
 * together.
 */
class PriceBasisWritePathIT extends PostgresIntegrationTest {

  private static final String ROLE = "processing_yield_recompute";
  private static final String PASSWORD = "yield-recompute";
  private static final Isin BOND = Isin.of("INE000000001");
  private static final Instant SEEDED = Instant.parse("2026-12-20T10:00:00Z");
  private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

  /** The anchor is 2 Oct 2026; 30 Sep 2025 lies before its 12-month window. */
  private static final List<String> TRADE_DATES = List.of("2025-09-30", "2026-10-01", "2026-10-02");

  @Value("${spring.datasource.url}")
  private String databaseUrl;

  private SingleConnectionDataSource session;
  private NamedParameterJdbcTemplate template;
  private TransactionTemplate transaction;
  private ReviewPriceBases review;
  private JdbcBondYieldInputs inputs;
  private JdbcBondYieldStore store;
  private ContainedCalculation calculation;

  @BeforeEach
  void seedOneHalfYearlyBondWithThreeSummaries() {
    jdbc.sql("ALTER ROLE " + ROLE + " PASSWORD '" + PASSWORD + "'").update();
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, allotment_date, redemption_date,"
                + " created_at, updated_at) VALUES (:isin, DATE '2024-07-15', DATE '2028-01-15',"
                + " now(), now())")
        .param("isin", BOND.value())
        .update();
    jdbc.sql(
            """
            INSERT INTO securities_data.security_cash_flows (id, isin, event_type, due_date,
              amount_payable, source_request_id, source_file, source_location, first_recorded_at,
              source_category)
            SELECT gen_random_uuid(), :isin, 'Interest', d::date, 5, gen_random_uuid(), 'f.json',
                   '$', now(), 'SCHEDULE'
            FROM generate_series(DATE '2025-01-15', DATE '2028-01-15', interval '6 months') d
            UNION ALL
            SELECT gen_random_uuid(), :isin, 'Full Redemption', DATE '2028-01-15', 100,
                   gen_random_uuid(), 'f.json', '$', now(), 'SCHEDULE'
            """)
        .param("isin", BOND.value())
        .update();
    for (String date : TRADE_DATES) {
      jdbc.sql(
              "INSERT INTO securities_data.security_daily_market_summaries (isin, trade_date,"
                  + " exchange_name, close_price, face_value, traded_volume, number_of_trades,"
                  + " turnover, source_request_id, source_file, source_location, created_at,"
                  + " updated_at) VALUES (:isin, CAST(:date AS date), 'BSE', 100, 100, 1000, 3,"
                  + " 100000, :request, 'b.csv', '2', now(), now())")
          .param("isin", BOND.value())
          .param("date", date)
          .param("request", UUID.randomUUID())
          .update();
    }
    session = new SingleConnectionDataSource(databaseUrl, ROLE, PASSWORD, true);
    template = new NamedParameterJdbcTemplate(session);
    transaction = new TransactionTemplate(new DataSourceTransactionManager(session));
    inputs = new JdbcBondYieldInputs(template);
    store = new JdbcBondYieldStore(template);
    calculation =
        new ContainedCalculation(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));
    review =
        new ReviewPriceBases(
            inputs,
            new JdbcBondPriceBases(template),
            store,
            calculation,
            new PriceBasisDecider(new BondYieldCalculator(new DecimalMath(), new YieldSolver())));
  }

  @AfterEach
  void closeTheSessionAndDropTheTrigger() {
    session.destroy();
    jdbc.sql("DROP TRIGGER IF EXISTS refuse_decision ON securities_data.security_price_bases")
        .update();
    jdbc.sql("DROP FUNCTION IF EXISTS securities_data.refuse_decision()").update();
  }

  /**
   * Stores the reported prices that vote dirty on 1 and 2 Oct 2026: the close less about the
   * accrued interest at settlement (79 and 82 days of the 184-day period of 5).
   */
  private void reportDirtyPrices() {
    reportPrice("2026-10-01", "97.85");
    reportPrice("2026-10-02", "97.77");
  }

  private void reportPrice(String date, String price) {
    jdbc.sql(
            "INSERT INTO securities_data.security_reported_trade_summaries (isin, trade_date,"
                + " exchange_name, weighted_average_price, face_value, source_request_id,"
                + " source_file, source_location, created_at, updated_at) VALUES (:isin,"
                + " CAST(:date AS date), 'BSE', CAST(:price AS numeric), 100, gen_random_uuid(),"
                + " 'i.csv', '2', now(), now())")
        .param("isin", BOND.value())
        .param("date", date)
        .param("price", price)
        .update();
  }

  /** Stores a decision and the bond's three records computed on it, as an earlier review did. */
  private void storeDecisionAndRecords(PriceBasis basis, PriceBasisSource source) {
    PriceBasisDecision decision =
        new PriceBasisDecision(basis, source, LocalDate.of(2026, 10, 2), 0, 0, 0, null, null);
    transaction.executeWithoutResult(
        status -> {
          new JdbcBondPriceBases(template).upsert(Map.of(BOND, decision), SEEDED);
          Map<Isin, YieldInputs> stored = inputs.inputsFor(List.of(BOND));
          store.upsert(
              calculation.calculate(
                  inputs.bseSummaries(BOND, null), stored, Map.of(BOND, decision)),
              SEEDED);
        });
  }

  private PriceBasisReview runReview() {
    return Objects.requireNonNull(
        transaction.execute(
            status ->
                review.review(List.of(BOND), inputs.inputsFor(List.of(BOND)), Set.of(), NOW)));
  }

  private List<Map<String, Object>> records() {
    return jdbc.sql(
            "SELECT trade_date::text AS trade_date, price_basis, price_basis_source,"
                + " clean_price::text AS clean_price, accrued_interest::text AS accrued,"
                + " xirr::text AS xirr, computed_at = CAST(:now AS timestamptz) AS rewritten"
                + " FROM securities_data.security_yields ORDER BY trade_date")
        .param("now", NOW.toString())
        .query()
        .listOfRows();
  }

  private @Nullable Map<String, Object> storedDecision() {
    return jdbc
        .sql(
            "SELECT price_basis, price_basis_source, source_dirty_days, calculation_version,"
                + " decided_at = CAST(:now AS timestamptz) AS decided_now"
                + " FROM securities_data.security_price_bases")
        .param("now", NOW.toString())
        .query()
        .listOfRows()
        .stream()
        .findFirst()
        .orElse(null);
  }

  // I-YLD-10, AC-6
  @Test
  void basisChangeRecomputesEveryStoredSummaryOlderThanTheWindowIncluded() {
    storeDecisionAndRecords(PriceBasis.CLEAN, PriceBasisSource.DEFAULT);
    final List<Map<String, Object>> before = records();
    reportDirtyPrices();

    PriceBasisReview result = runReview();

    assertThat(result.counts().byChange()).containsExactly(Map.entry("BASIS_CHANGED", 1));
    assertThat(result.counts().recomputedSummaries()).isEqualTo(3);
    List<Map<String, Object>> after = records();
    assertThat(after)
        .extracting(row -> row.get("trade_date"))
        .containsExactlyElementsOf(TRADE_DATES);
    assertThat(after)
        .allSatisfy(
            row -> {
              assertThat(row).containsEntry("price_basis", "DIRTY");
              assertThat(row).containsEntry("price_basis_source", "SOURCE");
              assertThat(row).containsEntry("rewritten", true);
            });
    for (int i = 0; i < before.size(); i++) {
      assertThat(after.get(i).get("clean_price"))
          .as("a dirty close loses its accrued interest")
          .isNotEqualTo(before.get(i).get("clean_price"));
    }
    assertThat(storedDecision())
        .containsEntry("price_basis", "DIRTY")
        .containsEntry("price_basis_source", "SOURCE")
        .containsEntry("source_dirty_days", 2)
        .containsEntry("calculation_version", 2)
        .containsEntry("decided_now", true);
  }

  // I-YLD-10, AC-6
  @Test
  void sourceOnlyChangeRelabelsAndChangesNoFigure() {
    storeDecisionAndRecords(PriceBasis.DIRTY, PriceBasisSource.INFERRED);
    final List<Map<String, Object>> before = records();
    reportDirtyPrices();

    PriceBasisReview result = runReview();

    assertThat(result.counts().byChange()).containsExactly(Map.entry("SOURCE_CHANGED", 1));
    assertThat(result.counts().recomputedSummaries()).isZero();
    List<Map<String, Object>> after = records();
    for (int i = 0; i < before.size(); i++) {
      assertThat(after.get(i))
          .containsEntry("price_basis", "DIRTY")
          .containsEntry("price_basis_source", "SOURCE")
          .containsEntry("rewritten", true)
          .containsEntry("clean_price", before.get(i).get("clean_price"))
          .containsEntry("accrued", before.get(i).get("accrued"))
          .containsEntry("xirr", before.get(i).get("xirr"));
    }
    assertThat(storedDecision()).containsEntry("price_basis_source", "SOURCE");
  }

  // I-YLD-10, AC-6
  @Test
  void newDecisionIsStoredAndRecomputesNothing() {
    reportDirtyPrices();

    PriceBasisReview result = runReview();

    assertThat(result.counts().byChange()).containsExactly(Map.entry("NEW", 1));
    assertThat(records()).isEmpty();
    assertThat(storedDecision()).containsEntry("price_basis", "DIRTY");
  }

  // I-YLD-10, AC-6, injected failure
  @Test
  void storeFailureRollsBackTheDecisionsAndTheRecordsTogether() {
    storeDecisionAndRecords(PriceBasis.CLEAN, PriceBasisSource.DEFAULT);
    final List<Map<String, Object>> before = records();
    final Map<String, Object> decisionBefore = storedDecision();
    reportDirtyPrices();
    jdbc.sql(
            """
            CREATE FUNCTION securities_data.refuse_decision() RETURNS trigger LANGUAGE plpgsql AS
            $$ BEGIN RAISE EXCEPTION 'injected decision store failure'; END $$
            """)
        .update();
    jdbc.sql(
            "CREATE TRIGGER refuse_decision BEFORE INSERT OR UPDATE ON"
                + " securities_data.security_price_bases FOR EACH ROW EXECUTE FUNCTION"
                + " securities_data.refuse_decision()")
        .update();

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      // The caller's own write in the same transaction, as a bhavcopy's records.
                      Map<Isin, YieldInputs> stored = inputs.inputsFor(List.of(BOND));
                      store.upsert(
                          calculation.calculate(inputs.bseSummaries(BOND, null), stored, Map.of()),
                          NOW);
                      review.review(List.of(BOND), stored, Set.of(), NOW);
                    }))
        .hasMessageContaining("injected decision store failure");

    assertThat(records()).isEqualTo(before);
    assertThat(storedDecision()).isEqualTo(decisionBefore);
  }
}
