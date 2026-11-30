package com.bondplatform.dataprocessing.screener.domain;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Optional;

/** The {@code order} parameter of LLD section 20.7. */
public enum SortOrder {
  /** {@code asc}: the smallest sort value first. */
  ASC("asc"),
  /** {@code desc}: the largest sort value first. */
  DESC("desc");

  private final String wireName;

  SortOrder(String wireName) {
    this.wireName = wireName;
  }

  /**
   * Returns the order with a wire name, matched exactly.
   *
   * @param wireName the parameter value, {@code asc} or {@code desc}
   * @return the order, or empty for any other value
   */
  public static Optional<SortOrder> forWireName(String wireName) {
    return Arrays.stream(values()).filter(order -> order.wireName.equals(wireName)).findFirst();
  }

  /** Returns the name used in requests, {@code asc} or {@code desc}. */
  public String wireName() {
    return wireName;
  }

  /**
   * Applies this order to an ascending comparator of known values.
   *
   * @param ascending the ascending order
   * @param <T> the compared type
   * @return {@code ascending} for {@link #ASC}, its reverse for {@link #DESC}
   */
  <T> Comparator<T> apply(Comparator<T> ascending) {
    return this == ASC ? ascending : ascending.reversed();
  }
}
