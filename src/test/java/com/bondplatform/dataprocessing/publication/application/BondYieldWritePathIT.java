package com.bondplatform.dataprocessing.publication.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.admission.SubmissionEvents;
import com.bondplatform.dataprocessing.admission.application.AdmitSubmission;
import com.bondplatform.dataprocessing.bondyield.application.BondYieldInputs;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeProgress;
import com.bondplatform.dataprocessing.bondyield.application.RecomputeStoredYields;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.job.application.JobRunRepository;
import com.bondplatform.dataprocessing.job.domain.ClaimedJob;
import com.bondplatform.dataprocessing.job.domain.JobOutcome;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.publication.domain.CashFlow;
import com.bondplatform.dataprocessing.publication.domain.DailyMarketSummary;
import com.bondplatform.dataprocessing.publication.domain.JsonFileCounts;
import com.bondplatform.dataprocessing.publication.domain.SecurityCollections;
import com.bondplatform.dataprocessing.publication.domain.SecurityDetails;
import com.bondplatform.dataprocessing.publication.domain.SecurityEntry;
import com.bondplatform.dataprocessing.publication.domain.SecurityScalars;
import com.bondplatform.dataprocessing.publication.domain.SecurityValue;
import com.bondplatform.dataprocessing.publication.domain.SourceReference;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.shared.domain.Percent;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The yield write path inside both publication transactions, against PostgreSQL (I-YLD-01 to
 * I-YLD-05; LLD sections 8.1, 13.7 and 24.7). The bond is a half-yearly 10% bond allotted 15 Jul
 * 2026 and redeemed 15 Jan 2028, so a summary of 5 Oct 2026 at par has a yield once its cash flows
 * are stored.
 */
@ExtendWith(OutputCaptureExtension.class)
class BondYieldWritePathIT extends PostgresIntegrationTest {

  private static final String ALPHA = "INE001A07AB1";
  private static final String BETA = "INE002B08CD2";
  private static final String DAY1 = "2026-10-05";
  private static final String DAY2 = "2026-10-06";
  private static final JsonFileCounts FILES = new JsonFileCounts(1, 1, 0, 0);

  @Autowired private AdmitSubmission admitSubmission;
  @Autowired private JobRunRepository jobRuns;
  @Autowired private TransactionOperations transactions;
  @Autowired private PublishDailyMarketSummaries bhavcopy;
  @Autowired private PublishSecurityDetails nsdl;
  @Autowired private SummaryYieldRecorder recorder;
  @Autowired private SecurityYieldRecomputer recomputer;
  @Autowired private RecomputeStoredYields recomputeStored;
  @Autowired private BondYieldInputs yieldInputs;
  @Autowired private PriceBasisDecider decider;
  @Autowired private YieldMetrics yieldMetrics;

  @AfterEach
  void removeTheInjectedFailure() {
    jdbc.sql("DROP TRIGGER IF EXISTS fail_yield_write ON securities_data.security_yields").update();
    jdbc.sql("DROP FUNCTION IF EXISTS securities_data.fail_yield_write()").update();
  }

  // I-YLD-01: one record per accepted BSE summary, written in the publication's transaction
  @Test
  void bhavcopyWritesOneRecordPerBseSummaryWithEveryColumn() {
    ClaimedJob nsdlJob = startNsdl("run_n1");
    nsdl.publish(nsdlJob, nsdlDetails(nsdlJob, ALPHA, true), FILES, JobStatus.COMPLETED, 0);
    ClaimedJob job = startBhavcopy("run_b1", DAY1);

    PublishedSummaries published =
        bhavcopy.publish(
            job,
            List.of(
                summary(job, ALPHA, DAY1, "BSE", "100.00"),
                summary(job, ALPHA, DAY1, "NSE", "100.00"),
                summary(job, BETA, DAY1, "BSE", "99.00")),
            List.of(),
            outcome());

    assertThat(published.yields().counts().byOutcome())
        .containsExactly(Map.entry("AVAILABLE", 1), Map.entry("NO_CASH_FLOWS", 1));
    assertThat(yieldCount()).isEqualTo(2);
    Map<String, Object> alpha = yieldRow(ALPHA, DAY1);
    assertThat(alpha.get("xirr")).isNotNull();
    assertThat(alpha.get("xirr_reason")).isNull();
    assertThat(alpha.get("street_yield")).isNotNull();
    assertThat(alpha.get("vwap_yield")).isNotNull();
    assertThat(alpha.get("street_yield_compounding")).isEqualTo("HALF_YEARLY");
    assertThat(String.valueOf(alpha.get("settlement_date"))).isEqualTo("2026-10-06");
    assertThat(alpha.get("calculation_version")).isEqualTo(8);
    assertThat(alpha.get("price_basis")).isEqualTo("CLEAN");
    assertThat(alpha.get("price_basis_source")).isEqualTo("DEFAULT");
    assertThat((BigDecimal) alpha.get("clean_price")).isEqualByComparingTo("100.00");
    assertThat(alpha.get("accrued_interest")).isNotNull();
    assertThat(alpha.get("dirty_price")).isNotNull();
    assertThat(alpha.get("computed_at")).isNotNull();
    assertThat(yieldRow(BETA, DAY1)).containsEntry("xirr_reason", "NO_CASH_FLOWS");
    assertThat(jobStatus(job)).isEqualTo("COMPLETED");
  }

  // I-YLD-18 (decision 0035): a close above what is left to be paid stores no shown yield
  @Test
  void negativeYieldsAreStoredAsOutOfRange() {
    ClaimedJob nsdlJob = startNsdl("run_n1");
    nsdl.publish(nsdlJob, nsdlDetails(nsdlJob, ALPHA, true), FILES, JobStatus.COMPLETED, 0);
    ClaimedJob job = startBhavcopy("run_b1", DAY1);

    PublishedSummaries published =
        bhavcopy.publish(
            job, List.of(summary(job, ALPHA, DAY1, "BSE", "115.00")), List.of(), outcome());

    assertThat(published.yields().counts().byOutcome())
        .containsExactly(Map.entry("OUT_OF_RANGE", 1));
    Map<String, Object> alpha = yieldRow(ALPHA, DAY1);
    assertThat(alpha.get("calculation_version")).isEqualTo(8);
    for (String figure : List.of("xirr", "street_yield")) {
      assertThat((BigDecimal) alpha.get(figure))
          .as(figure)
          .isNegative()
          .isGreaterThan(new BigDecimal("-0.05"));
      assertThat(alpha.get(figure + "_reason")).as(figure).isEqualTo("OUT_OF_RANGE");
    }
    // the volume-weighted price is 100, so its own yield is positive and stays shown
    assertThat((BigDecimal) alpha.get("vwap_yield")).isPositive();
    assertThat(alpha.get("vwap_yield_reason")).isNull();
  }

