package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import org.jspecify.annotations.Nullable;

/**
 * What one batch of the one-off recompute did (LLD section 24.8).
 *
 * @param done whether every bond with a BSE summary after the starting point has been recomputed
 * @param nextIsin the last ISIN committed, to resume from, or {@code null} when none was and the
 *     batch started from the beginning
 * @param isins the number of bonds committed in this batch
 * @param summaries the number of records written in this batch
 * @param counts the records written per headline outcome
 */
public record RecomputeProgress(
    boolean done, @Nullable Isin nextIsin, int isins, int summaries, YieldCounts counts) {}
