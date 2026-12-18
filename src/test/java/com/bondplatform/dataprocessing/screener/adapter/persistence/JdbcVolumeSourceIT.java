package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.screener.application.VolumeSource;
import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Test case I-SCR-17, decision 0015: a volume series' days read from the real schema (LLD section
 * 20.13): every BSE market day of the window, whichever bond traded, and the chosen bonds' units
 * summed per day.
 */
class JdbcVolumeSourceIT extends PostgresIntegrationTest {

  private static final String BOND = "INE0O7U07046";
  private static final String SIBLING = "INE831R08076";
  private static final String OTHER = "INE002A08534";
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

    DailyVolumes volumes = source.read(Set.of(Isin.of(BOND), Isin.of(SIBLING)), FROM_EXCLUSIVE, TO);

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

    DailyVolumes volumes = source.read(Set.of(Isin.of(BOND)), FROM_EXCLUSIVE, TO);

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

      assertThatThrownBy(() -> source.read(Set.of(Isin.of(BOND)), FROM_EXCLUSIVE, TO))
          .isInstanceOf(QueryTimeoutException.class);
      assertThat(Duration.ofNanos(System.nanoTime() - started))
          .isBetween(Duration.ofSeconds(4), Duration.ofSeconds(15));
      locker.rollback();
    }
    assertThat(source.read(Set.of(Isin.of(BOND)), FROM_EXCLUSIVE, TO).marketDays()).hasSize(1);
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
