package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.bondyield.adapter.persistence.JdbcBondPriceBases;
import com.bondplatform.dataprocessing.bondyield.adapter.persistence.JdbcBondYieldInputs;
import com.bondplatform.dataprocessing.bondyield.adapter.persistence.JdbcBondYieldStore;
import com.bondplatform.dataprocessing.bondyield.adapter.persistence.JdbcDataGenerationMarker;
import com.bondplatform.dataprocessing.bondyield.application.BondYieldStore;
import com.bondplatform.dataprocessing.bondyield.application.ContainedCalculation;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeBondYields;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeStoredYields;
import com.bondplatform.dataprocessing.bondyield.application.ReviewPriceBases;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.publication.application.YieldMetrics;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import tools.jackson.databind.JsonNode;

/**
 * I-YLD-06 and I-OPS-05 (the recompute function): the recompute run through {@link
 * YieldRecomputeHandler}, logged in as {@code processing_yield_recompute} on one connection, as the
 * Lambda holds it, with real transactions from the {@code @Transactional} of {@code recomputeAll}.
 */
@ExtendWith(OutputCaptureExtension.class)
class YieldRecomputeIT extends PostgresIntegrationTest {

  private static final String ROLE = "processing_yield_recompute";
  private static final List<String> ISINS =
      List.of("INE000000001", "INE000000002", "INE000000003", "INE000000004");

  @Value("${spring.datasource.url}")
  private String databaseUrl;

  @Value("${spring.datasource.username}")
  private String masterUser;

  @Value("${spring.datasource.password}")
  private String masterPassword;

  @Autowired private RecomputeStoredYields configured;

  private SingleConnectionDataSource dataSource;
  private final Metrics noMetrics = (metric, value, dimensions) -> {};

  @BeforeEach
  void seed() {
    jdbc.sql("ALTER ROLE " + ROLE + " PASSWORD 'yield-recompute'").update();
    dataSource = new SingleConnectionDataSource(databaseUrl, ROLE, "yield-recompute", true);
    for (String isin : ISINS) {
      jdbc.sql(
              "INSERT INTO securities_data.securities (isin, allotment_date, redemption_date,"
                  + " created_at, updated_at) VALUES (:isin, DATE '2026-01-15', DATE '2029-01-15',"
                  + " now(), now())")
          .param("isin", isin)
          .update();
      summary(isin, "BSE", "2026-12-17");
      summary(isin, "BSE", "2026-12-18");
      summary(isin, "NSE", "2026-12-18");
      cashFlow(isin, "Interest", "2027-01-15", "5.00");
      cashFlow(isin, "Interest", "2027-07-15", "5.00");
      cashFlow(isin, "Full Redemption", "2029-01-15", "100.00");
    }
  }

  @AfterEach
  void close() {
    dataSource.destroy();
  }

