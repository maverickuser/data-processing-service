package com.bondplatform.dataprocessing.screener.domain;

/**
 * The {@code C} collation of LLD sections 20.6 and 20.7: strings compare by Unicode code point,
 * which differs from {@link String#compareTo} only for characters outside the Basic Multilingual
 * Plane. Comparing allocates nothing.
 */
final class CodePointOrder {

  private CodePointOrder() {}

  /**
   * Compares two strings by code point; a string that is a prefix of the other comes first.
   *
   * @param left the first string
   * @param right the second string
   * @return a negative number, zero, or a positive number as {@code left} sorts before, equal to,
   *     or after {@code right}
   */
  static int compare(String left, String right) {
    int leftIndex = 0;
    int rightIndex = 0;
    while (leftIndex < left.length() && rightIndex < right.length()) {
      int leftCodePoint = left.codePointAt(leftIndex);
      int rightCodePoint = right.codePointAt(rightIndex);
      if (leftCodePoint != rightCodePoint) {
        return Integer.compare(leftCodePoint, rightCodePoint);
      }
      leftIndex += Character.charCount(leftCodePoint);
      rightIndex += Character.charCount(rightCodePoint);
    }
    return Boolean.compare(leftIndex < left.length(), rightIndex < right.length());
  }
}
