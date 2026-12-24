package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.publication.application.PriceBasisReviewer;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The reported-trades publication's price-basis review (LLD sections 26.5 and 26.6): reads the
 * stored inputs of the locked bonds and reviews those with a BSE summary. The file writes no yield
 * record of its own, so a basis change recomputes every stored summary of the bond, the file's
 * trade date included. Runs only in the publication's transaction. Stateless.
 */
public class ReviewReportedTradeBases implements PriceBasisReviewer {

  private final BondYieldInputs inputs;
  private final ReviewPriceBases review;
  private final Clock clock;

  /** Creates the reviewer. */
  public ReviewReportedTradeBases(BondYieldInputs inputs, ReviewPriceBases review, Clock clock) {
    this.inputs = inputs;
    this.review = review;
    this.clock = clock;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public YieldWrite reviewFor(List<Isin> isins, Instant now) {
    final Instant started = clock.instant();
    if (isins.isEmpty()) {
      return YieldWrite.NONE;
    }
    PriceBasisReview reviewed = review.review(isins, inputs.inputsFor(isins), Set.of(), now);
    long millis = Math.max(0, Duration.between(started, clock.instant()).toMillis());
    return new YieldWrite(reviewed.written(), millis);
  }
}