  // I-YLD-06
  @Test
  void fillsEveryBseSummaryAndNoOtherExchangeInBatchesAndAResumeFromNextIsin() {
    StepClock clock = new StepClock(1);
    YieldRecomputeHandler handler = handler(store(null, null), clock, 500, Duration.ofSeconds(5));

    Map<String, Object> first = handler.handleRequest(event(null), new FixedLambdaContext());

    assertThat(first).containsEntry("done", false).containsEntry("isins", 2);
    assertThat(first).containsEntry("nextIsin", "INE000000002").containsEntry("summaries", 4);
    assertThat(yields()).isEqualTo(4);

    YieldRecomputeHandler rest =
        handler(store(null, null), new StepClock(0), 500, Duration.ofMinutes(12));
    Map<String, Object> second =
        rest.handleRequest(event("INE000000002"), new FixedLambdaContext());

    assertThat(second).containsEntry("done", true).containsEntry("isins", 2);
    assertThat(yields()).isEqualTo(8);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM securities_data.security_yields"
                        + " WHERE exchange_name <> 'BSE'")
                .query(Long.class)
                .single())
        .isZero();
  }

  // I-YLD-06
  @Test
  void rerunFromTheStartLeavesIdenticalFigures() {
    YieldRecomputeHandler handler =
        handler(store(null, null), new StepClock(0), 3, Duration.ofMinutes(12));
    handler.handleRequest(event(null), new FixedLambdaContext());
    List<String> before = figures();
    jdbc.sql(
            "UPDATE securities_data.security_yields"
                + " SET computed_at = computed_at - interval '1 day'")
        .update();

    Map<String, Object> rerun = handler.handleRequest(event(null), new FixedLambdaContext());

    assertThat(rerun).containsEntry("done", true).containsEntry("isins", 4);
    assertThat(figures()).isEqualTo(before).hasSize(8);
  }

  // I-YLD-06, failure injection: a lock held by a running publication
  @Test
  void rowLockHeldPastTheTimeoutEndsTheBatchAndTheNextInvocationRecomputesIt() throws Exception {
    YieldRecomputeHandler handler =
        handler(store(null, null), new StepClock(0), 500, Duration.ofMinutes(12));
    Map<String, Object> answer;
    try (Connection publication =
        new DriverManagerDataSource(databaseUrl, masterUser, masterPassword).getConnection()) {
      publication.setAutoCommit(false);
      try (var statement = publication.createStatement()) {
        statement.execute(
            "SELECT isin FROM securities_data.securities WHERE isin = 'INE000000003' FOR UPDATE");
        answer = shortLockWait(handler).handleRequest(event(null), new FixedLambdaContext());
      } finally {
        publication.rollback();
      }
    }

    assertThat(answer).containsEntry("done", false).containsEntry("nextIsin", "INE000000002");
    assertThat(yields()).isEqualTo(4);
    Map<String, Object> next =
        handler.handleRequest(event("INE000000002"), new FixedLambdaContext());
    assertThat(next).containsEntry("done", true);
    assertThat(yields()).isEqualTo(8);
  }

  // I-YLD-06, failure injection: a calculator defect for one ISIN
  @Test
  void calculatorDefectStoresCalculationErrorForThatBondAndTheRunGoesOn() {
    BondYieldCalculator real = new BondYieldCalculator(new DecimalMath(), new YieldSolver());
    BondYieldCalculator calculator =
        org.mockito.Mockito.mock(
            BondYieldCalculator.class,
            invocation -> {
              YieldPrices prices = invocation.getArgument(0);
              if (prices.isin().value().equals("INE000000002")) {
                throw new IllegalStateException("defect");
              }
              return real.calculate(
                  prices, invocation.getArgument(1), PriceBasisDecision.cleanDefault());
            });

    Map<String, Object> answer =
        handler(store(null, null), new StepClock(0), 500, Duration.ofMinutes(12), calculator)
            .handleRequest(event(null), new FixedLambdaContext());

    assertThat(answer).containsEntry("done", true).containsEntry("isins", 4);
    assertThat(
            jdbc.sql(
                    "SELECT isin FROM securities_data.security_yields"
                        + " WHERE xirr_reason = 'CALCULATION_ERROR' ORDER BY trade_date")
                .query(String.class)
                .list())
        .containsExactly("INE000000002", "INE000000002");
    assertThat(yields()).isEqualTo(8);
  }

  // I-YLD-06, failure injection: a database failure on one ISIN
  @Test
  void databaseFailureFailsTheInvocationAndKeepsTheBondsBeforeIt(CapturedOutput output) {
    YieldRecomputeHandler handler =
        handler(store("INE000000003", null), new StepClock(0), 500, Duration.ofMinutes(12));

    assertThatThrownBy(() -> handler.handleRequest(event(null), new FixedLambdaContext()))
        .isInstanceOf(DataIntegrityViolationException.class);

    assertThat(yields()).isEqualTo(4);
    JsonNode logged = JsonLines.log(output, "Yield recompute failed");
    assertThat(logged.path("level").asString()).isEqualTo("WARN");
    assertThat(logged.path("message").asString()).contains("nextIsin=INE000000002");
  }

  // I-YLD-15 (decision 0032): the recompute stores no shown figure 90 days before the final
  // redemption and keeps the figures at 91 days; its answer and metrics count the reason
  @Test
  void recomputeShowsNoFigureWithinNinetyOneDaysOfTheFinalRedemption(CapturedOutput output) {
    // the trade of 2026-12-17 settles on 2026-12-18: 2027-03-18 is 90 days later, 03-19 is 91
    shortBond("INE000000005", "2027-03-18");
    shortBond("INE000000006", "2027-03-19");

    Map<String, Object> answer =
        new YieldRecomputeHandler(configured::run)
            .handleRequest(event("INE000000004"), new FixedLambdaContext());

    assertThat(answer).containsEntry("done", true).containsEntry("isins", 2);
    assertThat(answer.get("outcomes"))
        .isEqualTo(Map.of("AVAILABLE", 1, "TOO_CLOSE_TO_MATURITY", 1));
    Map<String, Object> near = yieldOf("INE000000005");
    Map<String, Object> far = yieldOf("INE000000006");
    assertThat(near).containsEntry("calculation_version", 6);
    for (String figure : List.of("xirr", "street_yield")) {
      assertThat(near.get(figure)).as(figure).isNotNull();
      assertThat(near).containsEntry(figure + "_reason", "TOO_CLOSE_TO_MATURITY");
      assertThat(far.get(figure)).as(figure).isNotNull();
      assertThat(far.get(figure + "_reason")).as(figure).isNull();
    }
    assertThat(JsonLines.metric(output, "YieldComputation"))
        .anySatisfy(
            line -> {
              assertThat(line.path("Trigger").asString()).isEqualTo("recompute");
              assertThat(line.path("Outcome").asString()).isEqualTo("TOO_CLOSE_TO_MATURITY");
            });
    assertThat(JsonLines.log(output, "Yield recompute batch").path("message").asString())
        .contains("tooCloseToMaturity=1");
  }

  /** A bond whose one coupon and redemption fall on {@code last}, traded once on 2026-12-17. */
  private void shortBond(String isin, String last) {
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, allotment_date, redemption_date,"
                + " created_at, updated_at) VALUES (:isin, DATE '2026-03-18', :last::date, now(),"
                + " now())")
        .param("isin", isin)
        .param("last", last)
        .update();
    summary(isin, "BSE", "2026-12-17");
    cashFlow(isin, "Interest", last, "5.00");
    cashFlow(isin, "Full Redemption", last, "100.00");
  }

  private Map<String, Object> yieldOf(String isin) {
    return jdbc.sql("SELECT * FROM securities_data.security_yields WHERE isin = :isin")
        .param("isin", isin)
        .query()
        .singleRow();
  }

  // I-OPS-05
  @Test
  void theFixtureEventAnswersAndEmitsTheBatchLineAndBothMetrics(CapturedOutput output) {
    Map<String, Object> answer =
        new YieldRecomputeHandler(configured::run)
            .handleRequest(event(null), new FixedLambdaContext());

    assertThat(answer.keySet())
        .containsExactly("done", "nextIsin", "isins", "summaries", "outcomes");
    assertThat(answer).containsEntry("done", true).containsEntry("summaries", 8);
    JsonNode line = JsonLines.log(output, "Yield recompute batch");
    assertThat(line.path("level").asString()).isEqualTo("INFO");
    assertThat(line.path("message").asString())
        .contains("isins=4", "summaries=8", "done=true", "nextIsin=INE000000004")
        .contains("basisClean=4", "sourceDefault=4", "basisNew=4", "basisChanged=0")
        .doesNotContain("98.50");
    assertThat(JsonLines.metric(output, "YieldPriceBasis"))
        .anySatisfy(metric -> assertThat(metric.path("Trigger").asString()).isEqualTo("recompute"));
    assertThat(JsonLines.metric(output, "YieldComputation")).isNotEmpty();
    assertThat(JsonLines.metric(output, "YieldComputation").get(0).toString())
        .contains("Trigger", "recompute");
    assertThat(JsonLines.metric(output, "YieldComputationDuration")).isNotEmpty();
  }

  // I-YLD-13, AC-7: the recompute run makes every record the current version with a basis and
  // source
  @Test
  void recomputeRunDecidesEveryBondAndWritesCurrentVersionRecordsIdenticallyOnARerun() {
    for (String date : List.of("2026-12-17", "2026-12-18")) {
      jdbc.sql(
              "INSERT INTO securities_data.security_reported_trade_summaries (isin, trade_date,"
                  + " exchange_name, weighted_average_price, face_value, source_request_id,"
                  + " source_file, source_location, created_at, updated_at) VALUES"
                  + " ('INE000000001', :date::date, 'BSE', 93.90, 100, gen_random_uuid(),"
                  + " 'i.csv', '2', now(), now())")
          .param("date", date)
          .update();
    }
    YieldRecomputeHandler handler =
        handler(store(null, null), new StepClock(0), 500, Duration.ofMinutes(12));

    handler.handleRequest(event(null), new FixedLambdaContext());
    List<String> first = versioned();
    handler.handleRequest(event(null), new FixedLambdaContext());

    assertThat(first)
        .hasSize(8)
        .allSatisfy(row -> assertThat(row).startsWith("6 ").doesNotContain("null"));
    assertThat(first)
        .filteredOn(row -> row.contains("INE000000001"))
        .allSatisfy(row -> assertThat(row).endsWith("DIRTY SOURCE"));
    assertThat(versioned()).isEqualTo(first);
    assertThat(
            jdbc.sql(
                    "SELECT isin || ' ' || price_basis || ' ' || price_basis_source FROM"
                        + " securities_data.security_price_bases ORDER BY isin")
                .query(String.class)
                .list())
        .hasSize(4)
        .startsWith("INE000000001 DIRTY SOURCE");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM securities_data.security_reported_trade_summaries"
                        + " WHERE updated_at > created_at")
                .query(Long.class)
                .single())
        .as("the role reads the reported trades and never writes them")
        .isZero();
  }

  // I-YLD-16, AC-5
  @Test
  void anInvocationThatRecomputesAddsExactlyOneAndOnePastTheLastIsinAddsNothing() {
    YieldRecomputeHandler handler =
        handler(store(null, null), new StepClock(0), 500, Duration.ofMinutes(12));

    handler.handleRequest(event(null), new FixedLambdaContext());
    assertThat(generation()).isEqualTo(1);
    handler.handleRequest(event("INE000000004"), new FixedLambdaContext());

    assertThat(generation()).isEqualTo(1);
  }

  // I-YLD-16, failure injection: the counter row is missing
  @Test
  void missingCounterRowFailsTheInvocationAndKeepsTheBatch(CapturedOutput output) {
    jdbc.sql("DELETE FROM securities_data.screener_data_generation").update();
    YieldRecomputeHandler handler =
        handler(store(null, null), new StepClock(0), 500, Duration.ofMinutes(12));

    assertThatThrownBy(() -> handler.handleRequest(event(null), new FixedLambdaContext()))
        .isInstanceOf(EmptyResultDataAccessException.class);

    assertThat(yields()).isEqualTo(8);
    JsonNode logged = JsonLines.log(output, "Screener data generation not advanced");
    assertThat(logged.path("level").asString()).isEqualTo("WARN");
    assertThat(logged.path("message").asString()).contains("afterIsin=null");
  }

  private long generation() {
    return jdbc.sql("SELECT generation FROM securities_data.screener_data_generation")
        .query(Long.class)
        .single();
  }

  private List<String> versioned() {
    return jdbc.sql(
            "SELECT calculation_version || ' ' || isin || ' ' || trade_date || ' '"
                + " || coalesce(xirr::text, xirr_reason) || ' ' || coalesce(price_basis, 'null')"
                + " || ' ' || coalesce(price_basis_source, 'null')"
                + " FROM securities_data.security_yields ORDER BY isin, trade_date")
        .query(String.class)
        .list();
  }

  /** A handler whose store waits at most 300 ms for a row lock instead of 30 s. */
  private YieldRecomputeHandler shortLockWait(YieldRecomputeHandler unused) {
    return handler(
        store(null, Duration.ofMillis(300)), new StepClock(0), 500, Duration.ofMinutes(12));
  }

  private BondYieldStore store(@Nullable String failOnIsin, @Nullable Duration lockWait) {
    JdbcBondYieldStore real = new JdbcBondYieldStore(new NamedParameterJdbcTemplate(dataSource));
    return new BondYieldStore() {
      @Override
      public void upsert(Collection<BondYieldRecord> records, Instant computedAt) {
        if (failOnIsin != null
            && records.stream().anyMatch(r -> r.isin().value().equals(failOnIsin))) {
          throw new DataIntegrityViolationException("injected");
        }
        real.upsert(records, computedAt);
      }

      @Override
      public boolean lockSecurity(Isin isin) {
        return real.lockSecurity(isin);
      }

      @Override
      public void limitLockWait(Duration timeout) {
        real.limitLockWait(lockWait == null ? timeout : lockWait);
      }
    };
  }

  private YieldRecomputeHandler handler(
      BondYieldStore store, Clock clock, int batchSize, Duration budget) {
    return handler(
        store,
        clock,
        batchSize,
        budget,
        new BondYieldCalculator(new DecimalMath(), new YieldSolver()));
  }

  private YieldRecomputeHandler handler(
      BondYieldStore store,
      Clock clock,
      int batchSize,
      Duration budget,
      BondYieldCalculator calculator) {
    JdbcBondYieldInputs inputs =
        new JdbcBondYieldInputs(new NamedParameterJdbcTemplate(dataSource));
    RecomputeBondYields target =
        new RecomputeBondYields(
            inputs,
            store,
            new ContainedCalculation(calculator),
            new ReviewPriceBases(
                inputs,
                new JdbcBondPriceBases(new NamedParameterJdbcTemplate(dataSource)),
                store,
                new ContainedCalculation(calculator),
                new PriceBasisDecider(calculator)),
            clock);
    ProxyFactory proxy = new ProxyFactory(target);
    proxy.setProxyTargetClass(true);
    proxy.addAdvice(
        new TransactionInterceptor(
            new DataSourceTransactionManager(dataSource),
            new AnnotationTransactionAttributeSource()));
    RecomputeStoredYields run =
        new RecomputeStoredYields(
            inputs,
            (RecomputeBondYields) proxy.getProxy(),
            new JdbcDataGenerationMarker(new NamedParameterJdbcTemplate(dataSource)),
            new YieldMetrics(noMetrics),
            clock,
            batchSize,
            budget);
    return new YieldRecomputeHandler(run::run);
  }

  private static Map<String, Object> event(@Nullable String afterIsin) {
    Map<String, Object> inner = new java.util.HashMap<>();
    inner.put("afterIsin", afterIsin);
    return Map.of("recomputeYields", inner);
  }

  private long yields() {
    return jdbc.sql("SELECT count(*) FROM securities_data.security_yields")
        .query(Long.class)
        .single();
  }

  private List<String> figures() {
    return new ArrayList<>(
        jdbc.sql(
                "SELECT isin || trade_date || coalesce(xirr::text, xirr_reason)"
                    + " || coalesce(street_yield::text, '')"
                    + " FROM securities_data.security_yields ORDER BY isin, trade_date")
            .query(String.class)
            .list());
  }

  private void summary(String isin, String exchange, String date) {
    jdbc.sql(
            "INSERT INTO securities_data.security_daily_market_summaries (isin, trade_date,"
                + " exchange_name, close_price, face_value, source_request_id, source_file,"
                + " source_location, created_at, updated_at) VALUES (:isin, :date::date,"
                + " :exchange, 98.50, 100, :request, 'BSE.csv', '2', now(), now())")
        .param("isin", isin)
        .param("date", date)
        .param("exchange", exchange)
        .param("request", UUID.randomUUID())
        .update();
  }

  private void cashFlow(String isin, String type, String due, String amount) {
    jdbc.sql(
            "INSERT INTO securities_data.security_cash_flows (id, isin, event_type, due_date,"
                + " amount_payable, source_request_id, source_file, source_location,"
                + " first_recorded_at, source_category) VALUES (gen_random_uuid(), :isin, :type,"
                + " :due::date, :amount::numeric, :request, 'f.json', '$', now(), 'SCHEDULE')")
        .param("isin", isin)
        .param("type", type)
        .param("due", due)
        .param("amount", amount)
        .param("request", UUID.randomUUID())
        .update();
  }

  /** A clock that moves forward a fixed number of seconds at each reading. */
  private static final class StepClock extends Clock {
    private Instant now = Instant.parse("2026-12-21T10:00:00Z");
    private final int stepSeconds;

    StepClock(int stepSeconds) {
      this.stepSeconds = stepSeconds;
    }

    @Override
    public Instant instant() {
      Instant current = now;
      now = now.plusSeconds(stepSeconds);
      return current;
    }

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }
}
