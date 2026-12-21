package com.bondplatform.dataprocessing.publication.application;

import com.bondplatform.dataprocessing.job.domain.JobOutcome;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;

/**
 * What {@link PublishSecurityDetails#publish} returns once its transaction has committed.
 *
 * @param outcome the outcome the job was finished with
 * @param yields what the recompute wrote, {@link YieldWrite#NONE} when no yield input changed
 */
public record PublishedDetails(JobOutcome outcome, YieldWrite yields) {}
