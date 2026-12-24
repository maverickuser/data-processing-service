package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.bondplatform.dataprocessing.DataProcessingApplication;
import com.bondplatform.dataprocessing.shared.adapter.web.SecurityHeadersFilter;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Test case I-SCR-23 (decision 0033, AC-1 to AC-3): the application logged in as {@code
 * processing_reader} with a controlled clock reloads its copy only when the counter changed, and
 * serves the held copy when the counter cannot be read.
 */
@ExtendWith(OutputCaptureExtension.class)
class ScreenerDataGenerationIT extends ScreenerHttpTest {

  private static final String ISIN = isin('G', 1);

  @Value("${spring.datasource.url}")
  private String url;

  @Value("${spring.datasource.username}")
  private String master;

  @Value("${spring.datasource.password}")
  private String masterPassword;

  private @Nullable ConfigurableApplicationContext reader;

  @AfterEach
  void stopReader() {
    if (reader != null) {
      reader.close();
    }
  }

  @Test
  void reloadsOnlyWhenTheCounterChangedAndServesTheHeldCopyWhenItCannotBeRead(CapturedOutput output)
      throws Exception {
    security(ISIN, "GENERATION ISSUER", "8", asOf().plusYears(3), null, null, null);
    traded(ISIN);
    record("0.070000000000");
    jdbc.sql("ALTER ROLE processing_reader PASSWORD 'screener-reader'").update();
    ConfigurableApplicationContext started =
        new SpringApplicationBuilder(
                DataProcessingApplication.class, MovableClockConfiguration.class)
            .web(WebApplicationType.SERVLET)
            .run(
                "--server.port=0",
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=processing_reader",
                "--spring.datasource.password=screener-reader");
    reader = started;
    assertThat(
            jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE usename = 'processing_reader'")
                .query(Long.class)
                .single())
        .as("starting the context reads no counter")
        .isZero();
    MovableClock clock = started.getBean(MovableClock.class);
    MockMvc http =
        MockMvcBuilders.webAppContextSetup((WebApplicationContext) started)
            .addFilters(
                started.getBean(SecurityHeadersFilter.class),
                started.getBean(ScreenerOriginFilter.class))
            .build();
    assertThat(shownYield(http)).isEqualTo("0.070000000000");

    record("0.080000000000");
    clock.advance(Duration.ofSeconds(31));
    assertThat(shownYield(http)).as("no advance, no reload").isEqualTo("0.070000000000");

    jdbc.sql("UPDATE securities_data.screener_data_generation SET generation = generation + 1")
        .update();
    clock.advance(Duration.ofSeconds(29));
    assertThat(shownYield(http)).as("before 30 seconds").isEqualTo("0.070000000000");
    clock.advance(Duration.ofSeconds(1));
    assertThat(shownYield(http)).as("after 30 seconds").isEqualTo("0.080000000000");

    record("0.090000000000");
    try (Connection holder = DriverManager.getConnection(url, master, masterPassword);
        Statement statement = holder.createStatement()) {
      holder.setAutoCommit(false);
      statement.execute(
          "LOCK TABLE securities_data.screener_data_generation IN ACCESS EXCLUSIVE MODE");
      clock.advance(Duration.ofSeconds(30));

      assertThat(shownYield(http)).isEqualTo("0.080000000000");
      assertThat(output).contains("Screener data generation read failed");
      holder.rollback();
    } catch (SQLException e) {
      throw new AssertionError(e);
    }
  }

  private String shownYield(MockMvc http) throws Exception {
    var response =
        http.perform(
                get(URI.create("/v1/screener/bonds"))
                    .header(ScreenerOriginFilter.HEADER, ORIGIN_SECRET))
            .andReturn()
            .getResponse();
    assertThat(response.getStatus()).isEqualTo(200);
    return JSON.readTree(response.getContentAsString()).at("/items/0/ytm/value").toString();
  }

  private void record(String xirr) {
    jdbc.sql("DELETE FROM securities_data.security_yields").update();
    jdbc.sql(
            """
            INSERT INTO securities_data.security_yields
              (isin, trade_date, exchange_name, calculation_version, settlement_date,
               clean_price, accrued_interest, dirty_price, vwap_price, street_yield_compounding,
               xirr, street_yield, vwap_yield, computed_at)
            VALUES (:isin, :tradeDate, 'BSE', 1, :settlement, 101.2500, -1.50, 99.7500, 100.00,
                    'HALF_YEARLY', CAST(:xirr AS NUMERIC), 0.090000000000, 0.085000000000, now())
            """)
        .param("isin", ISIN)
        .param("tradeDate", asOf().minusDays(1))
        .param("settlement", asOf())
        .param("xirr", xirr)
        .update();
  }
}