  // I-YLD-32 (decision 0041): DAY1 settles on 2026-10-06, 120 days before the redemption, with 67
  // of the year's 100 accrued. At 1,030 the CLEAN reading is about 1% and the DIRTY one about 22%.
  private static final String UNPROVEN = "INE009I07PQ9";

  @Test
  void yieldsWhoseTwoPriceReadingsDisagreeAreStoredButNotShown(CapturedOutput output) {
    publishNsdl(
        "run_u",
        UNPROVEN,
        "2025-02-03",
        "2027-02-03",
        "10",
        List.of(
            new String[] {"Interest", "2026-02-03", "100.00"},
            new String[] {"Interest", "2027-02-03", "100.00"},
            new String[] {"Full Redemption", "2027-02-03", "1000.00"}));
    ClaimedJob job = startBhavcopy("run_unproven", DAY1);

    PublishedSummaries published =
        bhavcopy.publish(
            job, List.of(faced(job, UNPROVEN, DAY1, "1030.00", "1000.00")), List.of(), outcome());
    yieldMetrics.record(YieldMetrics.Trigger.BHAVCOPY, published.yields());

    Map<String, Object> row = yieldRow(UNPROVEN, DAY1);
    assertThat(row).containsEntry("price_basis", "CLEAN");
    assertThat(row).containsEntry("price_basis_source", "DEFAULT");
    for (String figure : List.of("xirr", "street_yield", "vwap_yield")) {
      // the volume-weighted price is 100, far above the coupon on both readings
      if (!figure.equals("vwap_yield")) {
        assertThat(row.get(figure + "_reason")).as(figure).isEqualTo("PRICE_BASIS_UNKNOWN");
        assertThat((BigDecimal) row.get(figure))
            .as(figure)
            .isPositive()
            .isLessThan(new BigDecimal("0.07"));
      }
    }
    assertThat(published.yields().counts().byOutcome())
        .containsExactly(Map.entry("PRICE_BASIS_UNKNOWN", 1));
    assertThat(output.getOut())
        .contains("priceBasisUnknown=1")
        .contains("\"Outcome\":\"PRICE_BASIS_UNKNOWN\"");
  }

  // I-YLD-02: bhavcopy; a failure after the records are written rolls everything back
  @Test
  void failureAfterTheRecordsRollsBackSummariesAndRecordsAndTheRetryWritesThemOnce() {
    ClaimedJob job = startBhavcopy("run_b1", DAY1);
    ClaimedJob notRunning = new ClaimedJob(job.job(), UUID.randomUUID(), job.attemptNumber());
    List<DailyMarketSummary> accepted = List.of(summary(job, BETA, DAY1, "BSE", "99.00"));

    assertThatThrownBy(() -> bhavcopy.publish(notRunning, accepted, List.of(), outcome()))
        .isInstanceOf(IllegalStateException.class);

    assertThat(summaryCount()).isZero();
    assertThat(yieldCount()).isZero();

    bhavcopy.publish(job, accepted, List.of(), outcome());

    assertThat(summaryCount()).isOne();
    assertThat(yieldCount()).isOne();
  }

  // I-YLD-02: a failing store fails the bhavcopy job's publication and leaves nothing
  @Test
  void failingYieldStoreFailsTheBhavcopyPublication() {
    failEveryYieldWrite();
    ClaimedJob job = startBhavcopy("run_b1", DAY1);

    assertThatThrownBy(
            () ->
                bhavcopy.publish(
                    job, List.of(summary(job, BETA, DAY1, "BSE", "99.00")), List.of(), outcome()))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);

