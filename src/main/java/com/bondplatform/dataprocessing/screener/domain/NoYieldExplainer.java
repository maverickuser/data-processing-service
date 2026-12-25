package com.bondplatform.dataprocessing.screener.domain;

/** Words why a bond has no yield (LLD section 29, decision 0039). */
@FunctionalInterface
public interface NoYieldExplainer {

  /**
   * Returns the sentence shown to investors.
   *
   * @param facts the stored data of a bond without a yield
   * @return the sentence, never {@code null}; the reason's fallback when nothing more specific is
   *     proven
   */
  String explain(NoYieldFacts facts);
}
