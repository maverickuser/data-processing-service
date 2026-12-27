package com.bondplatform.dataprocessing.publication.application;

import com.bondplatform.dataprocessing.job.application.JobCompletion;
import com.bondplatform.dataprocessing.job.domain.ClaimedJob;
import com.bondplatform.dataprocessing.job.domain.JobOutcome;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.publication.domain.CouponPrecedence;
import com.bondplatform.dataprocessing.publication.domain.CouponSource;
import com.bondplatform.dataprocessing.publication.domain.JsonFileCounts;
import com.bondplatform.dataprocessing.publication.domain.LockedSecurity;
import com.bondplatform.dataprocessing.publication.domain.SecurityCollections;
import com.bondplatform.dataprocessing.publication.domain.SecurityDetails;
import com.bondplatform.dataprocessing.publication.domain.SecurityScalars;
import com.bondplatform.dataprocessing.publication.domain.SecurityValue;
import com.bondplatform.dataprocessing.publication.domain.StoredCoupon;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes a completely evaluated JSON request: the security's changed fields, its new collection
 * entries, and the job's outcome commit together, or nothing does (LLD sections 13.5 to 13.7).
 *
 * <p>In one transaction it creates the security if it has none, locks its row, stores only the
 * fields whose value differs from the stored one, appends the entries it does not already have,
 * recomputes the bond's stored yields when a yield input changed (LLD section 24.7, decision 0020),
 * and finishes the job. A request with identical data changes no row and no timestamp (I-JSON-02).
 * A security created here requests no details: the request being published is those details.
 *
 * <p>The request's coupon rate is the backup to the bhavcopy's (decision 0004): it is stored only
 * while no bhavcopy has supplied one. A rate that differs from a stored bhavcopy rate is logged as
 * a warning and not stored.
 */
public class PublishSecurityDetails {

  private static final Logger LOG = LoggerFactory.getLogger(PublishSecurityDetails.class);
  private static final String COUPON_RATE = "couponRate";

  /**
   * The fields whose change recomputes the yields (LLD section 24.7): the yield inputs, {@code
   * couponType} and the coupon term fields of section 28.1.
   */
  private static final Set<String> YIELD_FIELDS =
      Set.of(
          "allotmentDate",
          "redemptionDate",
          "originalFaceValue",
          COUPON_RATE,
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
          "redemptionType");

  private final SecurityRepository securities;
  private final SecurityCollectionRepository collections;
  private final SecurityYieldRecomputer yields;
  private final JobCompletion completion;
  private final Clock clock;

  /** Creates the use case. */
  public PublishSecurityDetails(
      SecurityRepository securities,
      SecurityCollectionRepository collections,
      SecurityYieldRecomputer yields,
      JobCompletion completion,
      Clock clock) {
    this.securities = securities;
    this.collections = collections;
    this.yields = yields;
    this.completion = completion;
    this.clock = clock;
  }

  /**
   * Stores the request's changes and finishes the job.
   *
   * @param job the attempt being finished
   * @param details the request's values after both stages
   * @param files how the request's files and fields fared in stage 1
   * @param status the request's status; {@code FAILED} publishes nothing
   * @param errorCount the errors the attempt recorded
   * @return the outcome the job was finished with and what the recompute wrote, for the caller's
   *     metric; returned once the transaction has committed
   * @throws IllegalStateException if the job is not running this attempt; nothing is stored
   */
  @Transactional
  public PublishedDetails publish(
      ClaimedJob job,
      SecurityDetails details,
      JsonFileCounts files,
      JobStatus status,
      int errorCount) {
    int fieldsChanged = 0;
    int entriesAppended = 0;
    YieldWrite written = YieldWrite.NONE;
    if (status != JobStatus.FAILED) {
      // PostgreSQL keeps microseconds, so a stored time reads back equal to this one.
      Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
      securities.insertMissing(List.of(details.isin()), now);
      Map<String, SecurityValue> stored = securities.lockValues(details.isin());
      SecurityScalars changes = withoutOverriddenCoupon(job, details).changesFrom(stored);
      securities.applyChanges(details.isin(), changes, now);
      fieldsChanged = changes.fields().size() + changes.cleared().size();
      int cashFlows = collections.appendCashFlows(details.collections().cashFlows(), now);
      entriesAppended = cashFlows + appendOthers(details.collections(), now);
      if (cashFlows > 0 || !Collections.disjoint(changes.fields().keySet(), YIELD_FIELDS)) {
        written = recomputeYields(details, now);
      }
    }
    JobOutcome outcome = files.outcome(status, fieldsChanged, entriesAppended, errorCount);
    completion.complete(job, outcome);
    return new PublishedDetails(outcome, written);
  }

  /** Returns the request's scalars without its coupon rate if a bhavcopy rate takes precedence. */
  private SecurityScalars withoutOverriddenCoupon(ClaimedJob job, SecurityDetails details) {
    SecurityScalars scalars = details.scalars();
    SecurityScalars.Field coupon = scalars.fields().get(COUPON_RATE);
    if (coupon == null || !(coupon.value() instanceof SecurityValue.Percentage rate)) {
      return scalars;
    }
    LockedSecurity locked = securities.lock(List.of(details.isin())).get(details.isin());
    StoredCoupon stored = locked == null ? StoredCoupon.NONE : locked.coupon();
    if (CouponPrecedence.disagrees(stored, CouponSource.NSDL, rate.value())) {
      LOG.warn(
          "Coupon rates differ, jobId={}, isin={}, nsdl={}, stored {}={}",
          job.job().id().value(),
          details.isin().value(),
          rate.value().value().toPlainString(),
          stored.source(),
          stored.rate() == null ? null : stored.rate().value().toPlainString());
    }
    return CouponPrecedence.securityDetailsMaySet(stored) ? scalars : scalars.without(COUPON_RATE);
  }

  /** Recomputes the bond's records inside the transaction, whose row lock is already held. */
  private YieldWrite recomputeYields(SecurityDetails details, Instant now) {
    Instant started = clock.instant();
    YieldCounts counts = yields.recomputeFor(details.isin(), now);
    return new YieldWrite(
        counts, Math.max(0, Duration.between(started, clock.instant()).toMillis()));
  }

  private int appendOthers(SecurityCollections entries, Instant now) {
    return collections.appendListings(entries.listings(), now)
        + collections.appendRatings(entries.ratings(), now)
        + collections.appendCollateralAssets(entries.collateralAssets(), now)
        + collections.appendGuarantees(entries.guarantees(), now);
  }
}
