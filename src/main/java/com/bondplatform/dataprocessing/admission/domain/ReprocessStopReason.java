package com.bondplatform.dataprocessing.admission.domain;

/** Why a reprocess invocation stopped before its last ordering group (LLD sections 25.3, 25.5). */
public enum ReprocessStopReason {

  /** The invocation's time budget was spent; the next invocation continues at once. */
  TIME_BUDGET,

  /** The catch-up delivery reached its send or time cap with events still pending. */
  CATCH_UP_LIMIT,

  /** A group's admission lock was not granted in time; that group was rolled back. */
  LOCK_TIMEOUT,

  /** A temporary database failure rolled back the group in progress. */
  DATABASE_ERROR,

  /** A send failed, after a group's commit or during the catch-up; its event stays pending. */
  SEND_FAILED
}
