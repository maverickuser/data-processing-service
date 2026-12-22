package com.bondplatform.dataprocessing.admission.application;

import com.bondplatform.dataprocessing.admission.domain.ReprocessStopReason;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import org.jspecify.annotations.Nullable;

/**
 * What one reprocess invocation did (LLD section 25.5).
 *
 * @param done whether every group of the dataset was handled
 * @param nextGroup the last group known committed, to resume after; {@code null} when done, or when
 *     no group is committed yet and the run started at the first group
 * @param stopReason why it stopped early; {@code null} exactly when {@code done}
 * @param counts how many groups had each outcome
 * @param unsent how many events of groups it committed it could not send
 * @param delivered how many events its catch-up delivered
 */
public record ReadmissionBatch(
    boolean done,
    @Nullable OrderingGroup nextGroup,
    @Nullable ReprocessStopReason stopReason,
    ReadmissionCounts counts,
    int unsent,
    int delivered) {

  /** Rejects a batch whose stop reason does not match {@code done}. */
  public ReadmissionBatch {
    if (done == (stopReason != null)) {
      throw new IllegalArgumentException("A batch has a stop reason exactly when it is not done");
    }
  }
}
