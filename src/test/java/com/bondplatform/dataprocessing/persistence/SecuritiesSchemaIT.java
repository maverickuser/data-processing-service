package com.bondplatform.dataprocessing.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Test cases I-DB-01 (securities part), I-DB-02, I-DB-03, I-DB-04 and I-DB-08 and I-DB-09 (the
 * shapes V16 and V17 add), and the indexes of migrations V12 to V14 (I-DB-05 builds them). The
 * expected shapes below are the LLD section 22.1 definitions written out; a migration that drifts
 * from them fails here.
 */
class SecuritiesSchemaIT extends PostgresIntegrationTest {

  private static final String SCHEMA = "securities_data";
  private static final String ISIN = "INE831R08076";
  private static final List<String> ORIGIN_COLUMNS =
      List.of(
          "source_request_id uuid NOT NULL",
          "source_file text NOT NULL",
          "source_location text NOT NULL");

  private SchemaInspector schema;

  @BeforeEach
  void createSecurity() {
    schema = new SchemaInspector(jdbc);
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                + " VALUES (?, now(), now())")
        .param(ISIN)
        .update();
  }

  // I-DB-01
  @Test
  void schemaHoldsExactlyTheElevenTables() {
    assertThat(schema.tables(SCHEMA))
        .containsExactly(
            "screener_data_generation",
            "securities",
            "security_cash_flows",
            "security_collateral_assets",
            "security_daily_market_summaries",
            "security_guarantees",
            "security_listings",
            "security_price_bases",
            "security_ratings",
            "security_reported_trade_summaries",
            "security_yields");
  }

  // I-DB-01
  @Test
  void securitiesTableMatchesTheDesign() {
    assertThat(schema.columns(SCHEMA, "securities"))
        .containsExactly(
            "isin text NOT NULL",
            "issuer_name text",
            "issuer_ownership_type text",
            "instrument_type text",
            "allotment_date date",
            "redemption_date date",
            "original_face_value numeric",
            "collateral_status text",
            "asset_coverage_basis text",
            "asset_coverage_value numeric",
            "asset_coverage_unit text",
            "coupon_rate_value numeric",
            "coupon_rate_unit text",
            "coupon_type text",
            "listing_status text",
            "field_sources jsonb NOT NULL DEFAULT '{}'::jsonb",
            "created_at timestamp with time zone NOT NULL",
            "updated_at timestamp with time zone NOT NULL",
            "coupon_rate_source text",
            "coupon_rate_trade_date date",
            "details_request_count integer NOT NULL DEFAULT 0",
            "details_requested_at timestamp with time zone",
            "total_issue_size numeric",
            "seniority_repayment text",
            // V16 (decision 0022), appended in LLD 15.3's order
            "security_name text",
            "former_issuer_name_1 text",
            "former_issuer_name_2 text",
            "former_issuer_name_3 text",
            "issuer_cin text",
            "issuer_nature text",
            "industry_macro text",
            "industry_sector text",
            "industry text",
            "industry_basic text",
            "issue_mode text",
            "tax_free text",
            "income_tax_section text",
            "subscription_opening_date date",
            "subscription_scheduled_closing_date date",
            "subscription_actual_closing_date date",
            "guarantee_status text",
            "redemption_type text",
            "defaulted_redemption text",
            "call_option_dates text",
            "call_option_deadline text",
            "call_option_notice text",
            "call_option_price_basis text",
            "put_option_dates text",
            "put_option_deadline text",
            "put_option_notice text",
            "put_option_price_basis text",
            "coupon_basis text",
            "coupon_rate_text text",
            "coupon_reset_text text",
            "interest_frequency_text text",
            "day_count_convention text",
            "step_up_available text",
            "step_down_available text",
            "redemption_premium text",
            "perpetual_in_nature text",
            "instrument_description text");
    assertThat(schema.indexes(SCHEMA, "securities"))
        .containsExactly(
            "CREATE UNIQUE INDEX securities_pkey ON securities_data.securities"
                + " USING btree (isin)");
  }

  // I-DB-01
  @Test
  void dailyMarketSummariesTableMatchesTheDesign() {
    assertThat(schema.columns(SCHEMA, "security_daily_market_summaries"))
        .containsExactly(
            "isin text NOT NULL",
            "trade_date date NOT NULL",
            "exchange_name text NOT NULL",
            "security_code text",
            "open_price numeric",
            "high_price numeric",
            "low_price numeric",
            "close_price numeric",
            "traded_volume numeric",
            "number_of_trades numeric",
            "turnover numeric",
            "face_value numeric",
            "source_request_id uuid NOT NULL",
            "source_file text NOT NULL",
            "source_location text NOT NULL",
            "created_at timestamp with time zone NOT NULL",
            "updated_at timestamp with time zone NOT NULL",
            // V16 (decision 0023)
            "security_short_name text");
    assertThat(schema.indexes(SCHEMA, "security_daily_market_summaries"))
        .containsExactly(
            "CREATE INDEX security_daily_market_summaries_bse_by_isin"
                + " ON securities_data.security_daily_market_summaries"
                + " USING btree (isin, trade_date DESC)"
                + " INCLUDE (close_price, face_value, traded_volume, security_code)"
                + " WHERE (exchange_name = 'BSE'::text)",
            "CREATE INDEX security_daily_market_summaries_by_date"
                + " ON securities_data.security_daily_market_summaries"
                + " USING btree (trade_date, exchange_name, isin)",
            "CREATE UNIQUE INDEX security_daily_market_summaries_pkey"
                + " ON securities_data.security_daily_market_summaries"
                + " USING btree (isin, trade_date, exchange_name)");
  }

  // I-DB-01
  @Test
  void appendOnlyTablesMatchTheDesign() {
    List<String> cashFlowColumns =
        new ArrayList<>(
            appendOnlyColumns(
                "event_type text",
                "record_date date",
                "due_date date",
                "amount_payable numeric",
                "payment_date date",
                "new_face_value numeric"));
    // V9 appends the column after the existing ones
    cashFlowColumns.add("source_category text NOT NULL DEFAULT 'SCHEDULE'::text");
    assertThat(schema.columns(SCHEMA, "security_cash_flows"))
        .containsExactlyElementsOf(cashFlowColumns);
    assertThat(schema.columns(SCHEMA, "security_listings"))
        .containsExactlyElementsOf(appendOnlyColumns("exchange_name text", "listing_date date"));
    assertThat(schema.columns(SCHEMA, "security_ratings"))
        .containsExactlyElementsOf(
            appendOnlyColumns(
                "source_category text NOT NULL",
                "rating_agency_name text",
                "rating text",
                "outlook text",
                "rating_action text",
                "rating_date date",
                "rating_change_date date",
                "verification_date date"));
    assertThat(schema.columns(SCHEMA, "security_collateral_assets"))
        .containsExactlyElementsOf(
            appendOnlyColumns("asset_type text", "collateral_description text", "remarks text"));
    assertThat(schema.columns(SCHEMA, "security_guarantees"))
        .containsExactlyElementsOf(
            appendOnlyColumns(
                "guaranteed_by text",
                "guarantee_nature text",
                "other_details text",
                "guarantee_percent numeric"));
  }

  // I-DB-08: the identity of LLD 22.1, named there, with empty values comparing equal
  @Test
  void guaranteesHaveOneUniqueIndexTreatingEmptyValuesAsEqual() {
    assertThat(schema.indexes(SCHEMA, "security_guarantees"))
        .containsExactly(
            "CREATE UNIQUE INDEX security_guarantees_identity"
                + " ON securities_data.security_guarantees USING btree"
                + " (isin, guaranteed_by, guarantee_nature, other_details, guarantee_percent)"
                + " NULLS NOT DISTINCT",
            "CREATE UNIQUE INDEX security_guarantees_pkey"
                + " ON securities_data.security_guarantees USING btree (id)");
  }

  // I-DB-08
  @Test
  void guaranteePercentCannotBeNegativeAndEqualPercentsAreOneEntry() {
    String insert =
        "INSERT INTO securities_data.security_guarantees (id, isin, guarantee_percent, %s)"
                .formatted(originColumns())
            + " VALUES (?, ?, ?::numeric, %s) ON CONFLICT DO NOTHING".formatted(originValues());

    assertThat(jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "100").update()).isEqualTo(1);
    assertThat(jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "100.00").update()).isZero();
    assertThat(jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "0").update()).isEqualTo(1);
    assertThatThrownBy(() -> jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "-1").update())
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(count("security_guarantees")).isEqualTo(2);
  }

  // I-DB-01, I-DB-02
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          security_cash_flows|isin, event_type, record_date, due_date, amount_payable, payment_date, new_face_value
          security_listings|isin, exchange_name, listing_date
          security_ratings|isin, source_category, rating_agency_name, rating, outlook, rating_action, rating_date, rating_change_date, verification_date
          security_collateral_assets|isin, asset_type, collateral_description, remarks
          """)
  void appendOnlyTableHasOneUniqueIndexTreatingEmptyValuesAsEqual(String table, String columns) {
    assertThat(schema.indexes(SCHEMA, table))
        .filteredOn(index -> index.startsWith("CREATE UNIQUE INDEX"))
        .containsExactly(
            "CREATE UNIQUE INDEX %s_distinct_entry ON securities_data.%s USING btree (%s)"
                    .formatted(table, table, columns)
                + " NULLS NOT DISTINCT",
            "CREATE UNIQUE INDEX %s_pkey ON securities_data.%s USING btree (id)"
                .formatted(table, table));
  }

  // I-DB-01: the screener's partial indexes on cash flows (V13, V14), beside the unique ones
  @Test
  void cashFlowsCarryTheScreenerIndexes() {
    assertThat(schema.indexes(SCHEMA, "security_cash_flows"))
        .filteredOn(index -> !index.startsWith("CREATE UNIQUE INDEX"))
        .containsExactly(
            "CREATE INDEX security_cash_flows_interest_by_due_date"
                + " ON securities_data.security_cash_flows USING btree (isin, due_date)"
                + " WHERE ((upper(btrim(event_type)) = 'INTEREST'::text)"
                + " AND (due_date IS NOT NULL))",
            "CREATE INDEX security_cash_flows_partial_redemptions"
                + " ON securities_data.security_cash_flows USING btree (isin)"
                + " WHERE (upper(btrim(event_type)) = 'PARTIAL REDEMPTION'::text)");
  }

  @ParameterizedTest
  @ValueSource(strings = {"security_listings", "security_ratings", "security_collateral_assets"})
  void otherAppendOnlyTablesHaveOnlyTheirUniqueIndexes(String table) {
    assertThat(schema.indexes(SCHEMA, table)).allMatch(index -> index.startsWith("CREATE UNIQUE"));
  }

  // I-DB-09
  @Test
  void reportedTradesAndPriceBasesMatchTheDesign() {
    assertThat(schema.columns(SCHEMA, "security_reported_trade_summaries"))
        .containsExactly(
            "isin text NOT NULL",
            "trade_date date NOT NULL",
            "exchange_name text NOT NULL",
            "security_code text",
            "coupon_rate_value numeric",
            "maturity_date date",
            "last_traded_price numeric",
            "weighted_average_price numeric",
            "weighted_average_yield numeric",
            "turnover_lakh numeric",
            "face_value numeric",
            "source_request_id uuid NOT NULL",
            "source_file text NOT NULL",
            "source_location text NOT NULL",
            "created_at timestamp with time zone NOT NULL",
            "updated_at timestamp with time zone NOT NULL");
    assertThat(schema.indexes(SCHEMA, "security_reported_trade_summaries"))
        .containsExactly(
            "CREATE UNIQUE INDEX security_reported_trade_summaries_pkey"
                + " ON securities_data.security_reported_trade_summaries"
                + " USING btree (isin, trade_date, exchange_name)");
    assertThat(schema.columns(SCHEMA, "security_price_bases"))
        .containsExactly(
            "isin text NOT NULL",
            "price_basis text NOT NULL",
            "price_basis_source text NOT NULL",
            "evidence_through date NOT NULL",
            "source_clean_days integer NOT NULL",
            "source_dirty_days integer NOT NULL",
            "inferred_points integer NOT NULL",
            "inferred_slope numeric",
            "inferred_slope_error numeric",
            "calculation_version integer NOT NULL",
            "decided_at timestamp with time zone NOT NULL");
    assertThat(schema.indexes(SCHEMA, "security_price_bases"))
        .containsExactly(
            "CREATE UNIQUE INDEX security_price_bases_pkey ON securities_data.security_price_bases"
                + " USING btree (isin)");
  }

  // I-DB-09
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          coupon_rate_value|0|-0.01
          last_traded_price|0|-0.01
          weighted_average_price|0|-1
          turnover_lakh|0|-1
          face_value|0|-1
          """)
  void reportedTradeNumbersCannotBeNegativeAndTheKeyIsUnique(
      String column, String allowed, String refused) {
    String sql =
        ("INSERT INTO securities_data.security_reported_trade_summaries"
                + " (isin, trade_date, exchange_name, %s, source_request_id, source_file,"
                + " source_location, created_at, updated_at) VALUES (?, ?::date, 'BSE',"
                + " ?::numeric, ?, 'BSE_icdm01012026.csv', '2', now(), now())")
            .formatted(column);

    assertThat(jdbc.sql(sql).params(ISIN, "2026-01-01", allowed, UUID.randomUUID()).update())
        .isEqualTo(1);
    assertThatThrownBy(
            () -> jdbc.sql(sql).params(ISIN, "2026-01-02", refused, UUID.randomUUID()).update())
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () -> jdbc.sql(sql).params(ISIN, "2026-01-01", allowed, UUID.randomUUID()).update())
        .as("the key (isin, trade_date, exchange_name)")
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.sql(sql)
                    .params("INE000000000", "2026-01-03", allowed, UUID.randomUUID())
                    .update())
        .as("the security must exist")
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // I-DB-09
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '"',
      textBlock =
          """
          'CLEAN','DEFAULT',0,0,0,NULL,NULL,2|true
          'DIRTY','SOURCE',3,1,0,NULL,NULL,2|true
          'ACCRETED','INFERRED',9,0,12,-0.0123,0.0045,3|true
          'NET','DEFAULT',0,0,0,NULL,NULL,2|false
          'CLEAN','GUESS',0,0,0,NULL,NULL,2|false
          'CLEAN','DEFAULT',-1,0,0,NULL,NULL,2|false
          'CLEAN','DEFAULT',0,-1,0,NULL,NULL,2|false
          'CLEAN','DEFAULT',0,0,-1,NULL,NULL,2|false
          'CLEAN','DEFAULT',0,0,0,0.12345,NULL,2|false
          'CLEAN','DEFAULT',0,0,0,NULL,-0.1,2|false
          'CLEAN','DEFAULT',0,0,0,NULL,0.12345,2|false
          'CLEAN','DEFAULT',0,0,0,NULL,NULL,1|false
          """)
  void priceBasisRowsAreCheckedAsTheDesignSays(String values, boolean accepted) {
    String insert =
        "INSERT INTO securities_data.security_price_bases (isin, price_basis, price_basis_source,"
            + " source_clean_days, source_dirty_days, inferred_points, inferred_slope,"
            + " inferred_slope_error, calculation_version, evidence_through, decided_at)"
            + " VALUES ('%s', %s, DATE '2026-12-18', now())".formatted(ISIN, values);

    if (accepted) {
      assertThat(jdbc.sql(insert).update()).isEqualTo(1);
    } else {
      assertThatThrownBy(() -> jdbc.sql(insert).update())
          .isInstanceOf(DataIntegrityViolationException.class);
    }
  }

  // I-DB-04
  @Test
  void everyChildTableRefusesToLoseItsSecurity() {
    assertThat(schema.foreignKeys(SCHEMA))
        .containsExactly(
            "security_cash_flows.isin -> securities.isin ON DELETE RESTRICT",
            "security_collateral_assets.isin -> securities.isin ON DELETE RESTRICT",
            "security_daily_market_summaries.isin -> securities.isin ON DELETE RESTRICT",
            "security_guarantees.isin -> securities.isin ON DELETE RESTRICT",
            "security_listings.isin -> securities.isin ON DELETE RESTRICT",
            "security_price_bases.isin -> securities.isin ON DELETE RESTRICT",
            "security_ratings.isin -> securities.isin ON DELETE RESTRICT",
            "security_reported_trade_summaries.isin -> securities.isin ON DELETE RESTRICT",
            "security_yields.isin -> security_daily_market_summaries.isin ON DELETE RESTRICT");
  }

  // I-DB-02
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '"',
      textBlock =
          """
          security_cash_flows|event_type|'Interest'
          security_listings|exchange_name|'NSE'
          security_collateral_assets|asset_type|'Book Debts'
          security_guarantees|guarantee_nature|'Corporate'
          """)
  void entriesDifferingOnlyByEmptyFieldsAreOneEntry(String table, String column, String value) {
    String insert =
        "INSERT INTO securities_data.%s (id, isin, %s, %s) VALUES (?, ?, %s, %s)"
                .formatted(table, column, originColumns(), value, originValues())
            + " ON CONFLICT DO NOTHING";

    int first = jdbc.sql(insert).params(UUID.randomUUID(), ISIN).update();
    int second = jdbc.sql(insert).params(UUID.randomUUID(), ISIN).update();

    assertThat(first).isEqualTo(1);
    assertThat(second).isZero();
    assertThat(count(table)).isEqualTo(1);
  }

  // I-DB-03
  @Test
  void numericallyEqualAmountsAreTheSameEntry() {
    String insert =
        "INSERT INTO securities_data.security_cash_flows (id, isin, amount_payable, %s)"
                .formatted(originColumns())
            + " VALUES (?, ?, ?::numeric, %s) ON CONFLICT DO NOTHING".formatted(originValues());

    jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "89400").update();
    int sameValue = jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "89400.00").update();
    int otherValue = jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "89400.01").update();

    assertThat(sameValue).isZero();
    assertThat(otherValue).isEqualTo(1);
    assertThat(count("security_cash_flows")).isEqualTo(2);
  }

  @Test
  void numericColumnsKeepEveryDigit() {
    String exact = "123456789012345678901234567890.123456789012345678901234567890";
    jdbc.sql(
            "UPDATE securities_data.securities SET original_face_value = ?::numeric WHERE isin = ?")
        .params(exact, ISIN)
        .update();

    assertThat(
            jdbc.sql("SELECT original_face_value::text FROM securities_data.securities")
                .query(String.class)
                .single())
        .isEqualTo(exact);
  }

  @Test
  void ratingsWithDifferentSourceCategoriesAreDifferentEntries() {
    String insert =
        "INSERT INTO securities_data.security_ratings (id, isin, source_category, rating, %s)"
                .formatted(originColumns())
            + " VALUES (?, ?, ?, 'AAA', %s) ON CONFLICT DO NOTHING".formatted(originValues());

    jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "CURRENT").update();
    jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "EARLIER").update();
    int repeated = jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "CURRENT").update();

    assertThat(repeated).isZero();
    assertThat(count("security_ratings")).isEqualTo(2);
    assertThatThrownBy(() -> jdbc.sql(insert).params(UUID.randomUUID(), ISIN, "LATEST").update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // I-DB-04
  @Test
  void securityWithChildRowsCannotBeDeleted() {
    jdbc.sql(
            "INSERT INTO securities_data.security_listings (id, isin, exchange_name, %s)"
                    .formatted(originColumns())
                + " VALUES (?, ?, 'NSE', %s)".formatted(originValues()))
        .params(UUID.randomUUID(), ISIN)
        .update();

    assertThatThrownBy(
            () ->
                jdbc.sql("DELETE FROM securities_data.securities WHERE isin = ?")
                    .param(ISIN)
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "open_price",
        "high_price",
        "low_price",
        "close_price",
        "traded_volume",
        "number_of_trades",
        "turnover",
        "face_value"
      })
  void summaryNumbersCannotBeNegative(String column) {
    assertThat(insertSummary(column, "0")).isEqualTo(1);
    assertThatThrownBy(() -> insertSummary(column, "-0.01"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"traded_volume", "number_of_trades"})
  void summaryCountsMustBeWholeNumbers(String column) {
    assertThat(insertSummary(column, "14.00")).isEqualTo(1);
    assertThatThrownBy(() -> insertSummary(column, "14.5"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '"',
      textBlock =
          """
          original_face_value|0|-1
          coupon_rate_unit|'PERCENT'|'FRACTION'
          coupon_rate_source|'BSE_BHAVCOPY'|'NSE_BHAVCOPY'
          coupon_rate_source|'NSDL'|'nsdl'
          details_request_count|3|-1
          asset_coverage_unit|'PERCENT'|'RATIO'
          """)
  void securityChecksRejectNegativeFaceValueAndUnknownUnits(
      String column, String allowed, String refused) {
    String update = "UPDATE securities_data.securities SET %s = %s WHERE isin = ?";

    assertThat(jdbc.sql(update.formatted(column, allowed)).param(ISIN).update()).isEqualTo(1);
    assertThatThrownBy(() -> jdbc.sql(update.formatted(column, refused)).param(ISIN).update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private int insertSummary(String column, String value) {
    return jdbc.sql(
            "INSERT INTO securities_data.security_daily_market_summaries"
                + " (isin, trade_date, exchange_name, %s, %s, created_at, updated_at)"
                    .formatted(column, "source_request_id, source_file, source_location")
                + " VALUES (?, DATE '2026-01-01', ?, ?::numeric, ?, 'BSE_fgroup01012026.csv',"
                + " '2', now(), now())")
        .params(ISIN, "X" + UUID.randomUUID(), value, UUID.randomUUID())
        .update();
  }

  private static List<String> appendOnlyColumns(String... businessColumns) {
    List<String> columns = new ArrayList<>(List.of("id uuid NOT NULL", "isin text NOT NULL"));
    columns.addAll(List.of(businessColumns));
    columns.addAll(ORIGIN_COLUMNS);
    columns.add("first_recorded_at timestamp with time zone NOT NULL");
    return columns;
  }

  private static String originColumns() {
    return "source_request_id, source_file, source_location, first_recorded_at";
  }

  private static String originValues() {
    return "'%s', 'INE831R08076_coupon-details.json', '$.x[0]', now()".formatted(UUID.randomUUID());
  }

  private long count(String table) {
    return jdbc.sql("SELECT count(*) FROM securities_data." + table).query(Long.class).single();
  }
}
