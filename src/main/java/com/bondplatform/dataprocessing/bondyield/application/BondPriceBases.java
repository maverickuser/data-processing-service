package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;

/**
 * Where each bond's price basis decision is kept, and the relabel of its records (LLD sections 26.5
 * and 26.6). Every method runs inside the caller's transaction; a failing statement reaches the
 * caller as the persistence layer's exception.
 */
public interface BondPriceBases {

  /**
   * Reads the stored decisions of the listed bonds in one statement by key.
   *
   * @param isins the bonds; duplicates are read once
   * @return the stored decision of each listed bond that has one
   */
  Map<Isin, PriceBasisDecision> decisionsFor(Collection<Isin> isins);

  /**
   * Inserts each decision, or replaces the bond's stored one, in one batch in ISIN order.
   *
   * @param decisions the decisions per bond, each with its {@code evidenceThrough}
   * @param decidedAt the time stored as {@code decided_at}
   * @throws IllegalArgumentException if a decision has no {@code evidenceThrough} (the provisional
   *     {@link PriceBasisDecision#cleanDefault()} is never stored)
   */
  void upsert(Map<Isin, PriceBasisDecision> decisions, Instant decidedAt);

  /**
   * Sets the source of the bond's BSE records of the decision's basis that name another source;
   * changes no figure.
   *
   * @param isin the bond
   * @param decision the decision in force
   * @param computedAt the time stored as {@code computed_at} in every relabelled record
   * @return the records relabelled
   */
  int relabel(Isin isin, PriceBasisDecision decision, Instant computedAt);
}
