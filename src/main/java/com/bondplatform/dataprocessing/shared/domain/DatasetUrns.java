package com.bondplatform.dataprocessing.shared.domain;

/**
 * The dataset URNs this service knows (LLD sections 2.1 and 26.1), written once so that admission,
 * the contract checks, the pipeline and the job counts name the same text.
 */
public final class DatasetUrns {

  /** BSE's daily debt bhavcopy ({@code fgroup}). */
  public static final String BSE_DEBT_TRADES = "urn:bond-platform:dataset:bse-debt-trades";

  /** BSE's reported over-the-counter trades ({@code icdm}, decision 0027). */
  public static final String BSE_ICDM_TRADES = "urn:bond-platform:dataset:bse-icdm-trades";

  /** NSDL's details of one security. */
  public static final String NSDL_SECURITY = "urn:bond-platform:dataset:nsdl-security";

  private DatasetUrns() {}
}
