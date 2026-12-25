package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.bondplatform.dataprocessing.admission.SubmissionEvents;
import com.bondplatform.dataprocessing.admission.application.AdmitSubmission;
import com.bondplatform.dataprocessing.job.application.RunJob;
import com.bondplatform.dataprocessing.outbox.adapter.aws.ElasticMq;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.source.adapter.aws.S3Mock;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * NSDL security-details requests from submission to terminal status with the real NSDL handler
 * (I-JSON-01, 02, 03, 04, 06, 07 and 08 end to end): PostgreSQL, an S3-compatible server holding
 * the manifests, the JSON files and the canonical files, and an SQS-compatible job queue polled
 * here as Lambda's event source mapping would.
 */
@ExtendWith(OutputCaptureExtension.class)
class NsdlProcessingIT extends PostgresIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  static final String ISIN = "INE831R08076";
  private static final String SOURCE_BUCKET = "data-fetch-service-artifacts";
  private static final String CANONICAL_BUCKET = "data-processing-service-canonical";
  private static final List<String> SAMPLES =
      List.of(
          "isin-details",
          "instrument-details",
          "coupon-details",
          "credit-ratings",
          "listings",
          "redemptions");

  /** The sanitised six-file set of decision 0022 (guarantees, options, former names). */
  static final String V5_ISIN = "INE999Z07012";

  private static final String ALL_NULL_GUARANTEE =
      "{\"guaranteedBy\": null, \"guaranteeNature\": null, \"otherDetails\": null,"
          + " \"guaranteePercent\": null}";
  private static final S3Client S3 = S3Mock.client();
  private static final SqsClient SQS = ElasticMq.client();
  private static final String JOBS =
      SQS.createQueue(
              request ->
                  request
                      .queueName("nsdl-jobs.fifo")
                      .attributes(Map.of(QueueAttributeName.FIFO_QUEUE, "true")))
          .queueUrl();
  private static final String DETAILS =
      SQS.createQueue(request -> request.queueName("nsdl-details")).queueUrl();

  @Autowired private AdmitSubmission admitSubmission;
  @Autowired private RunJob runJob;
  @Autowired private WebApplicationContext context;

  private WorkerPump pump;

  @DynamicPropertySource
  static void useTestStorageAndQueues(DynamicPropertyRegistry registry) {
    registry.add("data-processing.sources.endpoint", () -> S3Mock.endpoint().toString());
    registry.add("data-processing.queues.endpoint", () -> ElasticMq.endpoint().toString());
    registry.add("data-processing.queues.file-processing-url", () -> JOBS);
    registry.add("data-processing.queues.security-details-url", () -> DETAILS);
  }

  @BeforeEach
  void emptyQueuesAndCreateBuckets() {
    SQS.purgeQueue(request -> request.queueUrl(JOBS));
    SQS.purgeQueue(request -> request.queueUrl(DETAILS));
    S3Mock.createBucket(S3, SOURCE_BUCKET);
    S3Mock.createBucket(S3, CANONICAL_BUCKET);
    pump = new WorkerPump(SQS, JOBS, runJob);
  }

  // I-JSON-01
  @Test
  void goldenManifestEnrichesTheIsinOnlySecurityAndStoresCollections() {
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                + " VALUES (:isin, now(), now())")
        .param("isin", ISIN)
        .update();

    JobId job = process("run_n1", ISIN, samples());

    assertThat(statusOf(job)).isEqualTo("COMPLETED");
    JsonNode counts = countsOf(job);
    assertThat(counts.get("filesListed").asInt()).isEqualTo(6);
    assertThat(counts.get("filesProcessed").asInt()).isEqualTo(6);
    assertThat(counts.get("fieldsRejected").asInt()).isZero();
    assertThat(counts.get("scalarFieldsChanged").asInt()).isPositive();
    assertThat(counts.get("collectionEntriesAppended").asInt()).isPositive();
    Map<String, Object> security = security();
    assertThat(security.get("issuer_name")).isEqualTo("ADITYA BIRLA HOUSING FINANCE LIMITED");
    assertThat(security.get("coupon_type")).isEqualTo("Simple");
    assertThat(security.get("redemption_date")).isEqualTo(Date.valueOf("2029-06-08"));
    // I-JSON-11 (decision 0010)
    assertThat((BigDecimal) security.get("total_issue_size")).isEqualByComparingTo("200");
    assertThat(security.get("seniority_repayment")).isEqualTo("Subordinate Tier 1");
    assertThat((BigDecimal) security.get("coupon_rate_value")).isEqualByComparingTo("8.94");
    // 11 scheduled payments and 3 interest entries (decision 0007)
    assertThat(count("security_cash_flows")).isEqualTo(14);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM securities_data.security_cash_flows"
                        + " WHERE source_category = 'INTEREST'")
                .query(Long.class)
                .single())
        .isEqualTo(3);
    // I-JSON-10: each interest entry stores its amountRedeem (decision 0009)
    assertThat(
            jdbc.sql(
                    "SELECT amount_payable FROM securities_data.security_cash_flows"
                        + " WHERE source_category = 'INTEREST'")
                .query(BigDecimal.class)
                .list())
        .hasSize(3)
        .allSatisfy(amount -> assertThat(amount).isEqualByComparingTo("4.47"));
    assertThat(count("security_listings")).isEqualTo(2);
    assertThat(count("security_ratings")).isEqualTo(15);
    // The redemptions file gives only the two scalars of decision 0022, and no collection entry
    assertThat((String) security.get("field_sources"))
        .contains("\"redemptionType\"")
        .contains("_redemptions.json");
    for (String table : List.of("security_cash_flows", "security_listings", "security_ratings")) {
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM securities_data."
                          + table
                          + " WHERE source_file LIKE '%_redemptions.json'")
                  .query(Long.class)
                  .single())
          .isZero();
    }
    assertThat(errorCount(job)).isZero();
    String key = canonicalKeyOf(job);
    assertThat(
            S3.getObjectAsBytes(request -> request.bucket(CANONICAL_BUCKET).key(key))
                .asUtf8String()
                .lines())
        .hasSize(6);
  }

  // I-JSON-02 end to end
  @Test
  void resubmittingTheSameFilesChangesNothing() {
    process("run_n1", ISIN, samples());
    Map<String, Object> before = security();
    long listings = count("security_listings");
    long ratings = count("security_ratings");

    JobId second = process("run_n2", ISIN, samples());

    assertThat(statusOf(second)).isEqualTo("COMPLETED");
    JsonNode counts = countsOf(second);
    assertThat(counts.get("scalarFieldsChanged").asInt()).isZero();
    assertThat(counts.get("collectionEntriesAppended").asInt()).isZero();
    assertThat(security()).isEqualTo(before);
    assertThat(count("security_listings")).isEqualTo(listings);
    assertThat(count("security_ratings")).isEqualTo(ratings);
  }

  // I-JSON-03 end to end
  @Test
  void laterSubmissionUpdatesOnlyTheChangedField() {
    process("run_n1", ISIN, samples());
    Map<String, Object> before = security();
    long cashFlows = count("security_cash_flows");
    long listings = count("security_listings");
    long ratings = count("security_ratings");

    JobId second = process("run_n2", ISIN, Map.of("coupon-details", coupon("Compound")));

    assertThat(statusOf(second)).isEqualTo("COMPLETED");
    assertThat(countsOf(second).get("scalarFieldsChanged").asInt()).isEqualTo(1);
    Map<String, Object> after = security();
    assertThat(after.get("coupon_type")).isEqualTo("Compound");
    assertThat(source("couponType")).isEqualTo(second.value().toString());
    assertThat(updatedAt(after)).isAfter(updatedAt(before));
    // Every other column and source reference is as it was
    assertThat(withoutCouponType(after)).isEqualTo(withoutCouponType(before));
    assertThat(count("security_cash_flows")).isEqualTo(cashFlows);
    assertThat(count("security_listings")).isEqualTo(listings);
    assertThat(count("security_ratings")).isEqualTo(ratings);
  }

  // I-JSON-04 end to end
  @Test
  void malformedFileAndChecksumMismatchAreSkippedAndTheRestApplied() {
    Map<String, byte[]> files = new LinkedHashMap<>();
    files.put("isin-details", sample("isin-details"));
    files.put("coupon-details", bytes("{\"coupensVo\": "));
    files.put("listings", sample("listings"));

    JobId job = process("run_n1", ISIN, files, Set.of("listings"));

    assertThat(statusOf(job)).isEqualTo("COMPLETED_WITH_ERRORS");
    JsonNode counts = countsOf(job);
    assertThat(counts.get("filesProcessed").asInt()).isEqualTo(1);
    assertThat(counts.get("filesSkipped").asInt()).isEqualTo(2);
    assertThat(security().get("issuer_name")).isEqualTo("ADITYA BIRLA HOUSING FINANCE LIMITED");
    assertThat(count("security_listings")).isZero();
    assertThat(
            jdbc.sql(
                    "SELECT code || ' ' || source_file_name"
                        + " FROM data_processing.validation_issues i"
                        + " JOIN data_processing.processing_runs r ON r.id = i.processing_run_id"
                        + " WHERE r.ingestion_request_id = :id ORDER BY i.sequence_number")
                .param("id", job.value())
                .query(String.class)
                .list())
        .containsExactly(
            "MALFORMED_JSON " + ISIN + "_coupon-details.json",
            "CHECKSUM_MISMATCH " + ISIN + "_listings.json");
    assertThat(errorCount(job)).isEqualTo(2);
  }

  // I-JSON-06: requests for one ISIN apply in acceptance order; other ISINs are independent
  @Test
  void requestsForOneIsinApplyInAcceptanceOrder() {
    JobId first = submit("run_n1", ISIN, Map.of("coupon-details", coupon("Simple")), Set.of());
    JobId second = submit("run_n2", ISIN, Map.of("coupon-details", coupon("Compound")), Set.of());
    JobId other =
        submit(
            "run_n3",
            "INE0O7U07046",
            Map.of("coupon-details", sample("INE0O7U07046", "coupon-details")),
            Set.of());

    Set<String> terminal = Set.of("COMPLETED", "COMPLETED_WITH_ERRORS", "FAILED");
    pump.until(
        () ->
            List.of(first, second, other).stream()
                .allMatch(job -> terminal.contains(statusOf(job))));

    assertThat(statusOf(first)).isEqualTo("COMPLETED");
    assertThat(statusOf(second)).isEqualTo("COMPLETED");
    assertThat(statusOf(other)).isEqualTo("COMPLETED");
    // The FIFO queue's message group per ISIN gives the order; the other ISIN is its own security
    assertThat(
            jdbc.sql(
                    "SELECT coupon_type FROM securities_data.securities"
                        + " WHERE isin = 'INE0O7U07046'")
                .query(String.class)
                .single())
        .isNotNull();
    assertThat(security().get("coupon_type")).isEqualTo("Compound");
    assertThat(source("couponType")).isEqualTo(second.value().toString());
  }

  // I-JSON-07 end to end
  @Test
  void unsecuredAfterSecuredClearsCoverageAndKeepsAssetRows() {
    process(
        "run_n1",
        ISIN,
        Map.of(
            "instrument-details",
            bytes(
                """
                {"instrumentsVo": {"assetCover": {"securedFlag": "Secured",
                  "assetCvge": "Book Debts", "assetCvrPercent": "100%",
                  "assetList": [{"assetType": "Receivables"}]}}}
                """)));
    assertThat(security().get("asset_coverage_value")).isNotNull();

    JobId second =
        process(
            "run_n2",
            ISIN,
            Map.of(
                "instrument-details",
                bytes("{\"instrumentsVo\": {\"assetCover\": {\"securedFlag\": \"UNSECURED\"}}}")));

    assertThat(statusOf(second)).isEqualTo("COMPLETED");
    Map<String, Object> security = security();
    assertThat(security.get("collateral_status")).isEqualTo("UNSECURED");
    assertThat(security.get("asset_coverage_value")).isNull();
    assertThat(security.get("asset_coverage_unit")).isNull();
    assertThat(security.get("asset_coverage_basis")).isNull();
    assertThat((String) security.get("field_sources"))
        .doesNotContain("\"assetCoverage\"")
        .doesNotContain("\"assetCoverageBasis\"");
    assertThat(countsOf(second).get("scalarFieldsChanged").asInt()).isEqualTo(3);
    assertThat(count("security_collateral_assets")).isEqualTo(1);
  }

  // I-JSON-08
  @Test
  void securityDetailsLeaveDailySummariesUntouched() {
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                + " VALUES (:isin, now(), now())")
        .param("isin", ISIN)
        .update();
    jdbc.sql(
            """
            INSERT INTO securities_data.security_daily_market_summaries
              (isin, trade_date, exchange_name, close_price, source_request_id, source_file,
               source_location, created_at, updated_at)
            VALUES (:isin, DATE '2026-01-05', 'BSE', 100.5, gen_random_uuid(),
               'BSE_fgroup05012026.csv', '2', now(), now())
            """)
        .param("isin", ISIN)
        .update();
    Map<String, Object> before = summary();

    process("run_n1", ISIN, samples());

    assertThat(summary()).isEqualTo(before);
  }

  // I-OPS-05 (the worker's yield part), I-YLD-03 end to end: the NSDL job recomputes the stored
  // summary in its transaction, then records the metric and logs the counts without a price
  @Test
  void nsdlJobRecomputesTheStoredSummaryAndLogsAndRecordsTheYieldMetrics(CapturedOutput output) {
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                + " VALUES (:isin, now(), now())")
        .param("isin", ISIN)
        .update();
    jdbc.sql(
            """
            INSERT INTO securities_data.security_daily_market_summaries
              (isin, trade_date, exchange_name, close_price, face_value, traded_volume, turnover,
               source_request_id, source_file, source_location, created_at, updated_at)
            VALUES (:isin, DATE '2026-01-05', 'BSE', 100.5, 100, 10, 1005,
               gen_random_uuid(), 'BSE_fgroup05012026.csv', '2', now(), now())
            """)
        .param("isin", ISIN)
        .update();

    JobId job = process("run_n1", ISIN, samples());

    assertThat(statusOf(job)).isEqualTo("COMPLETED");
    assertThat(count("security_yields")).isOne();
    JsonNode recomputed = JsonLines.log(output, "Yields recomputed");
    assertThat(recomputed.path("message").asString())
        .startsWith("Yields recomputed, isin=" + ISIN + ", summaries=1, ")
        .doesNotContain("100.5")
        .doesNotContain("1005");
    assertThat(recomputed.path("jobId").asString()).isEqualTo(job.value().toString());
    assertThat(JsonLines.metric(output, "YieldComputation"))
        .singleElement()
        .satisfies(
            line -> {
              assertThat(line.path("Trigger").asString()).isEqualTo("nsdl");
              assertThat(line.path("Outcome").asString()).isNotBlank();
              assertThat(line.path("YieldComputation").asLong()).isOne();
            });
    assertThat(JsonLines.metric(output, "YieldComputationDuration"))
        .singleElement()
        .satisfies(line -> assertThat(line.path("Trigger").asString()).isEqualTo("nsdl"));
  }

  // I-JSON-12 (decision 0022): a real-shaped six-file set stores every field of LLD 15.3 and 15.8;
  // the same files again change nothing; a later file of dashes and nulls erases nothing
  @Test
  void bondPageFieldsAreStoredOnceAndNeverErased(CapturedOutput output) {
    JobId job = process("run_v5a", V5_ISIN, samples(V5_ISIN));

    assertThat(statusOf(job)).isEqualTo("COMPLETED");
    assertThat(errorCount(job)).isZero();
    Map<String, Object> stored = bondPage();
    assertThat(stored)
        .containsEntry("security_name", "SAMPLE HOUSING FINANCE LIMITED TR-I SR-V 9.4 NCD 12JL28")
        .containsEntry("former_issuer_name_1", "SAMPLE INVESTMENT LIMITED")
        .containsEntry("former_issuer_name_2", "SAMPLE CAPITAL LIMITED")
        .containsEntry("former_issuer_name_3", "SAMPLE HOLDINGS LIMITED")
        .containsEntry("issuer_cin", "U65922XX2009PLC000001")
        .containsEntry("issuer_nature", "NBFC")
        .containsEntry("industry_macro", "Financial Services")
        .containsEntry("industry_sector", "Financial Services")
        .containsEntry("industry", "Finance")
        .containsEntry("industry_basic", "Housing Finance Company")
        .containsEntry("issue_mode", "Private Placement (EBP)")
        .containsEntry("tax_free", "Yes")
        .containsEntry("income_tax_section", "Under Section 10(15)(iv)(h)")
        .containsEntry("subscription_opening_date", Date.valueOf("2019-06-03"))
        .containsEntry("subscription_scheduled_closing_date", Date.valueOf("2019-06-07"))
        .containsEntry("subscription_actual_closing_date", Date.valueOf("2019-06-07"))
        .containsEntry("guarantee_status", "Guaranteed")
        .containsEntry("redemption_type", "Full Redemption")
        .containsEntry("defaulted_redemption", "Not applicable")
        .containsEntry("call_option_dates", "NA;NA;NA;As per Term Sheet")
        .containsEntry("call_option_deadline", "30 days before the call date")
        .containsEntry("call_option_notice", "Nil")
        .containsEntry("call_option_price_basis", "At par")
        .containsEntry("put_option_dates", "12-07-2026")
        .containsEntry("put_option_notice", "Not Applicable")
        .containsEntry("put_option_deadline", null)
        .containsEntry("put_option_price_basis", null);
    assertThat(
            jdbc.sql(
                    "SELECT guaranteed_by || '|' || guarantee_nature || '|'"
                        + " || coalesce(other_details, '-') || '|' || guarantee_percent"
                        + " FROM securities_data.security_guarantees WHERE isin = :isin"
                        + " ORDER BY guarantee_percent DESC")
                .param("isin", V5_ISIN)
                .query(String.class)
                .list())
        .containsExactly(
            "SAMPLE HOLDINGS LIMITED|Corporate|Unconditional and irrevocable|100.0",
            "Test Person One|Personal|-|50");

    JobId again = process("run_v5b", V5_ISIN, samples(V5_ISIN));

    assertThat(countsOf(again).get("scalarFieldsChanged").asInt()).isZero();
    assertThat(countsOf(again).get("collectionEntriesAppended").asInt()).isZero();
    assertThat(bondPage()).isEqualTo(stored);
    assertThat(count("security_guarantees")).isEqualTo(2);

    JobId empty =
        process(
            "run_v5c",
            V5_ISIN,
            Map.of(
                "isin-details",
                bytes(
                    "{\"issuerName\": \"SAMPLE HOUSING FINANCE LIMITED\", \"secType\": \"-\","
                        + " \"formerNameOne\": null, \"cin\": \"N.A.\","
                        + " \"industry\": \"  \"}"),
                "redemptions",
                bytes("{\"redemptionType\": null, \"callOption\": {\"discount\": \"-\"}}")));

    assertThat(statusOf(empty)).isEqualTo("COMPLETED");
    assertThat(bondPage()).isEqualTo(stored);
    // A valid personal guarantor is stored but never logged (LLD 15.8)
    assertThat(output.getAll()).doesNotContain("Test Person One");
  }

  // I-JSON-20 (decision 0038): the set stores the terms; a later file of dashes erases none
  @Test
  void termsAreStoredAndNeverErased() {
    JobId job = process("run_t1", ISIN, samples());

    assertThat(statusOf(job)).isEqualTo("COMPLETED");
    Map<String, Object> terms = terms();
    assertThat(terms)
        .containsEntry("coupon_basis", "Fixed Interest")
        .containsEntry("coupon_rate_text", "8.94%")
        .containsEntry(
            "interest_frequency_text",
            "PAYABLE ANNUALLY ON 10-JUN-20, 10-JUN-21 AND SO ON TILL REDEMPTION.")
        .containsEntry("perpetual_in_nature", "No")
        .containsEntry("coupon_reset_text", null)
        .containsEntry("day_count_convention", null)
        .containsEntry("redemption_premium", null);
    assertThat(terms.get("instrument_description")).isNotNull();

    JobId dashes =
        process(
            "run_t2",
            ISIN,
            Map.of(
                "coupon-details",
                bytes(
                    "{\"coupensVo\": {\"couponDetails\": {\"couponType\": \"Simple\","
                        + " \"couponBasis\": \"-\","
                        + " \"interestPaymentFrequency\": \"N.A.\", \"couponRate\": \" \"}}}")));

    assertThat(statusOf(dashes)).isEqualTo("COMPLETED");
    assertThat(terms()).isEqualTo(terms);
  }

  private Map<String, Object> terms() {
    return jdbc.sql(
            """
            SELECT coupon_basis, coupon_rate_text, coupon_reset_text, interest_frequency_text,
                   day_count_convention, step_up_available, step_down_available,
                   redemption_premium, perpetual_in_nature, instrument_description
            FROM securities_data.securities WHERE isin = :isin
            """)
        .param("isin", ISIN)
        .query()
        .singleRow();
  }

  // I-JSON-13 (decision 0022): guarantee dedupe across files and jobs; the all-null entry stores
  // nothing; one differing value appends
  @Test
  void guaranteesAreAppendOnlyAndDeduplicated() {
    String entry =
        "{\"guaranteedBy\": \"SAMPLE HOLDINGS LIMITED\", \"guaranteeNature\": \"Corporate\","
            + " \"otherDetails\": null, \"guaranteePercent\": 100.0}";
    byte[] file = guaranteeFile(entry + ", " + ALL_NULL_GUARANTEE);

    JobId first =
        process("run_g1", V5_ISIN, Map.of("instrument-details", file, "credit-ratings", file));

    assertThat(statusOf(first)).isEqualTo("COMPLETED");
    assertThat(count("security_guarantees")).isOne();
    process("run_g2", V5_ISIN, Map.of("instrument-details", file));
    assertThat(count("security_guarantees")).isOne();
    JobId changed =
        process(
            "run_g3",
            V5_ISIN,
            Map.of("instrument-details", guaranteeFile(entry.replace("100.0", "75"))));
    assertThat(countsOf(changed).get("collectionEntriesAppended").asInt()).isOne();
    assertThat(count("security_guarantees")).isEqualTo(2);
    process("run_g4", V5_ISIN, Map.of("instrument-details", guaranteeFile(ALL_NULL_GUARANTEE)));
    assertThat(count("security_guarantees")).isEqualTo(2);
  }

  // I-JSON-13 (LLD 16): a guarantor name in an invalid field is never served by the job routes
  @Test
  void invalidGuarantorValuesAreNotServedByTheJobErrorRoutes(CapturedOutput output)
      throws Exception {
    JobId job =
        process(
            "run_g5",
            V5_ISIN,
            Map.of(
                "instrument-details",
                guaranteeFile(
                    "{\"guaranteedBy\": {\"name\": \"Ramesh Kumar Sharma\"},"
                        + " \"guaranteeNature\": \"Personal\", \"otherDetails\": null,"
                        + " \"guaranteePercent\": \"abc\"}")));

    assertThat(statusOf(job)).isEqualTo("COMPLETED_WITH_ERRORS");
    MockMvc http = MockMvcBuilders.webAppContextSetup(context).build();
    for (String route :
        List.of(
            "/v1/processing-jobs/" + job.value(),
            "/v1/processing-jobs/" + job.value() + "/errors")) {
      String body = http.perform(get(route)).andReturn().getResponse().getContentAsString();
      JsonNode root = JSON.readTree(body);
      JsonNode errors = root.has("errors") ? root.get("errors") : root.get("items");
      JsonNode by = errorAt(errors, ".guaranteedBy");
      JsonNode percent = errorAt(errors, ".guaranteePercent");

      assertThat(body).doesNotContain("Ramesh").doesNotContain("Sharma");
      assertThat(by.get("code").asString()).isEqualTo("INVALID_TYPE");
      assertThat(by.has("rawValue")).isFalse();
      assertThat(by.get("rawValueTruncated").asBoolean()).isFalse();
      assertThat(percent.get("rawValue").asString()).isEqualTo("abc");
    }
    assertThat(count("security_guarantees")).isOne();
    assertThat(output.getAll()).doesNotContain("Ramesh").doesNotContain("Sharma");
  }

  private static JsonNode errorAt(JsonNode errors, String pathSuffix) {
    for (JsonNode error : errors) {
      if (error.get("path").asString().endsWith(pathSuffix)) {
        return error;
      }
    }
    throw new AssertionError("No error at " + pathSuffix + " in " + errors);
  }

  private static byte[] guaranteeFile(String entries) {
    return bytes(
        "{\"instrumentsVo\": {\"creditEnhancement\": {\"guaranteeDetails\": [" + entries + "]}}}");
  }

  private Map<String, Object> bondPage() {
    return jdbc.sql(
            """
            SELECT security_name, former_issuer_name_1, former_issuer_name_2, former_issuer_name_3,
                   issuer_cin, issuer_nature, industry_macro, industry_sector, industry,
                   industry_basic, issue_mode, tax_free, income_tax_section,
                   subscription_opening_date, subscription_scheduled_closing_date,
                   subscription_actual_closing_date, guarantee_status, redemption_type,
                   defaulted_redemption, call_option_dates, call_option_deadline,
                   call_option_notice, call_option_price_basis, put_option_dates,
                   put_option_deadline, put_option_notice, put_option_price_basis, updated_at,
                   field_sources::text AS field_sources
            FROM securities_data.securities WHERE isin = :isin
            """)
        .param("isin", V5_ISIN)
        .query()
        .singleRow();
  }

  private JobId process(String runId, String isin, Map<String, byte[]> files) {
    return process(runId, isin, files, Set.of());
  }

  /** Stores the files and their manifest, submits the run, and runs the worker until it ends. */
  private JobId process(
      String runId, String isin, Map<String, byte[]> files, Set<String> wrongChecksum) {
    JobId job = submit(runId, isin, files, wrongChecksum);
    Set<String> terminal = Set.of("COMPLETED", "COMPLETED_WITH_ERRORS", "FAILED");
    pump.until(() -> terminal.contains(statusOf(job)));
    return job;
  }

  private JobId submit(
      String runId, String isin, Map<String, byte[]> files, Set<String> wrongChecksum) {
    Map<String, Object> submission = SubmissionEvents.nsdl(runId, isin);
    List<Map<String, Object>> listed = new ArrayList<>();
    files.forEach(
        (suffix, content) -> {
          String key = "runs/" + runId + "/raw/" + suffix + "/1/" + isin + "_" + suffix + ".json";
          put(key, content);
          Map<String, Object> file = new LinkedHashMap<>();
          file.put("job_id", suffix);
          file.put("bucket", SOURCE_BUCKET);
          file.put("key", key);
          file.put("format", "json");
          file.put("sha256", wrongChecksum.contains(suffix) ? "0".repeat(64) : sha256(content));
          file.put("size_bytes", content.length);
          listed.add(file);
        });
    put("runs/" + runId + "/manifest.json", manifestOf(submission, listed));
    return admitSubmission.admit(SubmissionEvents.submissionOf(submission), submission).jobId();
  }

  /** Returns the manifest the fetch service would write for the submission. */
  private static byte[] manifestOf(
      Map<String, Object> submission, List<Map<String, Object>> files) {
    @SuppressWarnings("unchecked")
    Map<String, Object> data = new LinkedHashMap<>((Map<String, Object>) submission.get("data"));
    data.remove("manifest");
    data.put("files", files);
    Map<String, Object> manifest = new LinkedHashMap<>(submission);
    manifest.put("data", data);
    return JSON.writeValueAsBytes(manifest);
  }

  private String statusOf(JobId job) {
    return jdbc.sql("SELECT status FROM data_processing.ingestion_requests WHERE id = :id")
        .param("id", job.value())
        .query(String.class)
        .single();
  }

  private JsonNode countsOf(JobId job) {
    return JSON.readTree(
        jdbc.sql("SELECT counts::text FROM data_processing.ingestion_requests WHERE id = :id")
            .param("id", job.value())
            .query(String.class)
            .single());
  }

  private long errorCount(JobId job) {
    return jdbc.sql("SELECT error_count FROM data_processing.ingestion_requests WHERE id = :id")
        .param("id", job.value())
        .query(Long.class)
        .single();
  }

  private String canonicalKeyOf(JobId job) {
    return jdbc.sql(
            "SELECT canonical_object_key FROM data_processing.processing_runs"
                + " WHERE ingestion_request_id = :id")
        .param("id", job.value())
        .query(String.class)
        .single();
  }

  private Map<String, Object> security() {
    return jdbc.sql(
            """
            SELECT issuer_name, coupon_type, coupon_rate_value, redemption_date, collateral_status,
                   asset_coverage_basis, asset_coverage_value, asset_coverage_unit,
                   total_issue_size, seniority_repayment, field_sources::text AS field_sources,
                   updated_at
            FROM securities_data.securities WHERE isin = :isin
            """)
        .param("isin", ISIN)
        .query()
        .singleRow();
  }

  /** Returns the security without what a coupon-type change may touch. */
  private static Map<String, Object> withoutCouponType(Map<String, Object> security) {
    Map<String, Object> rest = new LinkedHashMap<>(security);
    rest.remove("coupon_type");
    rest.remove("updated_at");
    JsonNode sources = JSON.readTree((String) Objects.requireNonNull(rest.get("field_sources")));
    ((ObjectNode) sources).remove("couponType");
    rest.put("field_sources", sources);
    return rest;
  }

  private Map<String, Object> summary() {
    return jdbc.sql(
            "SELECT * FROM securities_data.security_daily_market_summaries WHERE isin = :isin")
        .param("isin", ISIN)
        .query()
        .singleRow();
  }

  private String source(String field) {
    return jdbc.sql(
            "SELECT field_sources -> :field ->> 'sourceRequestId'"
                + " FROM securities_data.securities WHERE isin = :isin")
        .param("field", field)
        .param("isin", ISIN)
        .query(String.class)
        .single();
  }

  private long count(String table) {
    return jdbc.sql("SELECT count(*) FROM securities_data." + table).query(Long.class).single();
  }

  private static Instant updatedAt(Map<String, Object> security) {
    return ((Timestamp) Objects.requireNonNull(security.get("updated_at"))).toInstant();
  }

  static Map<String, byte[]> samples() {
    return samples(ISIN);
  }

  private static Map<String, byte[]> samples(String isin) {
    Map<String, byte[]> files = new LinkedHashMap<>();
    SAMPLES.forEach(suffix -> files.put(suffix, sample(isin, suffix)));
    return files;
  }

  private static byte[] coupon(String type) {
    return bytes("{\"coupensVo\": {\"couponDetails\": {\"couponType\": \"" + type + "\"}}}");
  }

  private static byte[] bytes(String json) {
    return json.getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] sample(String suffix) {
    return sample(ISIN, suffix);
  }

  private static byte[] sample(String isin, String suffix) {
    String name = "/fixtures/nsdl/" + isin + "_" + suffix + ".json";
    try (InputStream in = NsdlProcessingIT.class.getResourceAsStream(name)) {
      if (in == null) {
        throw new IllegalStateException("Missing sample " + name);
      }
      return in.readAllBytes();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String sha256(byte[] content) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static void put(String key, byte[] content) {
    S3.putObject(request -> request.bucket(SOURCE_BUCKET).key(key), RequestBody.fromBytes(content));
  }
}
