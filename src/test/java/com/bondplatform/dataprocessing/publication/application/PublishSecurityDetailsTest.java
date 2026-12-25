package com.bondplatform.dataprocessing.publication.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.job.application.JobCompletion;
import com.bondplatform.dataprocessing.job.domain.ClaimedJob;
import com.bondplatform.dataprocessing.job.domain.JobOutcome;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.publication.domain.CashFlow;
import com.bondplatform.dataprocessing.publication.domain.CouponSource;
import com.bondplatform.dataprocessing.publication.domain.Guarantee;
import com.bondplatform.dataprocessing.publication.domain.JsonFileCounts;
import com.bondplatform.dataprocessing.publication.domain.Listing;
import com.bondplatform.dataprocessing.publication.domain.LockedSecurity;
import com.bondplatform.dataprocessing.publication.domain.SecurityCollections;
import com.bondplatform.dataprocessing.publication.domain.SecurityDetails;
import com.bondplatform.dataprocessing.publication.domain.SecurityEntry;
import com.bondplatform.dataprocessing.publication.domain.SecurityScalars;
import com.bondplatform.dataprocessing.publication.domain.SecurityValue;
import com.bondplatform.dataprocessing.publication.domain.SourceReference;
import com.bondplatform.dataprocessing.publication.domain.StoredCoupon;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.shared.domain.Percent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;

class PublishSecurityDetailsTest {

  private static final Instant NOW = Instant.parse("2026-10-05T10:00:00.123456789Z");
  private static final Instant STORED_NOW = Instant.parse("2026-10-05T10:00:00.123456Z");
  private static final Isin ISIN = Isin.of("INE831R08076");
  private static final SourceReference SOURCE =
      new SourceReference(
          JobId.parse("0b6f0a52-6b1e-4d0c-9f43-2f3a5d1c7e10"),
          "INE831R08076_isin-details.json",
          "$.issuerName");
  private static final JsonFileCounts FILES = new JsonFileCounts(6, 6, 0, 0);