    assertThat(summaryCount()).isZero();
    assertThat(securityCount()).isZero();
    assertThat(jobStatus(job)).isEqualTo("PROCESSING");
  }

  // I-YLD-02: NSDL; a failure after the recompute rolls back the cash flows and the records
  @Test
  void failureAfterTheNsdlRecomputeRollsBackTheCashFlowsAndTheOldRecordsStay() {
    publishBhavcopy("run_b1", DAY1, ALPHA, "100.00");
    assertThat(yieldRow(ALPHA, DAY1)).containsEntry("xirr_reason", "NO_CASH_FLOWS");
    ClaimedJob job = startNsdl("run_n1");
    ClaimedJob notRunning = new ClaimedJob(job.job(), UUID.randomUUID(), job.attemptNumber());

    assertThatThrownBy(
            () ->
                nsdl.publish(
                    notRunning, nsdlDetails(job, ALPHA, true), FILES, JobStatus.COMPLETED, 0))
        .isInstanceOf(IllegalStateException.class);

    assertThat(cashFlowCount()).isZero();
    assertThat(yieldRow(ALPHA, DAY1)).containsEntry("xirr_reason", "NO_CASH_FLOWS");

    nsdl.publish(job, nsdlDetails(job, ALPHA, true), FILES, JobStatus.COMPLETED, 0);

    assertThat(cashFlowCount()).isEqualTo(4);
    assertThat(yieldRow(ALPHA, DAY1).get("xirr_reason")).isNull();
  }

  // I-YLD-02: a failing store fails the NSDL job's publication too
  @Test
  void failingYieldStoreFailsTheNsdlPublicationAndKeepsTheCashFlowsOut() {
    publishBhavcopy("run_b1", DAY1, ALPHA, "100.00");
    failEveryYieldWrite();
    ClaimedJob job = startNsdl("run_n1");

    assertThatThrownBy(
            () -> nsdl.publish(job, nsdlDetails(job, ALPHA, true), FILES, JobStatus.COMPLETED, 0))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);

    assertThat(cashFlowCount()).isZero();
    assertThat(jobStatus(job)).isEqualTo("PROCESSING");
  }

  // I-YLD-03: appending cash flows recomputes the window in the same transaction
  @Test
  void nsdlPublishRecomputesTheWindowAndLeavesAnOlderSummaryAndAnIdenticalRequestAlone() {
    publishBhavcopy("run_b0", "2025-06-02", ALPHA, "100.00");
    publishBhavcopy("run_b1", DAY1, ALPHA, "100.00");
    Map<String, Object> outside = yieldRow(ALPHA, "2025-06-02");
    ClaimedJob job = startNsdl("run_n1");

    PublishedDetails first =
        nsdl.publish(job, nsdlDetails(job, ALPHA, true), FILES, JobStatus.COMPLETED, 0);

    assertThat(first.yields().counts().count("AVAILABLE")).isOne();
    assertThat(yieldRow(ALPHA, DAY1).get("xirr_reason")).isNull();
    assertThat(yieldRow(ALPHA, DAY1).get("xirr")).isNotNull();
    assertThat(yieldRow(ALPHA, "2025-06-02")).isEqualTo(outside);
    Map<String, Object> computed = yieldRow(ALPHA, DAY1);

    ClaimedJob again = startNsdl("run_n2");
    PublishedDetails second =
        nsdl.publish(again, nsdlDetails(again, ALPHA, true), FILES, JobStatus.COMPLETED, 0);

    assertThat(second.yields())
        .isEqualTo(com.bondplatform.dataprocessing.publication.domain.YieldWrite.NONE);
    assertThat(yieldRow(ALPHA, DAY1)).isEqualTo(computed);
  }

  // U-YLD-74: a publication that changes only a term field or couponType recomputes the bond, and
  // reading the terms changes no stored cash flow
  @Test
  void nsdlPublicationChangingOnlyTermsOrCouponTypeRecomputesTheBond() {
    publishBhavcopy("run_b1", DAY1, ALPHA, "100.00");
    ClaimedJob job = startNsdl("run_n1");
    nsdl.publish(job, nsdlDetails(job, ALPHA, true), FILES, JobStatus.COMPLETED, 0);
    long flows = cashFlowCount();

    int run = 2;
    for (String name : List.of("couponBasis", "couponType")) {
      ClaimedJob next = startNsdl("run_n" + run++);
      SourceReference source =
          new SourceReference(next.job().id(), ALPHA + "_coupon-details.json", "$.coupensVo");
      SecurityDetails termOnly =
          new SecurityDetails(
              Isin.of(ALPHA),
              new SecurityScalars(
                  Map.of(
                      name,
                      new SecurityScalars.Field(new SecurityValue.Text("Fixed Interest"), source))),
              new SecurityCollections(List.of(), List.of(), List.of(), List.of()));

      PublishedDetails published = nsdl.publish(next, termOnly, FILES, JobStatus.COMPLETED, 0);

      assertThat(published.yields().counts().count("AVAILABLE")).as(name).isOne();
    }
    assertThat(cashFlowCount()).isEqualTo(flows);
  }

  // I-YLD-05: reprocessing rewrites identical figures; an older file changes only its own date
  @Test
  void reprocessingAndALateOlderFileWriteIdenticalFiguresAndOnlyTheirOwnDate() {
    ClaimedJob nsdlJob = startNsdl("run_n1");
    nsdl.publish(nsdlJob, nsdlDetails(nsdlJob, ALPHA, true), FILES, JobStatus.COMPLETED, 0);
    publishBhavcopy("run_b2", DAY2, ALPHA, "101.00");
    Map<String, Object> day2 = yieldRow(ALPHA, DAY2);

    publishBhavcopy("run_b1", DAY1, ALPHA, "100.00");

    assertThat(yieldRow(ALPHA, DAY2)).isEqualTo(day2);
    Map<String, Object> day1 = yieldRow(ALPHA, DAY1);
    publishBhavcopy("run_b3", DAY1, ALPHA, "100.00");
    Map<String, Object> rerun = new LinkedHashMap<>(yieldRow(ALPHA, DAY1));
    Map<String, Object> before = new LinkedHashMap<>(day1);
    Object rewritten = rerun.remove("computed_at");
    before.remove("computed_at");
    assertThat(rewritten).isNotNull();
    assertThat(rerun).isEqualTo(before);
    assertThat(yieldCount()).isEqualTo(2);
  }

  // I-YLD-04: an NSDL transaction holding the row makes the bhavcopy wait, then compute from it
  @Test
  void bhavcopyWaitsForAnNsdlTransactionHoldingTheRowAndThenComputesFromItsCashFlows()
      throws Exception {
    publishBhavcopy("run_b1", DAY1, ALPHA, "100.00");
    ClaimedJob nsdlJob = startNsdl("run_n1");
    ClaimedJob bhavcopyJob = startBhavcopy("run_b2", DAY2);
    CountDownLatch holding = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);

    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      final Future<?> holder =
          pool.submit(
              () ->
                  transactions.executeWithoutResult(
                      status -> {
                        nsdl.publish(
                            nsdlJob,
                            nsdlDetails(nsdlJob, ALPHA, true),
                            FILES,
                            JobStatus.COMPLETED,
                            0);
                        holding.countDown();
                        await(release);
                      }));
      assertThat(holding.await(30, TimeUnit.SECONDS)).isTrue();
      Future<PublishedSummaries> waiting =
          pool.submit(
              () ->
                  bhavcopy.publish(
                      bhavcopyJob,
                      List.of(summary(bhavcopyJob, ALPHA, DAY2, "BSE", "100.00")),
                      List.of(),
                      outcome()));
      awaitLockWait();
      assertThat(waiting.isDone()).isFalse();
      release.countDown();
      holder.get(30, TimeUnit.SECONDS);
      waiting.get(30, TimeUnit.SECONDS);
    }

    assertThat(yieldRow(ALPHA, DAY2).get("xirr_reason")).isNull();
    assertThat(yieldRow(ALPHA, DAY1).get("xirr_reason")).isNull();
  }

  // I-YLD-04: the other order; the NSDL recompute waits and then includes the new summary
  @Test
  void nsdlWaitsForABhavcopyTransactionHoldingTheRowAndThenRecomputesItsSummary() throws Exception {
    publishBhavcopy("run_b1", DAY1, ALPHA, "100.00");
    ClaimedJob bhavcopyJob = startBhavcopy("run_b2", DAY2);
    ClaimedJob nsdlJob = startNsdl("run_n1");
    CountDownLatch holding = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);

    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      final Future<?> holder =
          pool.submit(
              () ->
                  transactions.executeWithoutResult(
                      status -> {
                        bhavcopy.publish(
                            bhavcopyJob,
                            List.of(summary(bhavcopyJob, ALPHA, DAY2, "BSE", "100.00")),
                            List.of(),
                            outcome());
                        holding.countDown();
                        await(release);
                      }));
      assertThat(holding.await(30, TimeUnit.SECONDS)).isTrue();
      Future<PublishedDetails> waiting =
          pool.submit(
              () ->
                  nsdl.publish(
                      nsdlJob, nsdlDetails(nsdlJob, ALPHA, true), FILES, JobStatus.COMPLETED, 0));
      awaitLockWait();
      assertThat(waiting.isDone()).isFalse();
      release.countDown();
      holder.get(30, TimeUnit.SECONDS);
      waiting.get(30, TimeUnit.SECONDS);
    }

    assertThat(yieldRow(ALPHA, DAY2).get("xirr_reason")).isNull();
    assertThat(yieldRow(ALPHA, DAY1).get("xirr_reason")).isNull();
  }

  // I-YLD-04: two bhavcopies of different trade dates over the same ISINs never deadlock
  @Test
  void twoBhavcopiesOfDifferentDatesOverTheSameIsinsBothComplete() throws Exception {
    ClaimedJob first = startBhavcopy("run_b1", DAY1);
    ClaimedJob second = startBhavcopy("run_b2", DAY2);

    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      List<Future<PublishedSummaries>> results = new ArrayList<>();
      results.add(
          pool.submit(
              () ->
                  bhavcopy.publish(
                      first,
                      List.of(
                          summary(first, BETA, DAY1, "BSE", "99.00"),
                          summary(first, ALPHA, DAY1, "BSE", "100.00")),
                      List.of(),
                      outcome())));
      results.add(
          pool.submit(
              () ->
                  bhavcopy.publish(
                      second,
                      List.of(
                          summary(second, ALPHA, DAY2, "BSE", "100.00"),
                          summary(second, BETA, DAY2, "BSE", "99.00")),
                      List.of(),
                      outcome())));
      for (Future<PublishedSummaries> result : results) {
        result.get(60, TimeUnit.SECONDS);
      }
    }

    assertThat(yieldCount()).isEqualTo(4);
  }

  // I-YLD-02 (R3 of the D-2b review): the wired use cases run only inside a transaction
  @Test
  void theWiredYieldPortsRefuseToRunOutsideATransactionAndJoinOneInside() {
    Instant now = Instant.parse("2026-10-07T00:00:00Z");

    assertThatThrownBy(() -> recorder.recordFor(List.of(), now))
        .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    assertThatThrownBy(() -> recomputer.recomputeFor(Isin.of(ALPHA), now))
        .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);

    com.bondplatform.dataprocessing.publication.domain.YieldCounts joined =
        Objects.requireNonNull(transactions.execute(status -> recorder.recordFor(List.of(), now)));
    com.bondplatform.dataprocessing.publication.domain.YieldCounts recomputed =
        Objects.requireNonNull(
            transactions.execute(status -> recomputer.recomputeFor(Isin.of(ALPHA), now)));
    assertThat(joined.total()).isZero();
    assertThat(recomputed.total()).isZero();
  }

  // I-YLD-14 (decision 0031, calculation version 3): promotion, scaling and low total on the write
  // path, counted on the log lines and never stored
  private static final String PROMOTED = "INE003C07EF3";
  private static final String SCALED = "INE004D07GH4";
  private static final String LOW = "INE005E07IJ5";
  private static final String OUTSIDE = "INE006F07KL6";

  @Test
  void versionThreeRulesComputeAndAreCountedOnTheYieldLines(CapturedOutput output) {
    String[] quarters = {"2026-11-15", "2027-02-15", "2027-05-15", "2027-08-15", "2027-11-15"};
    List<String[]> partials = new ArrayList<>();
    List<String[]> outside = new ArrayList<>();
    for (int i = 0; i < quarters.length; i++) {
      partials.add(new String[] {"Interest", quarters[i], "10.00"});
      partials.add(new String[] {"Partial Redemption", quarters[i], "200.00"});
      outside.add(new String[] {"Interest", quarters[i], "10.00"});
      outside.add(new String[] {"Partial Redemption", quarters[i], i == 4 ? "199.90" : "200.00"});
    }
    publishNsdl("run_p", PROMOTED, "2026-08-15", "2027-11-15", null, partials);
    publishNsdl("run_x", OUTSIDE, "2026-08-15", "2027-11-15", null, outside);
    publishNsdl(
        "run_k",
        SCALED,
        "2026-05-15",
        "2027-05-15",
        "10",
        List.of(
            new String[] {"Interest", "2026-08-15", "2500.00"},
            new String[] {"Interest", "2026-11-15", "2500.00"},
            new String[] {"Interest", "2027-02-15", "2500.00"},
            new String[] {"Interest", "2027-05-15", "2500.00"},
            new String[] {"Full Redemption", "2027-05-15", "100000.00"}));
    publishNsdl(
        "run_l",
        LOW,
        "2026-08-15",
        "2026-11-15",
        null,
        List.of(
            new String[] {"Interest", "2026-11-15", "25.00"},
            new String[] {"Full Redemption", "2026-11-15", "8.74"}));
    long storedFlows = cashFlowCount();
    ClaimedJob job = startBhavcopy("run_v3", DAY1);
    PublishedSummaries published =
        bhavcopy.publish(
            job,
            List.of(
                faced(job, PROMOTED, DAY1, "990.00", "1000.00"),
                faced(job, SCALED, DAY1, "1000.00", "1000.00"),
                faced(job, LOW, DAY1, "1000.00", "1000.00"),
                faced(job, OUTSIDE, DAY1, "990.00", "1000.00")),
            List.of(),
            outcome());

    YieldCounts counts = published.yields().counts();
    assertThat(counts.byOutcome())
        .containsExactly(
            Map.entry("AVAILABLE", 2),
            Map.entry("INCONSISTENT_SCHEDULE", 1),
            Map.entry("MISSING_FUTURE_AMOUNTS", 1));
    assertThat(yieldRow(PROMOTED, DAY1).get("xirr_reason")).isNull();
    assertThat(yieldRow(SCALED, DAY1).get("xirr_reason")).isNull();
    assertThat((BigDecimal) yieldRow(SCALED, DAY1).get("accrued_interest"))
        .isEqualByComparingTo("14.13");
    assertThat(yieldRow(LOW, DAY1)).containsEntry("xirr_reason", "MISSING_FUTURE_AMOUNTS");
    assertThat(yieldRow(OUTSIDE, DAY1)).containsEntry("xirr_reason", "INCONSISTENT_SCHEDULE");
    assertThat(yieldRow(PROMOTED, DAY1).get("calculation_version")).isEqualTo(8);
    assertThat(cashFlowCount()).isEqualTo(storedFlows);
    String recorded =
        output.getOut().lines().filter(line -> line.contains("Yields recorded")).toList().getLast();
    assertThat(recorded)
        .contains(
            "tooCloseToMaturity=0, priceBasisUnknown=0,"
                + " partialAsFinal=1, scaledAmounts=1, lowRedemptionTotal=1, "
                + "scheduleRepaired=1, scheduleMismatch=0, unitRedemptions=0, principalDerived=0")
        .doesNotContain(PROMOTED, SCALED, "8.74", "2500", "990.00");
    Object promotedXirr = yieldRow(PROMOTED, DAY1).get("xirr");
    Object scaledXirr = yieldRow(SCALED, DAY1).get("xirr");

    recomputeStored.run(null);

    assertThat(yieldRow(PROMOTED, DAY1).get("xirr")).isEqualTo(promotedXirr);
    assertThat(yieldRow(SCALED, DAY1).get("xirr")).isEqualTo(scaledXirr);
    String batch =
        output
            .getOut()
            .lines()
            .filter(line -> line.contains("Yield recompute batch"))
            .toList()
            .getLast();
    assertThat(batch)
        .contains(
            "tooCloseToMaturity=0, priceBasisUnknown=0,"
                + " partialAsFinal=1, scaledAmounts=1, lowRedemptionTotal=1, "
                + "scheduleRepaired=1, scheduleMismatch=0, unitRedemptions=0, principalDerived=0");
    assertThat(cashFlowCount()).isEqualTo(storedFlows);
  }

  // I-YLD-15 (decision 0032): 90 days before the final redemption no figure is shown, at 91 days
  // the figures stay; the price-basis decision is the decider's own, untouched by the rule
  private static final String NEAR = "INE007G07MN7";

  private static final String FAR = "INE008H07OP8";

  @Test
  void figuresSettlingWithinNinetyOneDaysOfTheFinalRedemptionAreStoredButNotShown(
      CapturedOutput output) {
    // DAY1 settles on 2026-10-06: 2027-01-04 is 90 days later and 2027-01-05 is 91
    for (String[] bond : new String[][] {{NEAR, "2027-01-04", "n"}, {FAR, "2027-01-05", "f"}}) {
      publishNsdl(
          "run_" + bond[2],
          bond[0],
          "2026-01-04",
          bond[1],
          "10",
          List.of(
              // a regular yearly coupon bond, so it is not cumulative
              new String[] {
                "Interest", LocalDate.parse(bond[1]).minusYears(1).toString(), "100.00"
              },
              new String[] {"Interest", bond[1], "100.00"},
              new String[] {"Full Redemption", bond[1], "1000.00"}));
    }
    ClaimedJob job = startBhavcopy("run_near", DAY1);
    PublishedSummaries published =
        bhavcopy.publish(
            job,
            List.of(
                faced(job, NEAR, DAY1, "1075.00", "1000.00"),
                faced(job, FAR, DAY1, "1075.00", "1000.00")),
            List.of(),
            outcome());
    yieldMetrics.record(YieldMetrics.Trigger.BHAVCOPY, published.yields());

    assertNearAndFar();
    assertThat(published.yields().counts().byOutcome())
        .containsExactly(Map.entry("AVAILABLE", 1), Map.entry("TOO_CLOSE_TO_MATURITY", 1));
    assertTooCloseMetric(output);
    // near its redemption the bond is still decided DIRTY by the range step (LLD 26.4, step 5)
    assertThat(yieldRow(NEAR, DAY1)).containsEntry("price_basis", "DIRTY");
    assertStoredBasesAreTheDecidersOwn();
  }

  // I-YLD-25: the write path stores a repair, a mismatch, or neither for incomplete terms; the
  // stored cash flows stay as published
  @Test
  void nsdlPublishAppliesTheScheduleRuleToTheStoredYields() {
    publishFaced("run_b1", DAY1, ALPHA);
    ClaimedJob job = startNsdl("run_n1");

    PublishedDetails repaired =
        nsdl.publish(job, termsDetails(job, ALPHA, "87.5", true), FILES, JobStatus.COMPLETED, 0);

    assertThat(repaired.yields().counts().scheduleRepaired()).isOne();
    Map<String, Object> row = yieldRow(ALPHA, DAY1);
    // computed on the repaired schedule; 8.75% coupon, 84.57 accrued: hidden by decision 0041
    assertThat(row.get("xirr")).isNotNull();
    assertThat(row.get("xirr_reason")).isEqualTo("PRICE_BASIS_UNKNOWN");
    assertThat(String.valueOf(row.get("schedule_repair")))
        .contains("FINAL_COUPON_ADDED", "\"78.39\"");
    assertThat(cashFlowCount()).isEqualTo(3);

    ClaimedJob mismatch = startNsdl("run_n2");
    nsdl.publish(
        mismatch, termsDetails(mismatch, ALPHA, "50", true), FILES, JobStatus.COMPLETED, 0);

    Map<String, Object> refused = yieldRow(ALPHA, DAY1);
    for (String figure : List.of("xirr", "street_yield", "vwap_yield")) {
      assertThat(refused.get(figure + "_reason"))
          .as(figure)
          .isEqualTo("SCHEDULE_DIFFERS_FROM_TERMS");
    }
    assertThat(String.valueOf(refused.get("schedule_repair"))).contains("mismatch");
  }

  // I-YLD-25: incomplete terms stay as today
  @Test
  void incompleteTermsLeaveTheYieldAsPublished() {
    publishFaced("run_b1", DAY1, ALPHA);
    ClaimedJob job = startNsdl("run_n1");

    nsdl.publish(job, termsDetails(job, ALPHA, "87.5", false), FILES, JobStatus.COMPLETED, 0);

    assertThat(yieldRow(ALPHA, DAY1).get("xirr")).isNotNull();
    assertThat(yieldRow(ALPHA, DAY1).get("xirr_reason")).isEqualTo("PRICE_BASIS_UNKNOWN");
    assertThat(yieldRow(ALPHA, DAY1).get("schedule_repair")).isNull();
  }

  // I-YLD-25: a failing yield upsert rolls the whole publication back
  @Test
  void failingUpsertOfARepairRollsThePublicationBack() {
    publishFaced("run_b1", DAY1, ALPHA);
    failEveryYieldWrite();
    ClaimedJob job = startNsdl("run_n1");

    assertThatThrownBy(
            () ->
                nsdl.publish(
                    job, termsDetails(job, ALPHA, "87.5", true), FILES, JobStatus.COMPLETED, 0))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);

    assertThat(cashFlowCount()).isZero();
    assertThat(yieldRow(ALPHA, DAY1).get("schedule_repair")).isNull();
  }

  // I-YLD-26: a recompute repeats the records and counts them, a failed run resumes, and once the
  // rule no longer applies the upsert clears the repair
  @Test
  void recomputeRepeatsTheRepairAndClearsItWhenTheRuleNoLongerApplies() {
    publishFaced("run_b1", DAY1, ALPHA);
    ClaimedJob job = startNsdl("run_n1");
    nsdl.publish(job, termsDetails(job, ALPHA, "87.5", true), FILES, JobStatus.COMPLETED, 0);
    failEveryYieldWrite();
    assertThatThrownBy(() -> recomputeStored.run(null))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);
    removeTheInjectedFailure();

    RecomputeProgress first = recomputeStored.run(null);
    Map<String, Object> once = yieldRow(ALPHA, DAY1);
    RecomputeProgress second = recomputeStored.run(null);

    assertThat(first.counts().scheduleRepaired()).isOne();
    assertThat(second.counts().scheduleRepaired()).isOne();
    assertThat(yieldRow(ALPHA, DAY1))
        .usingRecursiveComparison()
        .ignoringFields("computed_at")
        .isEqualTo(once);

    jdbc.sql("UPDATE securities_data.securities SET coupon_basis = NULL").update();
    recomputeStored.run(null);

    assertThat(yieldRow(ALPHA, DAY1).get("schedule_repair")).isNull();
    assertThat(yieldRow(ALPHA, DAY1).get("xirr_reason")).isEqualTo("PRICE_BASIS_UNKNOWN");
  }

  // I-YLD-17 and I-YLD-30 (decisions 0034 and 0040, calculation version 7)
  private static final String AT_MATURITY = "INE009I07QR1";

  private static final String IN_INTEREST = "INE010J07ST3";
  private static final String UNIT = "INE011K07UV5";

  @Test
  void derivedRepaymentsAndUnitRedemptionAreStoredCountedAndRepeatedByTheRecompute(
      CapturedOutput output) {
    publishAnnual("run_m", AT_MATURITY, "100", null);
    publishAnnual("run_i", IN_INTEREST, "1100", null);
    publishAnnual("run_u", UNIT, "100", "10000");
    final long storedFlows = cashFlowCount();
    ClaimedJob job = startBhavcopy("run_b1", DAY1);

    PublishedSummaries published =
        bhavcopy.publish(
            job,
            List.of(
                faced(job, AT_MATURITY, DAY1, "1050.00", "1000.00"),
                faced(job, IN_INTEREST, DAY1, "1050.00", "1000.00"),
                faced(job, UNIT, DAY1, "1050.00", "1000.00")),
            List.of(),
            outcome());

    assertThat(published.yields().counts().byOutcome()).containsExactly(Map.entry("AVAILABLE", 3));
    assertDerivedRows();
    final Object xirr = yieldRow(AT_MATURITY, DAY1).get("xirr");
    assertThat(output.getOut().lines().filter(line -> line.contains("Yields recorded")))
        .anySatisfy(
            line ->
                assertThat(line)
                    .contains("scheduleRepaired=3", "unitRedemptions=1, principalDerived=2")
                    .doesNotContain(AT_MATURITY, "1050.00"));

    recomputeStored.run(null);

    assertDerivedRows();
    assertThat(yieldRow(AT_MATURITY, DAY1).get("xirr")).isEqualTo(xirr);
    assertThat(cashFlowCount()).isEqualTo(storedFlows);
  }

  private void assertDerivedRows() {
    for (String isin : List.of(AT_MATURITY, IN_INTEREST, UNIT)) {
      assertThat(yieldRow(isin, DAY1))
          .as(isin)
          .containsEntry("calculation_version", 8)
          .containsEntry("xirr_reason", null);
    }
    assertThat(String.valueOf(yieldRow(AT_MATURITY, DAY1).get("schedule_repair")))
        .contains("PRINCIPAL_AT_MATURITY", "\"rate\": \"10\"");
    assertThat(String.valueOf(yieldRow(IN_INTEREST, DAY1).get("schedule_repair")))
        .contains("PRINCIPAL_IN_INTEREST", "1100");
    assertThat(String.valueOf(yieldRow(UNIT, DAY1).get("schedule_repair")))
        .contains("REDEMPTION_PER_BOND", "\"published\": \"10000");
  }

  /** An annual 10% bond with stored terms; NSDL lists a repayment only when one is given. */
  private void publishAnnual(
      String run,
      String isin,
      String lastInterest,
      @org.jspecify.annotations.Nullable String redemption) {
    ClaimedJob job = start(SubmissionEvents.nsdl(run, isin));
    SourceReference source =
        new SourceReference(job.job().id(), isin + "_coupon-details.json", "$.coupensVo");
    Map<String, SecurityValue> values = new LinkedHashMap<>();
    values.put("allotmentDate", new SecurityValue.Date(LocalDate.parse("2025-01-15")));
    values.put("redemptionDate", new SecurityValue.Date(LocalDate.parse("2029-01-15")));
    values.put("originalFaceValue", new SecurityValue.Decimal(new BigDecimal("1000")));
    values.put("couponRate", new SecurityValue.Percentage(Percent.parse("10")));
    values.put("couponRateText", new SecurityValue.Text("10%"));
    values.put("interestFrequencyText", new SecurityValue.Text("Once a year"));
    values.put("dayCountConvention", new SecurityValue.Text("Actual/actual"));
    values.put("redemptionType", new SecurityValue.Text("Full Redemption"));
    values.put("couponBasis", new SecurityValue.Text("Fixed Interest"));
    Map<String, SecurityScalars.Field> fields = new LinkedHashMap<>();
    values.forEach((name, value) -> fields.put(name, new SecurityScalars.Field(value, source)));
    List<SecurityEntry<CashFlow>> entries = new ArrayList<>();
    entries.add(recorded(isin, source, "Interest", "2026-01-15", "100"));
    entries.add(recorded(isin, source, "Interest", "2027-01-15", "100"));
    entries.add(recorded(isin, source, "Interest", "2028-01-15", "100"));
    entries.add(recorded(isin, source, "Interest", "2029-01-15", lastInterest));
    if (redemption != null) {
      entries.add(recorded(isin, source, "Full Redemption", "2029-01-15", redemption));
    }
    nsdl.publish(
        job,
        new SecurityDetails(
            Isin.of(isin),
            new SecurityScalars(fields),
            new SecurityCollections(entries, List.of(), List.of(), List.of())),
        FILES,
        JobStatus.COMPLETED,
        0);
  }

  private void publishFaced(String run, String tradeDate, String isin) {
    ClaimedJob job = startBhavcopy(run, tradeDate);
    bhavcopy.publish(
        job,
        List.of(
            new DailyMarketSummary(
                Isin.of(isin),
                TradeDate.parseIso(tradeDate),
                ExchangeName.of("BSE"),
                "961826",
                null,
                null,
                null,
                new BigDecimal("1050.00"),
                new BigInteger("100"),
                BigInteger.ONE,
                new BigDecimal("105000.00"),
                new BigDecimal("1000.00"),
                null,
                new SourceReference(job.job().id(), "BSE_fgroup.csv", "2"))),
        List.of(),
        outcome());
  }

  /** {@code INE906B07DF8}'s dates, terms and last rows; {@code last} is the 2028 coupon. */
  private static SecurityDetails termsDetails(
      ClaimedJob job, String isin, String last, boolean complete) {
    Map<String, SecurityValue> values = new LinkedHashMap<>();
    values.put("allotmentDate", new SecurityValue.Date(LocalDate.parse("2014-02-05")));
    values.put("redemptionDate", new SecurityValue.Date(LocalDate.parse("2029-02-05")));
    values.put("originalFaceValue", new SecurityValue.Decimal(new BigDecimal("1000")));
    values.put("couponRate", new SecurityValue.Percentage(Percent.parse("8.75")));
    values.put("couponRateText", new SecurityValue.Text("8.75%"));
    values.put(
        "interestFrequencyText", new SecurityValue.Text("ANNUALLY ON 15TH MARCH EVERY YEAR"));
    values.put("dayCountConvention", new SecurityValue.Text("Actual/actual"));
    values.put("redemptionType", new SecurityValue.Text("Full Redemption"));
    if (complete) {
      values.put("couponBasis", new SecurityValue.Text("Fixed Interest"));
    }
    SourceReference source =
        new SourceReference(job.job().id(), isin + "_coupon-details.json", "$.coupensVo");
    Map<String, SecurityScalars.Field> fields = new LinkedHashMap<>();
    values.forEach((name, value) -> fields.put(name, new SecurityScalars.Field(value, source)));
    return new SecurityDetails(
        Isin.of(isin),
        new SecurityScalars(fields),
        new SecurityCollections(
            List.of(
                recorded(isin, source, "Interest", "2027-03-15", "87.5"),
                recorded(isin, source, "Interest", "2028-03-15", last),
                recorded(isin, source, "Full Redemption", "2029-02-05", "1000")),
            List.of(),
            List.of(),
            List.of()));
  }

  /** A schedule payment with a record date 15 days before it. */
  private static SecurityEntry<CashFlow> recorded(
      String isin, SourceReference source, String type, String due, String amount) {
    return new SecurityEntry<>(
        Isin.of(isin),
        new CashFlow(
            CashFlow.SourceCategory.SCHEDULE,
            type,
            LocalDate.parse(due).minusDays(15),
            LocalDate.parse(due),
            new BigDecimal(amount),
            null,
            null),
        source);
  }

  private void assertNearAndFar() {
    Map<String, Object> near = yieldRow(NEAR, DAY1);
    Map<String, Object> far = yieldRow(FAR, DAY1);
    assertThat(near.get("calculation_version")).isEqualTo(8);
    for (String figure : List.of("xirr", "street_yield", "vwap_yield")) {
      assertThat(near.get(figure)).as(figure).isNotNull();
      assertThat(near.get(figure + "_reason")).as(figure).isEqualTo("TOO_CLOSE_TO_MATURITY");
      assertThat(far.get(figure)).as(figure).isNotNull();
      assertThat(far.get(figure + "_reason")).as(figure).isNull();
    }
  }

  /** The embedded metric line of the reason, with both of its dimension sets. */
  private static void assertTooCloseMetric(CapturedOutput output) {
    assertThat(
            output
                .getOut()
                .lines()
                .filter(line -> line.startsWith("{") && line.contains("TOO_CLOSE_TO_MATURITY")))
        .anySatisfy(
            line ->
                assertThat(line)
                    .contains(
                        "\"YieldComputation\":1",
                        "\"Trigger\":\"bhavcopy\"",
                        "\"Outcome\":\"TOO_CLOSE_TO_MATURITY\"",
                        "[\"Trigger\",\"Outcome\"]",
                        "[\"Outcome\"]"));
  }

  /** Every stored decision, all columns but its time and version, against the decider's answer. */
  private void assertStoredBasesAreTheDecidersOwn() {
    List<Isin> isins = List.of(Isin.of(NEAR), Isin.of(FAR));
    var inputs = yieldInputs.inputsFor(isins);
    var evidence = yieldInputs.evidenceFor(isins);
    for (Isin isin : isins) {
      PriceBasisDecision decided =
          decider.decide(
              Objects.requireNonNull(inputs.get(isin)), Objects.requireNonNull(evidence.get(isin)));
      Map<String, Object> row =
          jdbc.sql(
                  "SELECT price_basis, price_basis_source, evidence_through, source_clean_days,"
                      + " source_dirty_days, inferred_points, inferred_slope, inferred_slope_error"
                      + " FROM securities_data.security_price_bases WHERE isin = :isin")
              .param("isin", isin.value())
              .query()
              .singleRow();
      assertThat(row.get("price_basis")).isEqualTo(decided.basis().name());
      assertThat(row.get("price_basis_source")).isEqualTo(decided.source().name());
      assertThat(String.valueOf(row.get("evidence_through")))
          .isEqualTo(String.valueOf(decided.evidenceThrough()));
      assertThat(((Number) Objects.requireNonNull(row.get("source_clean_days"))).intValue())
          .isEqualTo(decided.sourceCleanDays());
      assertThat(((Number) Objects.requireNonNull(row.get("source_dirty_days"))).intValue())
          .isEqualTo(decided.sourceDirtyDays());
      assertThat(((Number) Objects.requireNonNull(row.get("inferred_points"))).intValue())
          .isEqualTo(decided.inferredPoints());
      assertThat(row.get("inferred_slope")).isEqualTo(decided.inferredSlope());
      assertThat(row.get("inferred_slope_error")).isEqualTo(decided.inferredSlopeError());
    }
  }

  private void publishNsdl(
      String run,
      String isin,
      String allotment,
      String redemption,
      @org.jspecify.annotations.Nullable String couponRate,
      List<String[]> flows) {
    ClaimedJob job = start(SubmissionEvents.nsdl(run, isin));
    SourceReference source =
        new SourceReference(job.job().id(), isin + "_cash-flow.json", "$.cashFlow");
    Map<String, SecurityScalars.Field> fields = new LinkedHashMap<>();
    fields.put(
        "allotmentDate",
        new SecurityScalars.Field(new SecurityValue.Date(LocalDate.parse(allotment)), source));
    fields.put(
        "redemptionDate",
        new SecurityScalars.Field(new SecurityValue.Date(LocalDate.parse(redemption)), source));
    if (couponRate != null) {
      fields.put(
          "couponRate",
          new SecurityScalars.Field(
              new SecurityValue.Percentage(Percent.parse(couponRate)), source));
    }
    List<SecurityEntry<CashFlow>> entries = new ArrayList<>();
    for (String[] flow : flows) {
      entries.add(flow(isin, source, flow[0], flow[1], flow[2]));
    }
    nsdl.publish(
        job,
        new SecurityDetails(
            Isin.of(isin),
            new SecurityScalars(fields),
            new SecurityCollections(entries, List.of(), List.of(), List.of())),
        FILES,
        JobStatus.COMPLETED,
        0);
  }

  private static DailyMarketSummary faced(
      ClaimedJob job, String isin, String tradeDate, String close, String face) {
    return new DailyMarketSummary(
        Isin.of(isin),
        TradeDate.parseIso(tradeDate),
        ExchangeName.of("BSE"),
        "973812",
        null,
        null,
        null,
        new BigDecimal(close),
        new BigInteger("10"),
        BigInteger.ONE,
        new BigDecimal(close).multiply(BigDecimal.TEN),
        new BigDecimal(face),
        null,
        new SourceReference(job.job().id(), "BSE_fgroup.csv", "2"));
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(60, TimeUnit.SECONDS)) {
        throw new IllegalStateException("The test never released the transaction");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  /** Polls until a backend waits for a row lock, so the test never sleeps for a guessed time. */
  private void awaitLockWait() throws InterruptedException {
    for (int attempt = 0; attempt < 300; attempt++) {
      long waiting =
          jdbc.sql(
                  "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                      + " AND datname = current_database()")
              .query(Long.class)
              .single();
      if (waiting > 0) {
        return;
      }
      Thread.sleep(100);
    }
    throw new IllegalStateException("No transaction waited for the row lock");
  }

  private void failEveryYieldWrite() {
    jdbc.sql(
            "CREATE FUNCTION securities_data.fail_yield_write() RETURNS trigger LANGUAGE plpgsql"
                + " AS $$ BEGIN RAISE EXCEPTION 'injected yield store failure'; END $$")
        .update();
    jdbc.sql(
            "CREATE TRIGGER fail_yield_write BEFORE INSERT OR UPDATE ON"
                + " securities_data.security_yields FOR EACH ROW EXECUTE FUNCTION"
                + " securities_data.fail_yield_write()")
        .update();
  }

  private void publishBhavcopy(String run, String tradeDate, String isin, String close) {
    ClaimedJob job = startBhavcopy(run, tradeDate);
    bhavcopy.publish(
        job, List.of(summary(job, isin, tradeDate, "BSE", close)), List.of(), outcome());
  }

  private ClaimedJob startBhavcopy(String fetchRunId, String tradeDate) {
    return start(SubmissionEvents.bse(fetchRunId, tradeDate));
  }

  private ClaimedJob startNsdl(String fetchRunId) {
    return start(SubmissionEvents.nsdl(fetchRunId, ALPHA));
  }

  private ClaimedJob start(Map<String, Object> event) {
    JobId id = admitSubmission.admit(SubmissionEvents.submissionOf(event), event).jobId();
    UUID runId = UUID.randomUUID();
    return Objects.requireNonNull(
        transactions.execute(
            status -> {
              var job = jobRuns.lockForRun(id).orElseThrow();
              jobRuns.startRun(id, runId, 1, Instant.parse("2026-10-07T00:00:00Z"));
              return new ClaimedJob(job, runId, 1);
            }));
  }

  private static DailyMarketSummary summary(
      ClaimedJob job, String isin, String tradeDate, String exchange, String close) {
    return new DailyMarketSummary(
        Isin.of(isin),
        TradeDate.parseIso(tradeDate),
        ExchangeName.of(exchange),
        "973812",
        null,
        null,
        null,
        new BigDecimal(close),
        new BigInteger("1000"),
        BigInteger.ONE,
        new BigDecimal("100000.00"),
        new BigDecimal("100.00"),
        null,
        new SourceReference(job.job().id(), "BSE_fgroup.csv", "2"));
  }

  /** The bond's allotment and redemption dates, and four schedule cash flows when asked. */
  private static SecurityDetails nsdlDetails(ClaimedJob job, String isin, boolean withCashFlows) {
    JobId id = job.job().id();
    SourceReference source = new SourceReference(id, isin + "_cash-flow.json", "$.cashFlow");
    Map<String, SecurityScalars.Field> fields = new LinkedHashMap<>();
    fields.put(
        "allotmentDate",
        new SecurityScalars.Field(new SecurityValue.Date(LocalDate.parse("2026-07-15")), source));
    fields.put(
        "redemptionDate",
        new SecurityScalars.Field(new SecurityValue.Date(LocalDate.parse("2028-01-15")), source));
    List<SecurityEntry<CashFlow>> flows =
        withCashFlows
            ? List.of(
                flow(isin, source, "Interest", "2027-01-15", "5.00"),
                flow(isin, source, "Interest", "2027-07-15", "5.00"),
                flow(isin, source, "Interest", "2028-01-15", "5.00"),
                flow(isin, source, "Full Redemption", "2028-01-15", "100.00"))
            : List.of();
    return new SecurityDetails(
        Isin.of(isin),
        new SecurityScalars(fields),
        new SecurityCollections(flows, List.of(), List.of(), List.of()));
  }

  private static SecurityEntry<CashFlow> flow(
      String isin, SourceReference source, String type, String due, String amount) {
    return new SecurityEntry<>(
        Isin.of(isin),
        new CashFlow(
            CashFlow.SourceCategory.SCHEDULE,
            type,
            null,
            LocalDate.parse(due),
            new BigDecimal(amount),
            null,
            null),
        source);
  }

  private static JobOutcome outcome() {
    return new JobOutcome(
        JobStatus.COMPLETED,
        "{\"sourceRecords\":2,\"acceptedRows\":2,\"invalidRows\":0,\"supersededRows\":0}",
        0);
  }

  private Map<String, Object> yieldRow(String isin, String tradeDate) {
    return jdbc.sql(
            "SELECT * FROM securities_data.security_yields WHERE isin = :isin"
                + " AND trade_date = :date AND exchange_name = 'BSE'")
        .param("isin", isin)
        .param("date", LocalDate.parse(tradeDate))
        .query()
        .singleRow();
  }

  private long yieldCount() {
    return count("security_yields");
  }

  private long summaryCount() {
    return count("security_daily_market_summaries");
  }

  private long securityCount() {
    return count("securities");
  }

  private long cashFlowCount() {
    return count("security_cash_flows");
  }

  private long count(String table) {
    return jdbc.sql("SELECT count(*) FROM securities_data." + table).query(Long.class).single();
  }

  private String jobStatus(ClaimedJob job) {
    return jdbc.sql("SELECT status FROM data_processing.ingestion_requests WHERE id = :id")
        .param("id", job.job().id().value())
        .query(String.class)
        .single();
  }
}
