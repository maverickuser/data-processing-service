package com.bondplatform.dataprocessing.screener.application;

/**
 * The {@code pageToken} of a screener list request was not issued for its parameters, was changed,
 * or holds a malformed position (LLD section 20.7); the controller answers it with a {@code 400}
 * problem naming the parameter. The message never holds the token or any of its text.
 */
public class InvalidPageTokenException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** The detail safe to show the caller. */
  public static final String DETAIL = "The pageToken is not valid.";

  /** Creates the exception with {@link #DETAIL} as its message. */
  public InvalidPageTokenException() {
    super(DETAIL);
  }
}
