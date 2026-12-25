package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import com.bondplatform.dataprocessing.bondyield.domain.NoYieldRules;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.review.application.GetSecurity;
import com.bondplatform.dataprocessing.review.domain.RatingObservation;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyLoader;
import com.bondplatform.dataprocessing.screener.application.ScreenerSource;
import com.bondplatform.dataprocessing.screener.domain.CurrentRatingRow;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.InterestSchedule;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilder;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSecurityRow;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.Structure;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Test cases I-SCR-06, I-SCR-08 and I-SCR-13 (LLD sections 20.6 and 20.9), and AC-2: the screener
 * load statements against the real schema and the V12 to V14 indexes.
 */
class JdbcScreenerSourceIT extends PostgresIntegrationTest {

  private static final String A = "INE000000A01";
  private static final String B = "INE000000B01";
  private static final String C = "INE000000C01";
  private static final LocalDate AS_OF = LocalDate.parse("2026-06-15");

  @Autowired private ScreenerSource source;
  @Autowired private GetSecurity getSecurity;
  @Autowired private DataSource dataSource;
  @Autowired private PlatformTransactionManager transactionManager;

  @Value("${spring.datasource.url}")
  private String databaseUrl;

  @Value("${spring.datasource.username}")
  private String databaseUser;

  @Value("${spring.datasource.password}")
  private String databasePassword;

  @Test
  void withoutABseSummaryTheAnchorIsNullAndTheCopyEmpty() {
    security(A);
    summary(A, "2026-03-31", "NSE", "10");
    rating(A, "CURRENT", "CRISIL", "AAA", null, "2026-01-01T00:00:00Z");

    ScreenerCopy copy = loader(Instant.parse("2026-06-15T06:00:00Z")).load();

    assertThat(copy.anchor()).isEmpty();
    assertThat(copy.rows()).isEmpty();
    assertThat(copy.asOfDate()).isEqualTo(AS_OF);
  }

  /** I-SCR-13 at a month-end anchor and at a leap-day anchor. */
  @ParameterizedTest(name = "anchor {0}")
  @CsvSource({"2026-03-31, 2026-02-28, 2025-03-31", "2028-02-29, 2028-01-29, 2027-02-28"})
  void volumesCoverEachPeriodWindowExactly(
      LocalDate anchor, LocalDate oneMonthStart, LocalDate universeStart) {
    assertThat(VolumePeriod.ONE_MONTH.windowStartExclusive(anchor)).isEqualTo(oneMonthStart);
    assertThat(VolumePeriod.TWELVE_MONTHS.windowStartExclusive(anchor)).isEqualTo(universeStart);
    security(A);
    security(B);
    security(C);
    // Each period's exclusive start and the day after it, each with its own power of two.
    SortedMap<LocalDate, BigInteger> volumes = new TreeMap<>();
    for (VolumePeriod period : VolumePeriod.values()) {
      LocalDate start = period.windowStartExclusive(anchor);
      volumes.putIfAbsent(start, BigInteger.ONE.shiftLeft(volumes.size()));
      volumes.putIfAbsent(start.plusDays(1), BigInteger.ONE.shiftLeft(volumes.size()));
    }
    volumes.putIfAbsent(anchor, BigInteger.ONE.shiftLeft(volumes.size()));
    volumes.forEach((date, volume) -> summary(A, date.toString(), "BSE", volume.toString()));
    LocalDate nullVolumeDay = anchor.minusDays(2);
    assertThat(volumes).doesNotContainKey(nullVolumeDay);
    summary(A, nullVolumeDay.toString(), "BSE", null);
    // The latest summary keeps its nulls; an earlier price never fills them.
    jdbc.sql(
            "UPDATE securities_data.security_daily_market_summaries SET close_price = NULL,"
                + " face_value = 1000.00, security_code = '975321'"
                + " WHERE isin = :isin AND trade_date = :anchor")
        .param("isin", A)
        .param("anchor", anchor)
        .update();
    summary(A, anchor.plusDays(1).toString(), "NSE", "999");
    summary(B, universeStart.toString(), "BSE", "5");
    summary(C, anchor.minusDays(40).toString(), "BSE", "7");

    ScreenerLoad load = source.load(AS_OF);

    assertThat(load.anchorDate()).isEqualTo(anchor);
    assertThat(load.securities())
        .as("B's only summary is at the universe's exclusive start")
        .extracting(row -> row.isin().value())
        .containsExactly(A, C);
    ScreenerSecurityRow a = load.securities().getFirst();
    for (VolumePeriod period : VolumePeriod.values()) {
      LocalDate start = period.windowStartExclusive(anchor);
      BigInteger expected =
          volumes.entrySet().stream()
              .filter(entry -> entry.getKey().isAfter(start) && !entry.getKey().isAfter(anchor))
              .map(Map.Entry::getValue)
              .reduce(BigInteger.ZERO, BigInteger::add);
      assertThat(a.tradedVolumes().forPeriod(period)).as(period.wireName()).isEqualTo(expected);
    }
    assertThat(a.lastTrade().tradeDate()).isEqualTo(anchor);
    assertThat(a.lastTrade().closePrice()).isNull();
    assertThat(a.lastTrade().faceValue()).isEqualTo(new BigDecimal("1000.00"));
    assertThat(a.lastTrade().tradedVolume()).isEqualTo(volumes.get(anchor));
    assertThat(a.bseScripCode()).isEqualTo("975321");
    ScreenerSecurityRow c = load.securities().get(1);
    assertThat(c.tradedVolumes().forPeriod(VolumePeriod.ONE_MONTH)).isEqualTo(BigInteger.ZERO);
    assertThat(c.tradedVolumes().forPeriod(VolumePeriod.TWO_MONTHS)).isEqualTo(7);
    assertThat(c.lastTrade().closePrice()).isEqualTo(new BigDecimal("101.2500"));
  }

