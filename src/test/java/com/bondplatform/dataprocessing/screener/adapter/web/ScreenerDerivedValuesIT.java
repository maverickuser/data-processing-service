package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * Test case I-SCR-18 (LLD sections 20.6, 20.12 and 20.13, decision 0016): the derived values end to
 * end, through the origin filter and the controller, over a copy and per-ISIN reads of seeded
 * PostgreSQL, with a fixed clock. Each condition is seeded on its own bond. The statements each
 * route runs are counted on the application's data source: decision 0016 adds none.
 */
@Import(ScreenerDerivedValuesIT.StatementCountingConfiguration.class)
class ScreenerDerivedValuesIT extends ScreenerHttpTest {

  /**
   * LLD 20.12: the statement time limit and the five per-ISIN reads (the yield record since
   * decision 0020, the guarantees since decision 0024).
   */
  private static final int DETAIL_STATEMENTS = 6;

  /** LLD 20.13: the statement time limit, the market days and the units per day. */
  private static final int VOLUMES_STATEMENTS = 3;

  @Autowired private StatementCounter statements;

  @Test
  void everyRouteAnswersItsDerivedValuesWithoutANewStatement() throws Exception {
    final LocalDate anchor = asOf().minusDays(1);
    final String partial = isin('D', 1);
    final String sibling = isin('D', 2);
    final String interestOnly = isin('D', 3);
    final String isinOnly = isin('D', 4);
    final String thin = isin('D', 5);
    final String stale = isin('D', 6);
    final String negative = isin('D', 7);

    // A SCHEDULE partial redemption due before the as-of date, then two future payments
    security(partial, "PART ISSUER", "8", asOf().plusYears(1), null, null, null);
    originalFaceValue(partial, "1000");
    cashFlow(partial, "SCHEDULE", "Partial Redemption", asOf().minusDays(40), "400", "600");
    cashFlow(partial, "SCHEDULE", "Interest", asOf().plusDays(30), "30", null);
    cashFlow(partial, "SCHEDULE", "Full Redemption", asOf().plusDays(60), "600", null);
    summary(partial, anchor.minusDays(20), "BSE", 10L);
    summary(partial, anchor, "BSE", 5L);
    security(sibling, "PART ISSUER", "8");
    summary(sibling, anchor.minusDays(15), "BSE", 3L);
    // The partial redemption is only in the INTEREST list, so the row alone is PART_REPAYMENT
    security(interestOnly, "INTEREST ISSUER", "8");
    originalFaceValue(interestOnly, "1000");
    cashFlow(interestOnly, "INTEREST", "Partial Redemption", asOf().minusDays(40), "400", "600");
    summary(interestOnly, anchor.minusDays(30), "BSE", 1L);
    security(isinOnly, null, null);
    summary(isinOnly, anchor, "BSE", 2L);
    security(thin, "THIN ISSUER", "8");
    summary(thin, asOf().minusMonths(4), "BSE", 7L);
    security(stale, "STALE ISSUER", "8");
    summary(stale, asOf().minusDays(8), "BSE", 1L);
    // The column has no sign check; a negative new face value makes rule 2 and rule 3 unusable
    security(negative, "NEGATIVE ISSUER", "8");
    originalFaceValue(negative, "1000");
    cashFlow(negative, "SCHEDULE", "Partial Redemption", asOf().minusDays(40), "400", "-5");
    summary(negative, anchor.minusDays(2), "BSE", 1L);

    // The first request loads the copy; every count below is of a route served from it
    JsonNode page = bonds("");
    assertThat(page.get("latestTradeAgeDays").asInt()).isEqualTo(1);
    assertThat(page.get("stale").asBoolean()).isFalse();

    statements.reset();
    bonds("");
    assertThat(statements.count()).as("bonds").isZero();
    JsonNode facets = facets("");
    assertThat(statements.count()).as("facets").isZero();
    assertThat(facets.get("latestTradeAgeDays").asInt()).isEqualTo(1);
    assertThat(facets.get("stale").asBoolean()).isFalse();

    JsonNode detail = detail(partial, 4);
    assertThat(detail.at("/bond/structure").asString()).isEqualTo("PART_REPAYMENT");
    assertFaceValue(detail, "600", "PARTIAL_REDEMPTION", asOf().minusDays(40).toString());
    // 101.2500 × 4 paid; (30 + 600) × 4 received
    assertThat(detail.at("/cashFlows/youPay").decimalValue()).isEqualByComparingTo("405");
    assertThat(detail.at("/cashFlows/youReceive").decimalValue()).isEqualByComparingTo("2520");
    assertThat(detail.at("/cashFlows/youEarn").decimalValue()).isEqualByComparingTo("2115");
    assertThat(detail.at("/cashFlows/youGetBack/comparedWithYouPay").asString()).isEqualTo("MORE");
    assertThat(detail.at("/cashFlows/youGetBack/by").decimalValue()).isEqualByComparingTo("2115");
    assertThat(detail.get("lastTradeAgeDays").asInt()).isEqualTo(1);
    assertThat(detail.get("priceStale").asBoolean()).isFalse();
    assertThat(detail.get("thinlyTraded").asBoolean()).isFalse();

    JsonNode interest = detail(interestOnly, 1);
    assertThat(interest.at("/bond/structure").asString()).isEqualTo("PART_REPAYMENT");
    assertFaceValue(interest, "1000", "ORIGINAL_FACE_VALUE", null);

    assertFaceValue(detail(isinOnly, 1), "1000", "LAST_TRADE", null);
    assertFaceValue(detail(negative, 1), "1000", "LAST_TRADE", null);

    JsonNode thinDetail = detail(thin, 1);
    assertThat(thinDetail.get("thinlyTraded").asBoolean()).isTrue();
    assertThat(thinDetail.get("priceStale").asBoolean()).isTrue();
    JsonNode staleDetail = detail(stale, 1);
    assertThat(staleDetail.get("lastTradeAgeDays").asInt()).isEqualTo(8);
    assertThat(staleDetail.get("priceStale").asBoolean()).isTrue();
    assertThat(staleDetail.get("thinlyTraded").asBoolean()).isFalse();

    // Market days of the 3M window: anchor − 30, − 20, − 15, − 7, − 2 and the anchor; the issuer
    // traded on − 20, − 15 and the anchor, so the days before − 20 are not counted
    JsonNode volumes = volumes(partial, "?scope=ISSUER&period=3M");
    assertThat(volumes.get("statistics").propertyNames())
        .containsExactly(
            "firstTradedDay", "marketDays", "daysTraded", "longestNoTradeDays", "lastTradedDay");
    assertThat(volumes.at("/statistics/firstTradedDay").asString())
        .isEqualTo(anchor.minusDays(20).toString());
    assertThat(volumes.at("/statistics/marketDays").asInt()).isEqualTo(5);
    assertThat(volumes.at("/statistics/daysTraded").asInt()).isEqualTo(3);
    assertThat(volumes.at("/statistics/longestNoTradeDays").asInt()).isEqualTo(2);
    assertThat(volumes.at("/statistics/lastTradedDay").asString()).isEqualTo(anchor.toString());
  }