  private final SecurityRepository securities = mock(SecurityRepository.class);
  private final SecurityCollectionRepository collections = mock(SecurityCollectionRepository.class);
  private final SecurityYieldRecomputer yields = mock(SecurityYieldRecomputer.class);
  private final JobCompletion completion = mock(JobCompletion.class);
  private final ClaimedJob job = mock(ClaimedJob.class, RETURNS_DEEP_STUBS);
  private final PublishSecurityDetails publish =
      new PublishSecurityDetails(
          securities, collections, yields, completion, Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void storesOnlyChangedFieldsAppendsEntriesThenFinishesJob() {
    SecurityDetails details =
        details(
            new SecurityScalars(
                Map.of(
                    "issuerName", field("Acme Finance"),
                    "couponType", field("Simple")),
                Set.of("assetCoverage")),
            new SecurityCollections(
                List.of(
                    new SecurityEntry<>(
                        ISIN,
                        new CashFlow(
                            CashFlow.SourceCategory.SCHEDULE,
                            "Interest",
                            null,
                            null,
                            null,
                            null,
                            null),
                        SOURCE)),
                List.of(new SecurityEntry<>(ISIN, new Listing("NSE", null), SOURCE)),
                List.of(),
                List.of()));
    when(securities.lockValues(ISIN))
        .thenReturn(Map.of("couponType", new SecurityValue.Text("Simple")));
    when(collections.appendCashFlows(any(), any())).thenReturn(1);
    when(collections.appendListings(any(), any())).thenReturn(0);

    JobOutcome outcome = publish.publish(job, details, FILES, JobStatus.COMPLETED, 0).outcome();

    InOrder order = inOrder(securities, collections, yields, completion);
    order.verify(securities).insertMissing(List.of(ISIN), STORED_NOW);
    order.verify(securities).lockValues(ISIN);
    order
        .verify(securities)
        .applyChanges(
            ISIN, new SecurityScalars(Map.of("issuerName", field("Acme Finance"))), STORED_NOW);
    order.verify(collections).appendCashFlows(details.collections().cashFlows(), STORED_NOW);
    order.verify(yields).recomputeFor(ISIN, STORED_NOW);
    order.verify(completion).complete(job, outcome);
    assertThat(outcome).isEqualTo(FILES.outcome(JobStatus.COMPLETED, 1, 1, 0));
  }

  // I-JSON-13: guarantees are appended with the other collections and counted as entries
  @Test
  void appendsGuaranteesAndCountsThem() {
    SecurityEntry<Guarantee> guarantee =
        new SecurityEntry<>(ISIN, new Guarantee("Acme Ltd", "Corporate", null, null), SOURCE);
    SecurityDetails details =
        details(
            new SecurityScalars(Map.of()),
            new SecurityCollections(
                List.of(), List.of(), List.of(), List.of(), List.of(guarantee)));
    when(securities.lockValues(ISIN)).thenReturn(Map.of());
    when(collections.appendGuarantees(any(), any())).thenReturn(1);

    JobOutcome outcome = publish.publish(job, details, FILES, JobStatus.COMPLETED, 0).outcome();

    verify(collections).appendGuarantees(List.of(guarantee), STORED_NOW);
    assertThat(outcome).isEqualTo(FILES.outcome(JobStatus.COMPLETED, 0, 1, 0));
    verify(yields, never()).recomputeFor(any(), any());
  }

  // The status is decided by the caller: unchanged valid data still completes, with zero changes
  @Test
  void identicalDataChangesNothingAndStillCompletes() {
    SecurityDetails details =
        details(
            new SecurityScalars(Map.of("couponType", field("Simple"))),
            new SecurityCollections(List.of(), List.of(), List.of(), List.of()));
    when(securities.lockValues(ISIN))
        .thenReturn(Map.of("couponType", new SecurityValue.Text("Simple")));

    JobOutcome outcome = publish.publish(job, details, FILES, JobStatus.COMPLETED, 0).outcome();

    verify(securities).applyChanges(ISIN, new SecurityScalars(Map.of()), STORED_NOW);
    assertThat(outcome).isEqualTo(FILES.outcome(JobStatus.COMPLETED, 0, 0, 0));
    verify(completion).complete(job, outcome);
  }

  // U-COUPON-05
  @Test
  void couponRateIsNotStoredOverBhavcopyRate() {
    SecurityDetails details =
        details(
            new SecurityScalars(Map.of("couponRate", rate("8.76"), "couponType", field("Simple"))),
            new SecurityCollections(List.of(), List.of(), List.of(), List.of()));
    when(securities.lock(List.of(ISIN)))
        .thenReturn(
            Map.of(
                ISIN,
                locked(
                    new StoredCoupon(
                        Percent.parse("8.8"),
                        CouponSource.BSE_BHAVCOPY,
                        LocalDate.of(2026, 10, 1)))));

    publish.publish(job, details, FILES, JobStatus.COMPLETED, 0);

    verify(securities)
        .applyChanges(ISIN, new SecurityScalars(Map.of("couponType", field("Simple"))), STORED_NOW);
  }

  // U-COUPON-05
  @Test
  void couponRateIsStoredOverAnNsdlRateOrNone() {
    SecurityDetails details =
        details(
            new SecurityScalars(Map.of("couponRate", rate("8.76"))),
            new SecurityCollections(List.of(), List.of(), List.of(), List.of()));
    when(securities.lock(List.of(ISIN)))
        .thenReturn(
            Map.of(ISIN, locked(new StoredCoupon(Percent.parse("8"), CouponSource.NSDL, null))));

    publish.publish(job, details, FILES, JobStatus.COMPLETED, 0);
    when(securities.lock(List.of(ISIN))).thenReturn(Map.of());
    publish.publish(job, details, FILES, JobStatus.COMPLETED, 0);

    verify(securities, times(2))
        .applyChanges(ISIN, new SecurityScalars(Map.of("couponRate", rate("8.76"))), STORED_NOW);
  }

  @Test
  void requestWithoutCouponRateDoesNotReadTheStoredCoupon() {
    SecurityDetails details =
        details(
            new SecurityScalars(Map.of("couponType", field("Simple"))),
            new SecurityCollections(List.of(), List.of(), List.of(), List.of()));

    publish.publish(job, details, FILES, JobStatus.COMPLETED, 0);

    verify(securities, never()).lock(any());
  }

  @Test
  void failedRequestPublishesNothingAndFinishesJob() {
    SecurityDetails details =
        details(
            new SecurityScalars(Map.of()),
            new SecurityCollections(List.of(), List.of(), List.of(), List.of()));
    JsonFileCounts files = new JsonFileCounts(2, 1, 1, 3);

    PublishedDetails published = publish.publish(job, details, files, JobStatus.FAILED, 4);
    JobOutcome outcome = published.outcome();

    verifyNoInteractions(securities, collections, yields);
    assertThat(published.yields()).isEqualTo(YieldWrite.NONE);
    assertThat(outcome).isEqualTo(files.outcome(JobStatus.FAILED, 0, 0, 4));
    verify(completion).complete(job, outcome);
  }

  @BeforeEach
  void recomputeWritesNothing() {
    when(yields.recomputeFor(any(), any())).thenReturn(YieldCounts.none());
  }

  // U-YLD-10: an appended cash flow of either category recomputes once, in the transaction
  @ParameterizedTest
  @ValueSource(strings = {"SCHEDULE", "INTEREST"})
  void appendedCashFlowOfEitherCategoryRecomputesOnce(String category) {
    SecurityDetails details =
        details(
            new SecurityScalars(Map.of()),
            new SecurityCollections(
                List.of(
                    new SecurityEntry<>(
                        ISIN,
                        new CashFlow(
                            CashFlow.SourceCategory.valueOf(category),
                            "Interest",
                            null,
                            null,
                            null,
                            null,
                            null),
                        SOURCE)),
                List.of(),
                List.of(),
                List.of()));
    when(collections.appendCashFlows(any(), any())).thenReturn(1);
    when(yields.recomputeFor(ISIN, STORED_NOW))
        .thenReturn(YieldCounts.of(List.of("AVAILABLE", "NO_PRICE")));

    PublishedDetails published = publish.publish(job, details, FILES, JobStatus.COMPLETED, 0);

    verify(yields, times(1)).recomputeFor(ISIN, STORED_NOW);
    assertThat(published.yields().counts().total()).isEqualTo(2);
  }

  // U-YLD-10: the four fields AC-2 names
  @ParameterizedTest
  @ValueSource(strings = {"allotmentDate", "redemptionDate", "originalFaceValue", "couponRate"})
  void changedYieldFieldRecomputesOnce(String name) {
    SecurityScalars.Field changed =
        switch (name) {
          case "originalFaceValue" ->
              new SecurityScalars.Field(new SecurityValue.Decimal(new BigDecimal("1000")), SOURCE);
          case "couponRate" -> rate("8.76");
          default ->
              new SecurityScalars.Field(new SecurityValue.Date(LocalDate.of(2030, 1, 1)), SOURCE);
        };
    SecurityDetails details =
        details(
            new SecurityScalars(Map.of(name, changed)),
            new SecurityCollections(List.of(), List.of(), List.of(), List.of()));
    when(securities.lock(List.of(ISIN))).thenReturn(Map.of());

    publish.publish(job, details, FILES, JobStatus.COMPLETED, 0);

    InOrder order = inOrder(securities, yields, completion);
    order.verify(securities).lockValues(ISIN);
    order.verify(yields).recomputeFor(ISIN, STORED_NOW);
    order.verify(completion).complete(any(), any());
    verify(yields, times(1)).recomputeFor(ISIN, STORED_NOW);
  }

  // U-YLD-74: a change of only a coupon term field or couponType recomputes the bond
  @ParameterizedTest
  @ValueSource(
      strings = {
        "couponType",
        "couponBasis",
        "couponRateText",
        "couponResetText",
        "interestFrequencyText",
        "dayCountConvention",
        "stepUpAvailable",
        "stepDownAvailable",
        "redemptionPremium",
        "perpetualInNature",
        "instrumentDescription",
        "redemptionType"
      })
  void changedCouponTermRecomputesOnce(String name) {
    SecurityDetails details =
        details(
            new SecurityScalars(Map.of(name, field("new"))),
            new SecurityCollections(List.of(), List.of(), List.of(), List.of()));
    when(securities.lockValues(ISIN)).thenReturn(Map.of(name, new SecurityValue.Text("old")));

    publish.publish(job, details, FILES, JobStatus.COMPLETED, 0);

    verify(yields, times(1)).recomputeFor(ISIN, STORED_NOW);
  }

  // U-YLD-10: nothing that is no yield input recomputes, nor an identical request
  @Test
  void otherChangeIdenticalRequestAndListingDoNotRecompute() {
    SecurityDetails other =
        details(
            new SecurityScalars(Map.of("issuerName", field("Acme Finance"))),
            new SecurityCollections(
                List.of(),
                List.of(new SecurityEntry<>(ISIN, new Listing("NSE", null), SOURCE)),
                List.of(),
                List.of()));
    when(collections.appendListings(any(), any())).thenReturn(1);
    publish.publish(job, other, FILES, JobStatus.COMPLETED, 0);

    SecurityDetails identical =
        details(
            new SecurityScalars(Map.of("allotmentDate", dateField())),
            new SecurityCollections(List.of(), List.of(), List.of(), List.of()));
    when(securities.lockValues(ISIN))
        .thenReturn(Map.of("allotmentDate", new SecurityValue.Date(LocalDate.of(2030, 1, 1))));
    publish.publish(job, identical, FILES, JobStatus.COMPLETED, 0);

    verifyNoInteractions(yields);
  }

  // U-YLD-10: a failure of the recompute fails the publication, and nothing is completed
  @Test
  void failedRecomputeFailsThePublicationBeforeTheJobIsFinished() {
    SecurityDetails details =
        details(
            new SecurityScalars(Map.of("allotmentDate", dateField())),
            new SecurityCollections(List.of(), List.of(), List.of(), List.of()));
    when(yields.recomputeFor(any(), any())).thenThrow(new IllegalStateException("database"));

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> publish.publish(job, details, FILES, JobStatus.COMPLETED, 0))
        .isInstanceOf(IllegalStateException.class);

    verifyNoInteractions(completion);
  }

  private static SecurityScalars.Field dateField() {
    return new SecurityScalars.Field(new SecurityValue.Date(LocalDate.of(2030, 1, 1)), SOURCE);
  }

  private static SecurityDetails details(SecurityScalars scalars, SecurityCollections collections) {
    return new SecurityDetails(ISIN, scalars, collections);
  }

  private static SecurityScalars.Field field(String text) {
    return new SecurityScalars.Field(new SecurityValue.Text(text), SOURCE);
  }

  private static SecurityScalars.Field rate(String value) {
    return new SecurityScalars.Field(
        new SecurityValue.Percentage(Percent.parse(value)),
        new SourceReference(SOURCE.jobId(), "INE831R08076_coupon-details.json", "$.coupensVo"));
  }

  private static LockedSecurity locked(StoredCoupon coupon) {
    return new LockedSecurity(coupon, 1, null, true, true, true);
  }
}