  /**
   * Decision 0020, task D-4a: statement 1 joins the stored yield of the latest BSE summary only:
   * its XIRR at the stored scale, an out-of-range value with its reason, and no record as {@code
   * null}. A record of an older summary or of another exchange is never read.
   */
  @Test
  void universeStatementReadsTheYieldOfTheLatestBseSummaryOnly() {
    security(A);
    security(B);
    security(C);
    summary(A, "2026-06-11", "BSE", "1");
    summary(A, "2026-06-12", "BSE", "1");
    summary(A, "2026-06-12", "NSE", "1");
    summary(B, "2026-06-12", "BSE", "1");
    summary(C, "2026-06-12", "BSE", "1");
    yieldRecord(A, "2026-06-11", "BSE", "0.020000000000", null);
    yieldRecord(A, "2026-06-12", "NSE", "0.030000000000", null);
    yieldRecord(B, "2026-06-12", "BSE", null, "NO_PRICE");
    yieldRecord(C, "2026-06-12", "BSE", "0.600000000000", "OUT_OF_RANGE");
    yieldRecord(A, "2026-06-12", "BSE", "0.081234567890", null);

    List<ScreenerSecurityRow> rows = source.load(AS_OF).securities();

    assertThat(rows)
        .extracting(row -> row.isin().value(), ScreenerSecurityRow::yieldToMaturity)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                A, YieldFigure.shown(new BigDecimal("0.081234567890"))),
            org.assertj.core.groups.Tuple.tuple(B, YieldFigure.absent(YieldReason.NO_PRICE)),
            org.assertj.core.groups.Tuple.tuple(
                C, YieldFigure.outOfRange(new BigDecimal("0.600000000000"))));
  }

  // U-SCR-42: a stored value beside TOO_CLOSE_TO_MATURITY loads
  @Test
  void universeStatementReadsAValueTooCloseToMaturity() {
    security(A);
    summary(A, "2026-06-12", "BSE", "1");
    yieldRecord(A, "2026-06-12", "BSE", "0.332600000000", "TOO_CLOSE_TO_MATURITY");

    assertThat(source.load(AS_OF).securities().getFirst().yieldToMaturity())
        .isEqualTo(YieldFigure.tooCloseToMaturity(new BigDecimal("0.332600000000")));
  }

  @Test
  void latestSummaryWithoutRecordHasNoYieldFigure() {
    security(A);
    summary(A, "2026-06-12", "BSE", "1");
    summary(A, "2026-06-11", "BSE", "1");
    yieldRecord(A, "2026-06-11", "BSE", "0.020000000000", null);

    assertThat(source.load(AS_OF).securities().getFirst().yieldToMaturity()).isNull();
  }

  /** A stored reason the enum does not know fails the load without showing the text. */
  @Test
  void unknownStoredReasonFailsTheLoadWithoutShowingIt() {
    security(A);
    summary(A, "2026-06-12", "BSE", "1");
    yieldRecord(A, "2026-06-12", "BSE", null, "NO_PRICE");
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

      assertThatThrownBy(() -> source.load(AS_OF))
          .isInstanceOf(DataRetrievalFailureException.class)
          .hasMessage("Column xirr_reason has an unknown value");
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

  private void yieldRecord(
      String isin,
      String tradeDate,
      String exchange,
      @Nullable String xirr,
      @Nullable String reason) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_yields
              (isin, trade_date, exchange_name, calculation_version, settlement_date, xirr,
               xirr_reason, street_yield_reason, vwap_yield_reason, computed_at)
            VALUES (:isin, CAST(:tradeDate AS DATE), :exchange, 1, DATE '2026-06-16',
                    CAST(:xirr AS NUMERIC), :reason, 'NO_PRICE', 'NO_PRICE', now())
            """)
        .param("isin", isin)
        .param("tradeDate", tradeDate)
        .param("exchange", exchange)
        .param("xirr", xirr)
        .param("reason", reason)
        .update();
  }

  @Test
  void scalarsKeepTheirStoredValuesAndScale() {
    jdbc.sql(
            """
            INSERT INTO securities_data.securities
              (isin, issuer_name, issuer_ownership_type, redemption_date, collateral_status,
               coupon_rate_value, coupon_rate_unit, seniority_repayment, created_at, updated_at)
            VALUES (:isin, 'ABHFL', 'Non PSU', DATE '2029-06-08', 'Secured', 8.9400, 'PERCENT',
                    'Senior', now(), now())
            """)
        .param("isin", A)
        .update();
    summary(A, "2026-06-12", "BSE", "3");

    ScreenerSecurityRow row = source.load(AS_OF).securities().getFirst();

    assertThat(row.isin()).isEqualTo(Isin.of(A));
    assertThat(row.issuerName()).isEqualTo("ABHFL");
    assertThat(row.issuerOwnershipType()).isEqualTo("Non PSU");
    assertThat(row.redemptionDate()).isEqualTo(LocalDate.parse("2029-06-08"));
    assertThat(row.collateralStatus()).isEqualTo("Secured");
    assertThat(row.couponRate()).isEqualTo(new BigDecimal("8.9400"));
    assertThat(row.seniorityRepayment()).isEqualTo("Senior");
    assertThat(row.interestSchedule()).isEqualTo(InterestSchedule.NONE);
    assertThat(row.hasPartialRedemption()).isFalse();
  }

  /**
   * I-SCR-20, task D-4b1 (decision 0024): statement 1 reads the bond name, the former issuer names
   * in order without nulls, the finest industry level, the tax-free text, the CIN and the latest
   * BSE summary's short name, never an earlier or another exchange's; the copy derives the tax
   * treatment and listed shares from them.
   */
  @Test
  void universeStatementReadsTheBondPageFieldsAndTheLatestShortName() {
    jdbc.sql(
            """
            INSERT INTO securities_data.securities
              (isin, security_name, former_issuer_name_1, former_issuer_name_2,
               former_issuer_name_3, industry_macro, industry, industry_basic, tax_free,
               issuer_cin, created_at, updated_at)
            VALUES (:isin, 'SHRIRAM FINANCE LIMITED TR-I SR-V 9.4 NCD 12JL28', NULL,
                    'SHRIRAM TRANSPORT FINANCE COMPANY LIMITED', 'SHRIRAM CITY UNION FINANCE',
                    'Financial Services', 'Finance', 'Non Banking Financial Company (NBFC)',
                    'Yes', 'L65191TN1979PLC007874', now(), now())
            """)
        .param("isin", A)
        .update();
    security(B);
    summary(A, "2026-06-10", "BSE", "1");
    summary(A, "2026-06-12", "BSE", "1");
    // Review R1: B's BSE summary makes 06-13 the anchor, so A's later NSE row is inside it
    summary(A, "2026-06-13", "NSE", "1");
    summary(B, "2026-06-13", "BSE", "1");
    jdbc.sql(
            """
            UPDATE securities_data.security_daily_market_summaries
            SET security_short_name = CASE
              WHEN trade_date = DATE '2026-06-10' THEN 'SFL-OLD'
              WHEN exchange_name = 'NSE' THEN 'SFL-NSE'
              ELSE 'SFL-9.4-28' END
            WHERE isin = :isin
            """)
        .param("isin", A)
        .update();

    ScreenerLoad load = source.load(AS_OF);
    List<ScreenerSecurityRow> rows = load.securities();

    assertThat(load.anchorDate()).isEqualTo(LocalDate.parse("2026-06-13"));
    ScreenerSecurityRow row = rows.getFirst();
    assertThat(row.lastTrade().tradeDate()).isEqualTo(LocalDate.parse("2026-06-12"));
    assertThat(row.bondName()).isEqualTo("SHRIRAM FINANCE LIMITED TR-I SR-V 9.4 NCD 12JL28");
    assertThat(row.bseShortName()).isEqualTo("SFL-9.4-28");
    assertThat(row.formerIssuerNames())
        .containsExactly("SHRIRAM TRANSPORT FINANCE COMPANY LIMITED", "SHRIRAM CITY UNION FINANCE");
    assertThat(row.industry()).isEqualTo("Non Banking Financial Company (NBFC)");
    assertThat(row.taxFree()).isEqualTo("Yes");
    assertThat(row.issuerCin()).isEqualTo("L65191TN1979PLC007874");
    ScreenerSecurityRow bare = rows.get(1);
    assertThat(bare.bondName()).isNull();
    assertThat(bare.bseShortName()).isNull();
    assertThat(bare.formerIssuerNames()).isEmpty();
    assertThat(bare.industry()).isNull();
    assertThat(bare.taxFree()).isNull();
    assertThat(bare.issuerCin()).isNull();
    ScreenerBond bond =
        loader(Instant.parse("2026-06-15T06:00:00Z")).load().rows().stream()
            .filter(candidate -> candidate.isin().value().equals(A))
            .findFirst()
            .orElseThrow();
    assertThat(bond.bseShortName()).isEqualTo("SFL-9.4-28");
    assertThat(bond.taxTreatment()).isEqualTo(TaxTreatment.TAX_FREE);
    assertThat(bond.sharesListed()).isEqualTo(SharesListed.LISTED);
  }

  /** I-SCR-08: the interest windows and the partial-redemption flag from the database. */
  @Test
  void interestWindowsAndPartialRedemptionComeFromTheirIndexes() {
    List.of(A, B, C).forEach(JdbcScreenerSourceIT.this::security);
    List.of(A, B, C).forEach(isin -> summary(isin, "2026-06-12", "BSE", "1"));
    // A: an irregular early date, then quarterly to 2030; one date twice, once per category.
    cashFlow(A, "SCHEDULE", "Interest", "2020-01-03", "1");
    for (LocalDate due = LocalDate.parse("2020-03-31");
        due.isBefore(LocalDate.parse("2031-01-01"));
        due = due.plusMonths(3).withDayOfMonth(due.plusMonths(3).lengthOfMonth())) {
      cashFlow(A, "SCHEDULE", "Interest", due.toString(), "20");
    }
    cashFlow(A, "INTEREST", "Interest", "2026-03-31", "21");
    cashFlow(A, "SCHEDULE", "Redemption", "2026-04-15", "1000");
    cashFlow(A, "SCHEDULE", " interest ", null, "20");
    // B: matured, quarterly to 2025-12-31, with a partial redemption.
    for (String due :
        List.of("2024-12-31", "2025-03-31", "2025-06-30", "2025-09-30", "2025-12-31")) {
      cashFlow(B, "SCHEDULE", "INTEREST", due, "20");
    }
    cashFlow(B, "INTEREST", " interest ", "2024-09-30", "20");
    cashFlow(B, "INTEREST", "INTEREST", "2025-12-31", "21");
    cashFlow(B, "SCHEDULE", " Partial Redemption ", "2025-06-30", "500");
    // C: one interest date, at redemption, after the as-of date.
    cashFlow(C, "INTEREST", "Interest", "2027-06-01", "80");
    cashFlow(C, "SCHEDULE", "Interest", "2027-06-01", "81");
    jdbc.sql(
            "UPDATE securities_data.securities SET redemption_date = DATE '2025-12-31'"
                + " WHERE isin = :isin")
        .param("isin", B)
        .update();
    jdbc.sql(
            "UPDATE securities_data.securities SET redemption_date = DATE '2027-06-01'"
                + " WHERE isin = :isin")
        .param("isin", C)
        .update();

    ScreenerLoad load = source.load(AS_OF);

    InterestSchedule a = row(load, A).interestSchedule();
    assertThat(a.distinctDateCount()).isEqualTo(2);
    assertThat(a.datesFromAsOf())
        .containsExactlyElementsOf(
            dates("2026-03-31", "2026-06-30", "2026-09-30", "2026-12-31", "2027-03-31"));
    assertThat(a.lastDates())
        .containsExactlyElementsOf(
            dates("2029-12-31", "2030-03-31", "2030-06-30", "2030-09-30", "2030-12-31"));
    assertThat(row(load, A).hasPartialRedemption()).isFalse();
    InterestSchedule b = row(load, B).interestSchedule();
    assertThat(b.datesFromAsOf()).containsExactlyElementsOf(dates("2025-12-31"));
    assertThat(b.lastDates())
        .containsExactlyElementsOf(
            dates("2024-12-31", "2025-03-31", "2025-06-30", "2025-09-30", "2025-12-31"));
    assertThat(row(load, B).hasPartialRedemption()).isTrue();
    InterestSchedule c = row(load, C).interestSchedule();
    assertThat(c.distinctDateCount()).isEqualTo(1);
    assertThat(c.datesFromAsOf()).containsExactlyElementsOf(dates("2027-06-01"));

    ScreenerCopy copy = loader(Instant.parse("2026-06-15T06:00:00Z")).load();
    assertThat(bond(copy, A).interestFrequency()).isEqualTo(InterestFrequency.QUARTERLY);
    assertThat(bond(copy, B).matured()).isTrue();
    assertThat(bond(copy, B).interestFrequency())
        .as("a matured bond reads its last 5 dates")
        .isEqualTo(InterestFrequency.QUARTERLY);
    assertThat(bond(copy, B).structure()).isEqualTo(Structure.PART_REPAYMENT);
    assertThat(bond(copy, C).interestFrequency()).isEqualTo(InterestFrequency.AT_MATURITY);
  }

  /**
   * I-SCR-08: a short final interest period ending at redemption, read from the database the day
   * before redemption (INE01CY077B7 was shown as {@code OTHER}).
   */
  @Test
  void shortFinalInterestPeriodKeepsTheBondsFrequency() {
    List.of(A, B, C).forEach(JdbcScreenerSourceIT.this::security);
    List.of(A, B, C).forEach(isin -> summary(isin, "2026-06-12", "BSE", "1"));
    // A: monthly on the 1st from 2024-07-01, then 13 days to redemption on 2026-06-14.
    for (LocalDate due = LocalDate.parse("2024-07-01");
        !due.isAfter(LocalDate.parse("2026-06-01"));
        due = due.plusMonths(1)) {
      cashFlow(A, "INTEREST", "Interest", due.toString(), "1");
    }
    cashFlow(A, "INTEREST", "Interest", "2026-06-14", "1");
    cashFlow(A, "SCHEDULE", "Redemption", "2026-06-14", "1000");
    // B: quarterly twice, then 20 days to redemption.
    for (String due : List.of("2026-03-31", "2026-06-30", "2026-07-20")) {
      cashFlow(B, "SCHEDULE", "Interest", due, "20");
    }
    // C: irregular gaps of 61 and 60 days, then 6 days to redemption.
    for (String due : List.of("2026-04-15", "2026-06-15", "2026-08-14", "2026-08-20")) {
      cashFlow(C, "SCHEDULE", "Interest", due, "20");
    }
    redeemOn(A, "2026-06-14");
    redeemOn(B, "2026-07-20");
    redeemOn(C, "2026-08-20");
    LocalDate asOf = LocalDate.parse("2026-06-13");

    InterestSchedule a = row(source.load(asOf), A).interestSchedule();
    assertThat(a.datesFromAsOf()).containsExactlyElementsOf(dates("2026-06-01", "2026-06-14"));
    assertThat(a.lastDates())
        .containsExactlyElementsOf(
            dates("2026-03-01", "2026-04-01", "2026-05-01", "2026-06-01", "2026-06-14"));

    ScreenerCopy copy = loader(Instant.parse("2026-06-13T06:00:00Z")).load();
    assertThat(copy.asOfDate()).isEqualTo(asOf);
    assertThat(bond(copy, A).interestFrequency()).isEqualTo(InterestFrequency.MONTHLY);
    assertThat(bond(copy, B).interestFrequency()).isEqualTo(InterestFrequency.QUARTERLY);
    assertThat(bond(copy, C).interestFrequency()).isEqualTo(InterestFrequency.OTHER);
  }

  /** I-SCR-06: each agency's loaded rating is the one the security API shows as current. */
  @Test
  void currentRatingsMatchTheSecurityApi() {
    security(A);
    security(B);
    security(C);
    summary(A, "2026-06-12", "BSE", "1");
    summary(B, "2026-06-12", "BSE", "1");
    // C is outside the universe: its ratings are not loaded.
    rating(C, "CURRENT", "CRISIL", "AAA", "2026-01-01", "2026-01-01T00:00:00Z");
    rating(A, "CURRENT", "ICRA", "AA", "2025-01-10", "2026-02-01T00:00:00Z");
    rating(A, "CURRENT", "ICRA", "AA+", "2025-06-01", "2026-01-01T00:00:00Z");
    rating(A, "CURRENT", "CRISIL", "A", null, "2026-03-01T00:00:00Z");
    rating(A, "CURRENT", "CRISIL", "A+", "2024-01-01", "2026-01-01T00:00:00Z");
    rating(A, "CURRENT", "CARE", "BBB", "2025-01-01", "2026-01-01T00:00:00Z");
    rating(A, "CURRENT", "CARE", "BBB+", "2025-01-01", "2026-04-01T00:00:00Z");
    rating(A, "CURRENT", null, "BB", null, "2026-01-01T00:00:00Z");
    // Equal on rating date and recording time: the lower id wins.
    rating(
        UUID.fromString("00000000-0000-0000-0000-000000000001"),
        A,
        "CURRENT",
        "ACUITE",
        "BBB",
        "2025-03-01",
        "2026-01-01T00:00:00Z");
    rating(
        UUID.fromString("ffffffff-0000-0000-0000-000000000000"),
        A,
        "CURRENT",
        "ACUITE",
        "BBB-",
        "2025-03-01",
        "2026-01-01T00:00:00Z");
    rating(A, "EARLIER", "INDIA RATINGS", "D", "2026-05-01", "2026-05-01T00:00:00Z");

    ScreenerLoad load = source.load(AS_OF);

    List<RatingObservation> shown = getSecurity.find(Isin.of(A)).orElseThrow().currentRatings();
    assertThat(load.currentRatingsOf(Isin.of(A)))
        .extracting(
            rating -> rating.agencyName() + " " + rating.rating() + " " + rating.ratingDate())
        .containsExactlyInAnyOrderElementsOf(
            shown.stream()
                .map(
                    rating ->
                        rating.ratingAgencyName()
                            + " "
                            + rating.rating()
                            + " "
                            + rating.ratingDate())
                .toList());
    assertThat(load.currentRatingsOf(Isin.of(A)))
        .extracting(CurrentRatingRow::rating)
        .containsExactlyInAnyOrder("AA+", "A+", "BBB+", "BB", "BBB")
        .doesNotContain("D");
    assertThat(load.currentRatingsOf(Isin.of(B))).isEmpty();
    assertThat(load.currentRatings()).containsOnlyKeys(Isin.of(A));
  }

  /**
   * I-SCR-06: a summary committed inside the universe window while the load runs is seen by none of
   * its statements, so the security it adds has no row, rating or cash flow in this load; and the
   * transaction is read-only, repeatable-read, with its local limits.
   */
  @Test
  void everyStatementSeesTheMomentTheLoadStarted() {
    security(A);
    security(B);
    summary(A, "2026-06-12", "BSE", "1");
    rating(B, "CURRENT", "CRISIL", "AAA", "2026-01-01", "2026-01-01T00:00:00Z");
    cashFlow(B, "SCHEDULE", "Interest", "2026-09-30", "20");
    NamedParameterJdbcTemplate spied = spy(new NamedParameterJdbcTemplate(dataSource));
    JdbcClient other = otherConnection();
    Map<String, Object> settings = new HashMap<>();
    doAnswer(
            invocation -> {
              Object anchor = invocation.callRealMethod();
              settings.putAll(
                  spied.queryForMap(
                      """
                      SELECT current_setting('work_mem') AS work_mem,
                             current_setting('statement_timeout') AS statement_timeout,
                             current_setting('transaction_isolation') AS isolation,
                             current_setting('transaction_read_only') AS read_only
                      """,
                      Map.of()));
              other
                  .sql(
                      "INSERT INTO securities_data.security_daily_market_summaries (isin,"
                          + " trade_date, exchange_name, traded_volume, source_request_id,"
                          + " source_file, source_location, created_at, updated_at) VALUES ('"
                          + B
                          + "', DATE '2026-06-11', 'BSE', 9, gen_random_uuid(), 'f.csv', '1',"
                          + " now(), now())")
                  .update();
              return anchor;
            })
        .when(spied)
        .queryForObject(eq(ScreenerSql.ANCHOR), anyMap(), eq(LocalDate.class));

    ScreenerLoad load =
        new JdbcScreenerSource(spied, transactionManager, new RecordedMetrics()).load(AS_OF);

    assertThat(load.anchorDate()).isEqualTo(LocalDate.parse("2026-06-12"));
    assertThat(load.securities()).extracting(row -> row.isin().value()).containsExactly(A);
    assertThat(load.currentRatings()).isEmpty();
    assertThat(settings)
        .containsEntry("work_mem", "32MB")
        .containsEntry("statement_timeout", "10s")
        .containsEntry("isolation", "repeatable read")
        .containsEntry("read_only", "on");
    assertThat(source.load(AS_OF).securities())
        .as("the next load sees the committed summary")
        .extracting(row -> row.isin().value())
        .containsExactly(A, B);
  }

  /**
   * The cash-flow statement can read interest dates on V13 and the partial-redemption flag on V14:
   * with sequential scans disabled, its plan names both partial indexes, so their predicates match.
   */
  @Test
  void cashFlowStatementReadsTheV13AndV14Indexes() {
    security(A);
    summary(A, "2026-06-12", "BSE", "1");
    cashFlow(A, "SCHEDULE", "Interest", "2026-09-30", "20");
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    List<String> plan =
        transaction.execute(
            status -> {
              NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(dataSource);
              named.queryForMap("SELECT set_config('enable_seqscan', 'off', true)", Map.of());
              return named.queryForList(
                  "EXPLAIN (FORMAT JSON) " + ScreenerSql.CASH_FLOWS,
                  Map.of(
                      "universe_start", LocalDate.parse("2025-06-12"),
                      "anchor_date", LocalDate.parse("2026-06-12"),
                      "as_of_date", AS_OF),
                  String.class);
            });

    assertThat(String.join("\n", Objects.requireNonNull(plan)))
        .contains("\"security_cash_flows_interest_by_due_date\"")
        .contains("\"security_cash_flows_partial_redemptions\"");
  }

  /** A statement that cannot finish within 10 seconds fails the load as a timeout. */
  @Test
  void statementOverTheTimeoutFailsTheLoad() throws SQLException {
    security(A);
    summary(A, "2026-06-12", "BSE", "1");
    try (Connection locker =
        new DriverManagerDataSource(databaseUrl, databaseUser, databasePassword).getConnection()) {
      locker.setAutoCommit(false);
      try (Statement lock = locker.createStatement()) {
        lock.execute("LOCK TABLE securities_data.security_ratings IN ACCESS EXCLUSIVE MODE");
      }
      long started = System.nanoTime();

      assertThatThrownBy(() -> source.load(AS_OF))
          .isInstanceOf(DataAccessException.class)
          .isInstanceOf(QueryTimeoutException.class);
      assertThat(Duration.ofNanos(System.nanoTime() - started))
          .isBetween(Duration.ofSeconds(9), Duration.ofSeconds(20));
      locker.rollback();
    }
    assertThat(source.load(AS_OF).securities()).hasSize(1);
  }

  /** I-SCR-31: each loaded reason is worded from PostgreSQL, payments read only where needed. */
  @Test
  void wordsEachLoadedReasonFromTheStoredData() {
    List<String> reasons =
        List.of(
            "OUT_OF_RANGE",
            "MISSING_FUTURE_AMOUNTS",
            "INCONSISTENT_SCHEDULE",
            "MATURED",
            "NO_CASH_FLOWS",
            "NO_PRICE");
    for (int i = 0; i < reasons.size(); i++) {
      String isin = isinOf(i);
      security(isin);
      redeemOn(isin, "2029-02-05");
      summary(isin, "2026-06-12", "BSE", "1");
      yieldRecord(isin, "2026-06-12", "BSE", null, reasons.get(i));
    }
    cashFlow(isinOf(1), "SCHEDULE", "Redemption", "2029-02-05", "1");
    cashFlow(isinOf(2), "SCHEDULE", "Interest", "2028-02-05", "100");

    ScreenerCopy copy = rulesLoader(source).load();

    assertThat(bond(copy, isinOf(1)).noYieldReason())
        .isEqualTo(
            "NSDL lists a repayment of only ₹1.00 on a bond with a face value of ₹1000.00, so the "
                + "repayment amount looks incomplete.");
    assertThat(bond(copy, isinOf(2)).noYieldReason())
        .startsWith("NSDL's schedule does not show a final repayment");
    assertThat(bond(copy, isinOf(4)).noYieldReason())
        .isEqualTo("The depository (NSDL) has not published a payment schedule for this bond.");
    assertThat(copy.rows()).allSatisfy(row -> assertThat(row.noYieldReason()).isNotBlank());
  }

  /** I-SCR-31: a failing payments statement fails the load; without such bonds it is not run. */
  @Test
  void failingPaymentsStatementFailsTheLoadUnlessSkipped() {
    security(A);
    summary(A, "2026-06-12", "BSE", "1");
    yieldRecord(A, "2026-06-12", "BSE", null, "NO_PRICE");
    NamedParameterJdbcTemplate jdbcSpy = spy(new NamedParameterJdbcTemplate(dataSource));
    doThrow(new QueryTimeoutException("timed out"))
        .when(jdbcSpy)
        .query(
            eq(ScreenerSql.SCHEDULED_FLOWS),
            any(SqlParameterSource.class),
            any(RowCallbackHandler.class));
    ScreenerSource failing =
        new JdbcScreenerSource(jdbcSpy, transactionManager, new RecordedMetrics());

    assertThat(failing.load(AS_OF).securities()).hasSize(1);
    jdbc.sql("UPDATE securities_data.security_yields SET xirr_reason = 'OUT_OF_RANGE'").update();

    assertThatThrownBy(() -> failing.load(AS_OF)).isInstanceOf(QueryTimeoutException.class);
  }

  private static String isinOf(int index) {
    return "INE00000%03dA".formatted(index).substring(0, 11) + "1";
  }

  private static ScreenerCopyLoader rulesLoader(ScreenerSource from) {
    return new ScreenerCopyLoader(
        from,
        new ScreenerRowBuilder(new NoYieldRules()),
        Clock.fixed(Instant.parse("2026-06-15T06:00:00Z"), ZoneOffset.UTC));
  }

  private static ScreenerSecurityRow row(ScreenerLoad load, String isin) {
    return load.securities().stream()
        .filter(row -> row.isin().value().equals(isin))
        .findFirst()
        .orElseThrow();
  }

  private static ScreenerBond bond(ScreenerCopy copy, String isin) {
    return copy.rows().stream()
        .filter(bond -> bond.isin().value().equals(isin))
        .findFirst()
        .orElseThrow();
  }

  private ScreenerCopyLoader loader(Instant at) {
    return new ScreenerCopyLoader(
        source, new ScreenerRowBuilder(NoYieldFallbacks::explain), Clock.fixed(at, ZoneOffset.UTC));
  }

  private JdbcClient otherConnection() {
    return JdbcClient.create(
        new DriverManagerDataSource(databaseUrl, databaseUser, databasePassword));
  }

  private static List<LocalDate> dates(String... values) {
    return Arrays.stream(values).map(LocalDate::parse).toList();
  }

  private void redeemOn(String isin, String redemptionDate) {
    jdbc.sql(
            "UPDATE securities_data.securities SET redemption_date = CAST(:date AS DATE)"
                + " WHERE isin = :isin")
        .param("date", redemptionDate)
        .param("isin", isin)
        .update();
  }

  private void security(String isin) {
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                + " VALUES (:isin, now(), now())")
        .param("isin", isin)
        .update();
  }

  /** A summary priced at 101.2500 for face value 1000, with a volume or none. */
  private void summary(String isin, String tradeDate, String exchange, @Nullable String volume) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_daily_market_summaries
              (isin, trade_date, exchange_name, security_code, close_price, traded_volume,
               face_value, source_request_id, source_file, source_location, created_at,
               updated_at)
            VALUES (:isin, CAST(:tradeDate AS DATE), :exchange, '974000', 101.2500,
                    CAST(:volume AS NUMERIC), 1000, :request, 'f.csv', '1', now(), now())
            """)
        .param("isin", isin)
        .param("tradeDate", tradeDate)
        .param("exchange", exchange)
        .param("volume", volume)
        .param("request", UUID.randomUUID())
        .update();
  }

  private void rating(
      String isin,
      String category,
      @Nullable String agency,
      String rating,
      @Nullable String ratingDate,
      String recordedAt) {
    rating(UUID.randomUUID(), isin, category, agency, rating, ratingDate, recordedAt);
  }

  private void rating(
      UUID id,
      String isin,
      String category,
      @Nullable String agency,
      String rating,
      @Nullable String ratingDate,
      String recordedAt) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_ratings
              (id, isin, source_category, rating_agency_name, rating, rating_date,
               source_request_id, source_file, source_location, first_recorded_at)
            VALUES (:id, :isin, :category, :agency, :rating, CAST(:ratingDate AS DATE), :request,
                    'a.json', '$.r', CAST(:recordedAt AS TIMESTAMPTZ))
            """)
        .param("id", id)
        .param("isin", isin)
        .param("category", category)
        .param("agency", agency)
        .param("rating", rating)
        .param("ratingDate", ratingDate)
        .param("request", UUID.randomUUID())
        .param("recordedAt", recordedAt)
        .update();
  }

  private void cashFlow(
      String isin, String category, String eventType, @Nullable String dueDate, String amount) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_cash_flows
              (id, isin, source_category, event_type, due_date, amount_payable,
               source_request_id, source_file, source_location, first_recorded_at)
            VALUES (:id, :isin, :category, :eventType, CAST(:dueDate AS DATE),
                    CAST(:amount AS NUMERIC), :request, 'a.json', '$.c', now())
            """)
        .param("id", UUID.randomUUID())
        .param("isin", isin)
        .param("category", category)
        .param("eventType", eventType)
        .param("dueDate", dueDate)
        .param("amount", amount)
        .param("request", UUID.randomUUID())
        .update();
  }
}