  /** The details of a bond for a quantity, checking the statements the route ran. */
  private JsonNode detail(String isin, int quantity) throws Exception {
    statements.reset();
    JsonNode body =
        ok(send(get(URI.create("/v1/screener/bonds/" + isin + "?quantity=" + quantity))));
    assertThat(statements.count()).as("details of %s", isin).isEqualTo(DETAIL_STATEMENTS);
    return body;
  }

  /** A volume series of a bond, checking the statements the route ran. */
  private JsonNode volumes(String isin, String query) throws Exception {
    statements.reset();
    JsonNode body = ok(send(get(URI.create("/v1/screener/bonds/" + isin + "/volumes" + query))));
    assertThat(statements.count()).as("volumes of %s", isin).isEqualTo(VOLUMES_STATEMENTS);
    return body;
  }

  private static JsonNode ok(MockHttpServletResponse response) throws Exception {
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    return JSON.readTree(response.getContentAsString());
  }

  private static void assertFaceValue(
      JsonNode detail, String value, String basis, @Nullable String changedOn) {
    JsonNode faceValue = detail.get("outstandingFaceValue");
    assertThat(faceValue.get("value").decimalValue()).isEqualByComparingTo(new BigDecimal(value));
    assertThat(faceValue.get("basis").asString()).isEqualTo(basis);
    if (changedOn == null) {
      assertThat(faceValue.get("changedOn").isNull()).isTrue();
    } else {
      assertThat(faceValue.get("changedOn").asString()).isEqualTo(changedOn);
    }
  }

  private void originalFaceValue(String isin, String value) {
    jdbc.sql(
            """
            UPDATE securities_data.securities
            SET original_face_value = CAST(:value AS NUMERIC)
            WHERE isin = :isin
            """)
        .param("isin", isin)
        .param("value", value)
        .update();
  }

  private void cashFlow(
      String isin,
      String category,
      String eventType,
      LocalDate dueDate,
      String amount,
      @Nullable String newFaceValue) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_cash_flows
              (id, isin, source_category, event_type, due_date, amount_payable, new_face_value,
               source_request_id, source_file, source_location, first_recorded_at)
            VALUES (:id, :isin, :category, :eventType, :dueDate, CAST(:amount AS NUMERIC),
                    CAST(:newFaceValue AS NUMERIC), :request, 'a.json', '$.s', now())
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

  /** Counts the statements prepared or created on connections of the application's data source. */
  static final class StatementCounter {

    private final AtomicInteger statements = new AtomicInteger();

    void reset() {
      statements.set(0);
    }

    int count() {
      return statements.get();
    }

    Connection counting(Connection connection) {
      InvocationHandler handler =
          (Object proxy, Method method, Object @Nullable [] arguments) -> {
            String name = method.getName();
            if (name.equals("prepareStatement")
                || name.equals("prepareCall")
                || name.equals("createStatement")) {
              statements.incrementAndGet();
            }
            try {
              return method.invoke(connection, arguments);
            } catch (InvocationTargetException e) {
              throw e.getCause();
            }
          };
      return (Connection)
          Proxy.newProxyInstance(
              Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, handler);
    }
  }

  /** Puts a statement-counting data source in front of the application's pool. */
  @TestConfiguration(proxyBeanMethods = false)
  static class StatementCountingConfiguration {

    @Bean
    static StatementCounter statementCounter() {
      return new StatementCounter();
    }

    @Bean
    static BeanPostProcessor statementCountingDataSource(StatementCounter counter) {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (!(bean instanceof DataSource pool)) {
            return bean;
          }
          return new DelegatingDataSource(pool) {
            @Override
            public Connection getConnection() throws SQLException {
              return counter.counting(super.getConnection());
            }

            @Override
            public Connection getConnection(String username, String password) throws SQLException {
              return counter.counting(super.getConnection(username, password));
            }
          };
        }
      };
    }
  }
}
