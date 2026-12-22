package com.bondplatform.dataprocessing.admission.domain;

/** What the reprocess command did with one ordering group (LLD section 25.2). */
public enum ReadmissionOutcome {

  /** Its candidate was admitted again as a new job. */
  ADMITTED,

  /** A job with this label's key exists for its candidate and has not failed; nothing admitted. */
  ALREADY_ADMITTED,

  /** A job with this label's key exists for its candidate and failed; nothing admitted. */
  PREVIOUSLY_FAILED,

  /** It has no candidate, or its candidate must not be admitted again. */
  SKIPPED
}
