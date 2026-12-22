package com.bondplatform.dataprocessing.admission.application;

import com.bondplatform.dataprocessing.admission.domain.ReadmissionOutcome;

/**
 * How many ordering groups a reprocess run left with each outcome (LLD section 25.5).
 *
 * @param admitted groups whose candidate was admitted again
 * @param alreadyAdmitted groups whose candidate this label had already admitted
 * @param previouslyFailed groups whose job of this label failed
 * @param skipped groups left alone
 */
public record ReadmissionCounts(
    int admitted, int alreadyAdmitted, int previouslyFailed, int skipped) {

  /** No group yet. */
  public static final ReadmissionCounts NONE = new ReadmissionCounts(0, 0, 0, 0);

  /** Returns these counts with one more group of the given outcome. */
  public ReadmissionCounts plus(ReadmissionOutcome outcome) {
    return switch (outcome) {
      case ADMITTED ->
          new ReadmissionCounts(admitted + 1, alreadyAdmitted, previouslyFailed, skipped);
      case ALREADY_ADMITTED ->
          new ReadmissionCounts(admitted, alreadyAdmitted + 1, previouslyFailed, skipped);
      case PREVIOUSLY_FAILED ->
          new ReadmissionCounts(admitted, alreadyAdmitted, previouslyFailed + 1, skipped);
      case SKIPPED ->
          new ReadmissionCounts(admitted, alreadyAdmitted, previouslyFailed, skipped + 1);
    };
  }
}
