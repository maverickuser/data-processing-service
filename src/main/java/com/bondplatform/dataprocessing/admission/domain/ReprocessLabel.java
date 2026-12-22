package com.bondplatform.dataprocessing.admission.domain;

import com.bondplatform.dataprocessing.shared.domain.JobId;
import java.util.regex.Pattern;

/**
 * The owner's name for one reprocess run, part of every identity the run gives a job (LLD section
 * 25.3). Its form is restricted so that it can never change the shape of those identities.
 *
 * @param value 1 to 40 characters of {@code a-z}, {@code 0-9} and {@code -}
 */
public record ReprocessLabel(String value) {

  private static final Pattern FORM = Pattern.compile("[a-z0-9-]{1,40}");

  /** Rejects a label outside its form; the message never repeats the value. */
  public ReprocessLabel {
    if (!FORM.matcher(value).matches()) {
      throw new IllegalArgumentException("A label is 1 to 40 characters of a-z, 0-9 and -");
    }
  }

  /** Returns the idempotency key of the job readmitting {@code original} under this label. */
  public String idempotencyKeyFor(JobId original) {
    return keyPrefix() + original;
  }

  /** Returns the start shared by the idempotency keys of every job this label admits. */
  public String keyPrefix() {
    return "reprocess:" + value + ":";
  }

  /** Returns the event {@code id} of the job readmitting {@code original} under this label. */
  public String eventIdFor(JobId original) {
    return "urn:bond-platform:reprocess:" + value + ":" + original;
  }
}
