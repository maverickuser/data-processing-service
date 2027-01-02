package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.screener.application.VolumeSource;
import com.bondplatform.dataprocessing.screener.domain.DailyTrade;
import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.TradingChart;
import com.bondplatform.dataprocessing.screener.domain.VolumeRead;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Test cases I-SCR-17 (decision 0015) and I-SCR-32 (decision 0045): a volume series' days read from
 * the real schema (LLD section 20.13): every BSE market day of the window, whichever bond traded,
 * the chosen bonds' units summed per day, and, as {@code processing_reader}, one bond's trades with
 * their stored yields.
 */
@ExtendWith(OutputCaptureExtension.class)
class JdbcVolumeSourceIT extends PostgresIntegrationTest {

  private static final String BOND = "INE0O7U07046";
  private static final String SIBLING = "INE831R08076";
  private static final String OTHER = "INE002A08534";
  private static final String REPAIR =
      "{\"frequency\":1,\"mismatch\":{\"code\":\"LONG_PERIOD\",\"dueDate\":\"2027-01-05\"}}";

  private static final LocalDate FROM_EXCLUSIVE = LocalDate.parse("2026-06-01");
  private static final LocalDate TO = LocalDate.parse("2026-06-30");

  @Autowired private VolumeSource source;

  @Value("${spring.datasource.url}")
  private String databaseUrl;

  @Value("${spring.datasource.username}")
  private String databaseUser;

  @Value("${spring.datasource.password}")
  private String databasePassword;

