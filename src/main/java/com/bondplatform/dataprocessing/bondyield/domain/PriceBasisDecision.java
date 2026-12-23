package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One bond's price basis decision with the evidence it was made from (LLD sections 26.4 and 26.5,
 * the columns of {@code security_price_bases}). Only the pairs of section 26.4 occur: {@code CLEAN}
 * with any source, {@code DIRTY} with {@code SOURCE} or {@code INFERRED}, {@code ACCRETED} with
 * {@code INFERRED}.
 *
 * @param basis how the bond's close is quoted
 * @param source what decided it
 * @param evidenceThrough the bond's latest BSE trade date the decision read, or {@code null} for
 *     the provisional {@link #cleanDefault()} that no evidence was read for
 * @param sourceCleanDays the reported-price days that voted clean, 0 or more
 * @param sourceDirtyDays the reported-price days that voted dirty, 0 or more
 * @param inferredPoints the points of the price-path fit, 0 or more
 * @param inferredSlope the fit's slope {@code β}, 4 decimal places at most, or {@code null}
 * @param inferredSlopeError its standard error {@code σβ}, 0 or more, 4 decimal places at most, or
 *     {@code null}
 */
public record PriceBasisDecision(
    PriceBasis basis,
    PriceBasisSource source,
    @Nullable LocalDate evidenceThrough,
    int sourceCleanDays,
    int sourceDirtyDays,
    int inferredPoints,
    @Nullable BigDecimal inferredSlope,
    @Nullable BigDecimal inferredSlopeError) {

  private static final int EVIDENCE_SCALE = 4;

  private static final PriceBasisDecision CLEAN_DEFAULT =
      new PriceBasisDecision(PriceBasis.CLEAN, PriceBasisSource.DEFAULT, null, 0, 0, 0, null, null);

  /**
   * Checks the pairs of section 26.4 and the column checks of migration V17.
   *
   * @throws IllegalArgumentException for a pair section 26.4 never gives, a negative count, or a
   *     slope or error that the stored columns refuse
   */
  public PriceBasisDecision {
    Objects.requireNonNull(basis, "basis");
    Objects.requireNonNull(source, "source");
    require(
        switch (basis) {
          case CLEAN -> true;
          case DIRTY -> source != PriceBasisSource.DEFAULT;
          case ACCRETED -> source == PriceBasisSource.INFERRED;
        },
        "basis and source");
    require(sourceCleanDays >= 0 && sourceDirtyDays >= 0 && inferredPoints >= 0, "counts");
    require(inferredSlope == null || inferredSlope.scale() <= EVIDENCE_SCALE, "slope");
    require(
        inferredSlopeError == null
            || (inferredSlopeError.signum() >= 0 && inferredSlopeError.scale() <= EVIDENCE_SCALE),
        "slope error");
  }

  /**
   * Returns {@code CLEAN}, {@code DEFAULT} without evidence: the decision of a bond no evidence was
   * read for, which every record takes until the review of section 26.6 is wired (task D-2b2).
   *
   * @return the decision
   */
  public static PriceBasisDecision cleanDefault() {
    return CLEAN_DEFAULT;
  }

  /**
   * Tells whether another decision has the same basis.
   *
   * @param other the other decision
   * @return whether the bases are equal
   */
  public boolean basisEquals(PriceBasisDecision other) {
    return basis == other.basis;
  }

  /**
   * Tells whether another decision has the same source.
   *
   * @param other the other decision
   * @return whether the sources are equal
   */
  public boolean sourceEquals(PriceBasisDecision other) {
    return source == other.source;
  }

  /**
   * Tells whether another decision read the same evidence: the same date, counts, slope and error,
   * numbers compared by value.
   *
   * @param other the other decision
   * @return whether the evidence is equal
   */
  public boolean evidenceEquals(PriceBasisDecision other) {
    return Objects.equals(evidenceThrough, other.evidenceThrough)
        && sourceCleanDays == other.sourceCleanDays
        && sourceDirtyDays == other.sourceDirtyDays
        && inferredPoints == other.inferredPoints
        && sameValue(inferredSlope, other.inferredSlope)
        && sameValue(inferredSlopeError, other.inferredSlopeError);
  }

  private static boolean sameValue(@Nullable BigDecimal left, @Nullable BigDecimal right) {
    return left == null ? right == null : right != null && left.compareTo(right) == 0;
  }

  private static void require(boolean holds, String what) {
    if (!holds) {
      throw new IllegalArgumentException("Invalid price basis decision: " + what);
    }
  }
}
