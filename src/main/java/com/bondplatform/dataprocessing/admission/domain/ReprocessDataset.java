package com.bondplatform.dataprocessing.admission.domain;

import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;

/** A dataset whose stored jobs the reprocess command admits again (LLD section 25.2). */
public enum ReprocessDataset {

  /** BSE debt bhavcopies, in {@code trade-date:} groups. */
  BSE("urn:bond-platform:dataset:bse-debt-trades"),

  /** NSDL security details, in {@code isin:} groups. */
  NSDL("urn:bond-platform:dataset:nsdl-security");

  private final String urn;

  ReprocessDataset(String urn) {
    this.urn = urn;
  }

  /** Returns the dataset's URN, the only dataset whose jobs a run with this value reads. */
  public DatasetUrn urn() {
    return new DatasetUrn(urn);
  }
}
