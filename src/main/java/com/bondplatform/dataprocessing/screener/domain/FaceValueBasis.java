package com.bondplatform.dataprocessing.screener.domain;

/** Which rule of LLD section 20.12 gave a bond's outstanding face value (decision 0016). */
public enum FaceValueBasis {
  /** The last partial redemption due on or before the as-of date set it to its new face value. */
  PARTIAL_REDEMPTION,
  /** A full redemption due on or before the as-of date of a matured bond repaid it all: 0. */
  FULL_REDEMPTION,
  /** No partial redemption is due yet, so it is the stored original face value. */
  ORIGINAL_FACE_VALUE,
  /** The face value of the bond's latest BSE trade summary. */
  LAST_TRADE
}
