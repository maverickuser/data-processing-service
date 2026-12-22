package com.bondplatform.dataprocessing.job.domain;

import com.bondplatform.dataprocessing.contract.domain.ContractId;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A stored job with what admitting its submission again needs (LLD section 25.3): its manifest
 * reference, its run, its submitted event and the source contract it was processed under.
 *
 * @param inputsJson the submission's inputs, as JSON
 * @param submissionEvent the whole submitted event as parsed JSON; unmodifiable
 * @param sourceContract the source contract version pinned at its admission
 * @param acceptanceSequence its place in acceptance order; later is larger
 * @param submittedAt when it was accepted
 */
public record StoredSubmission(
    JobId id,
    DatasetUrn dataset,
    String subject,
    OrderingGroup orderingGroup,
    String eventSource,
    String runId,
    String inputsJson,
    ManifestLocation manifest,
    String datasetFingerprint,
    Map<String, Object> submissionEvent,
    ContractId sourceContract,
    long acceptanceSequence,
    Instant submittedAt) {

  /** Keeps an unmodifiable copy of the event; JSON nulls inside it are allowed. */
  public StoredSubmission {
    submissionEvent = Collections.unmodifiableMap(new LinkedHashMap<>(submissionEvent));
  }
}
