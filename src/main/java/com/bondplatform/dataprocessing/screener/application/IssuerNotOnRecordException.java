package com.bondplatform.dataprocessing.screener.application;

/** An issuer volume series was asked for a bond with no issuer name on record (decision 0015). */
public class IssuerNotOnRecordException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a fixed message that quotes nothing. */
  public IssuerNotOnRecordException() {
    super("The bond has no issuer name on record");
  }
}