  @Test
  void readsEveryBseMarketDayOfTheWindowAndTheChosenBondsUnitsPerDay() {
    for (String isin : new String[] {BOND, SIBLING, OTHER}) {
      security(isin);
    }
    // Outside the window: the excluded first bound and the day after the last
    summary(BOND, "2026-06-01", "BSE", "500");
    summary(BOND, "2026-07-01", "BSE", "500");
    summary(BOND, "2026-06-02", "BSE", "10");
    summary(SIBLING, "2026-06-02", "BSE", "5");
    // A market day only because another bond traded
    summary(OTHER, "2026-06-03", "BSE", "99");
    // NSE is no BSE market day and its volume is not counted
    summary(BOND, "2026-06-04", "NSE", "70");
    // A summary without a volume counts the day but adds nothing
    summary(SIBLING, "2026-06-05", "BSE", null);
    summary(BOND, "2026-06-30", "BSE", "123456789012345678901234567890");

    DailyVolumes volumes =
        source.read(Set.of(Isin.of(BOND), Isin.of(SIBLING)), FROM_EXCLUSIVE, TO, null).volumes();

    assertThat(volumes.marketDays())
        .containsExactly(
            LocalDate.parse("2026-06-02"),
            LocalDate.parse("2026-06-03"),
            LocalDate.parse("2026-06-05"),
            LocalDate.parse("2026-06-30"));
    assertThat(volumes.unitsByDay())
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                LocalDate.parse("2026-06-02"),
                BigInteger.valueOf(15),
                LocalDate.parse("2026-06-30"),
                new BigInteger("123456789012345678901234567890")));
  }

  @Test
  void windowWithoutSummariesHasNoMarketDays() {
    security(BOND);

    DailyVolumes volumes = source.read(Set.of(Isin.of(BOND)), FROM_EXCLUSIVE, TO, null).volumes();

    assertThat(volumes.marketDays()).isEmpty();
    assertThat(volumes.unitsByDay()).isEmpty();
  }

  /** A statement held past the 5-second timeout fails as a timeout, then the source reads again. */
  @Test
  void statementOverTheTimeoutFailsAsATimeout() throws SQLException {
    security(BOND);
    summary(BOND, "2026-06-02", "BSE", "10");
    try (Connection locker =
        new DriverManagerDataSource(databaseUrl, databaseUser, databasePassword).getConnection()) {
      locker.setAutoCommit(false);
      try (Statement lock = locker.createStatement()) {
        lock.execute(
            "LOCK TABLE securities_data.security_daily_market_summaries IN ACCESS EXCLUSIVE MODE");
      }
      long started = System.nanoTime();

      assertThatThrownBy(() -> source.read(Set.of(Isin.of(BOND)), FROM_EXCLUSIVE, TO, null))
          .isInstanceOf(QueryTimeoutException.class);
      assertThat(Duration.ofNanos(System.nanoTime() - started))
          .isBetween(Duration.ofSeconds(4), Duration.ofSeconds(15));
      locker.rollback();
    }
    assertThat(source.read(Set.of(Isin.of(BOND)), FROM_EXCLUSIVE, TO, null).volumes().marketDays())
        .hasSize(1);
  }

  /** I-SCR-32: every stored value as it is, and what is not stored stays missing. */
  @Test
  void readsOneBondsTradesAndStoredYieldsAsStored() {
    security(BOND);
    security(OTHER);
    for (String day : new String[] {"2026-06-01", "2026-06-02", "2026-06-03", "2026-07-01"}) {
      summary(BOND, day, "BSE", "10");
    }
    summary(BOND, "2026-06-04", "BSE", null);
    summary(BOND, "2026-06-05", "NSE", "10");
    summary(OTHER, "2026-06-08", "BSE", "10");
    yieldRecord(BOND, "2026-06-01", "BSE", "0.01", null, null);
    yieldRecord(BOND, "2026-06-02", "BSE", "0.081234567890", null, REPAIR);
    yieldRecord(BOND, "2026-06-04", "BSE", "0.600000000000", "OUT_OF_RANGE", null);
    yieldRecord(BOND, "2026-06-05", "NSE", "0.02", null, null);
    yieldRecord(OTHER, "2026-06-08", "BSE", "0.03", null, null);
    jdbc.sql(
            "UPDATE securities_data.security_daily_market_summaries"
                + " SET number_of_trades = 7, turnover = 2530000.50"
                + " WHERE trade_date = DATE '2026-06-02'")
        .update();
    jdbc.sql(
            "UPDATE securities_data.security_daily_market_summaries SET close_price = NULL"
                + " WHERE trade_date = DATE '2026-06-04'")
        .update();
    jdbc.sql(
            "UPDATE securities_data.security_yields SET price_basis = 'DIRTY',"
                + " price_basis_source = 'INFERRED' WHERE trade_date = DATE '2026-06-02'")
        .update();
    RecordedMetrics metrics = new RecordedMetrics();

    Map<LocalDate, DailyTrade> trades =
        asReader(metrics).read(Set.of(Isin.of(BOND)), FROM_EXCLUSIVE, TO, Isin.of(BOND)).trades();

    BigDecimal close = new BigDecimal("101.2500");
    assertThat(trades)
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                LocalDate.parse("2026-06-02"),
                new DailyTrade(
                    close,
                    BigInteger.valueOf(7),
                    new BigDecimal("2530000.50"),
                    YieldFigure.shown(new BigDecimal("0.081234567890")),
                    PriceBasis.DIRTY,
                    PriceBasisSource.INFERRED),
                LocalDate.parse("2026-06-03"),
                new DailyTrade(
                    close,
                    null,
                    null,
                    YieldFigure.absent(YieldReason.NOT_YET_COMPUTED),
                    null,
                    null),
                LocalDate.parse("2026-06-04"),
                new DailyTrade(
                    null,
                    null,
                    null,
                    YieldFigure.outOfRange(new BigDecimal("0.600000000000")),
                    null,
                    null)));
    assertThat(metrics.all()).isEmpty();
  }

  /**
   * I-SCR-32: the chart's price basis is the newest record's. A calculation version 1 record has
   * none, even with the stale pair a rollback leaves (LLD section 26.7), and no older record's is
   * taken instead.
   */
  @Test
  void newestRecordOfVersionOneGivesTheChartNoPriceBasisWhateverItsColumnsHold() {
    security(BOND);
    for (String day : new String[] {"2026-06-02", "2026-06-03"}) {
      summary(BOND, day, "BSE", "10");
      yieldRecord(BOND, day, "BSE", "0.08", null, null);
    }
    jdbc.sql(
            "UPDATE securities_data.security_yields SET price_basis = 'DIRTY',"
                + " price_basis_source = 'INFERRED'")
        .update();
    assertThat(chart().priceBasis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(chart().priceBasisSource()).isEqualTo(PriceBasisSource.INFERRED);

    jdbc.sql(
            "UPDATE securities_data.security_yields SET calculation_version = 1"
                + " WHERE trade_date = DATE '2026-06-03'")
        .update();

    assertThat(chart().priceBasis()).isNull();
    assertThat(chart().priceBasisSource()).isNull();
  }

  /** I-SCR-32: unreadable repairs hide their dates' yields and are reported once per read. */
  @Test
  void unreadableStoredRepairsHideTheirYieldsAndAreReportedOnce(CapturedOutput output) {
    security(BOND);
    for (String day : new String[] {"2026-06-02", "2026-06-03", "2026-06-04"}) {
      summary(BOND, day, "BSE", "10");
    }
    yieldRecord(BOND, "2026-06-02", "BSE", "0.08", null, "{\"frequency\":\"secret\"}");
    yieldRecord(BOND, "2026-06-03", "BSE", "0.08", null, REPAIR);
    yieldRecord(BOND, "2026-06-04", "BSE", "0.08", null, "[\"secret\"]");
    RecordedMetrics metrics = new RecordedMetrics();

    Map<LocalDate, DailyTrade> trades =
        asReader(metrics).read(Set.of(Isin.of(BOND)), FROM_EXCLUSIVE, TO, Isin.of(BOND)).trades();

    YieldFigure error = YieldFigure.absent(YieldReason.CALCULATION_ERROR);
    assertThat(trades).hasSize(3);
    assertThat(xirr(trades, "2026-06-02")).isEqualTo(error);
    assertThat(xirr(trades, "2026-06-03")).isEqualTo(YieldFigure.shown(new BigDecimal("0.08")));
    assertThat(xirr(trades, "2026-06-04")).isEqualTo(error);
    List<String> warnings =
        output.getAll().lines().filter(line -> line.contains("repair unreadable")).toList();
    assertThat(warnings).hasSize(1);
    assertThat(warnings.getFirst())
        .contains(BOND)
        .contains("\"dates\":2}")
        .doesNotContain("secret");
    assertThat(metrics.of(Metric.UNREADABLE_SCHEDULE_REPAIRS))
        .containsExactly(
            new RecordedMetrics.Recorded(Metric.UNREADABLE_SCHEDULE_REPAIRS, 1, Map.of()));
  }

  /**
   * I-SCR-32: with the yields locked, a read without a detailed bond never touches them, and one
   * with it fails whole as a timeout, then reads again.
   */
  @Test
  void tradesHeldOverTheTimeoutFailTheWholeReadAndOnlyAreReadWhenAskedFor() throws SQLException {
    security(BOND);
    summary(BOND, "2026-06-02", "BSE", "10");
    VolumeSource reader = asReader(new RecordedMetrics());
    Set<Isin> bond = Set.of(Isin.of(BOND));
    try (Connection locker =
        new DriverManagerDataSource(databaseUrl, databaseUser, databasePassword).getConnection()) {
      locker.setAutoCommit(false);
      try (Statement lock = locker.createStatement()) {
        lock.execute("LOCK TABLE securities_data.security_yields IN ACCESS EXCLUSIVE MODE");
      }

      VolumeRead volumesOnly = reader.read(bond, FROM_EXCLUSIVE, TO, null);
      assertThat(volumesOnly.volumes().marketDays()).hasSize(1);
      assertThat(volumesOnly.trades()).isEmpty();
      long started = System.nanoTime();
      assertThatThrownBy(() -> reader.read(bond, FROM_EXCLUSIVE, TO, Isin.of(BOND)))
          .isInstanceOf(QueryTimeoutException.class);
      assertThat(Duration.ofNanos(System.nanoTime() - started))
          .isBetween(Duration.ofSeconds(4), Duration.ofSeconds(15));
      locker.rollback();
    }

    assertThat(reader.read(bond, FROM_EXCLUSIVE, TO, Isin.of(BOND)).trades()).hasSize(1);
  }

  private TradingChart chart() {
    VolumeRead read =
        asReader(new RecordedMetrics())
            .read(Set.of(Isin.of(BOND)), FROM_EXCLUSIVE, TO, Isin.of(BOND));
    return TradingChart.of(read.volumes(), read.trades(), VolumeScope.BOND, null);
  }

  /** The source on the read function's own login, so a missing grant fails the test. */
  private VolumeSource asReader(RecordedMetrics metrics) {
    jdbc.sql("ALTER ROLE processing_reader PASSWORD 'screener-reader'").update();
    DriverManagerDataSource database =
        new DriverManagerDataSource(databaseUrl, "processing_reader", "screener-reader");
    return new JdbcVolumeSource(
        new NamedParameterJdbcTemplate(database),
        new DataSourceTransactionManager(database),
        metrics);
  }

  private static YieldFigure xirr(Map<LocalDate, DailyTrade> trades, String day) {
    return Objects.requireNonNull(trades.get(LocalDate.parse(day))).xirr();
  }

  private void yieldRecord(
      String isin,
      String tradeDate,
      String exchange,
      String xirr,
      @Nullable String reason,
      @Nullable String repair) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_yields
              (isin, trade_date, exchange_name, calculation_version, settlement_date, xirr,
               xirr_reason, street_yield_reason, vwap_yield_reason, schedule_repair, computed_at)
            VALUES (:isin, CAST(:tradeDate AS DATE), :exchange, 2, CAST(:tradeDate AS DATE),
                    CAST(:xirr AS NUMERIC), :reason, 'NO_PRICE', 'NO_PRICE',
                    CAST(:repair AS JSONB), now())
            """)
        .param("isin", isin)
        .param("tradeDate", tradeDate)
        .param("exchange", exchange)
        .param("xirr", xirr)
        .param("reason", reason)
        .param("repair", repair)
        .update();
  }

  private void security(String isin) {
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                + " VALUES (:isin, now(), now())")
        .param("isin", isin)
        .update();
  }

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
}
