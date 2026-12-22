package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.Collection;
import java.util.Comparator;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Where one bond stands in the flat screener list for a request's filters and sort (LLD section
 * 20.14, decision 0025), for the site's Previous and Next. It agrees with the list because it uses
 * the list's matcher and comparator, without sorting.
 *
 * @param position the bond's 1-based place among the matching rows in comparator order, or {@code
 *     null} when the bond does not match the filters
 * @param total the number of matching rows, the count the list pages through
 * @param previous the matching row just before the bond, or {@code null} at the first place or when
 *     the bond does not match
 * @param next the matching row just after the bond, or {@code null} at the last place or when the
 *     bond does not match
 */
public record BondPosition(
    @Nullable Integer position,
    int total,
    @Nullable ScreenerBond previous,
    @Nullable ScreenerBond next) {

  /**
   * Checks the counts and that a bond without a position has no neighbours.
   *
   * @throws IllegalArgumentException if {@code total} is negative, {@code position} is outside 1 to
   *     {@code total}, or a neighbour is given without a position
   */
  public BondPosition {
    if (total < 0) {
      throw new IllegalArgumentException("A total is never negative");
    }
    if (position == null && (previous != null || next != null)) {
      throw new IllegalArgumentException("A bond outside the list has no neighbours");
    }
    if (position != null && (position < 1 || position > total)) {
      throw new IllegalArgumentException("A position lies between 1 and the total");
    }
  }

  /**
   * Places a bond among the copy's rows. One lookup finds the bond, then one pass over the rows
   * counts and compares: {@code O(n)} comparisons, no sort, nothing allocated per row.
   *
   * @param rows the copy's rows, each ISIN once, in any order
   * @param matcher the list's {@link ScreenerBondMatcher} for the request's filters
   * @param comparator the list's comparator for the request's sort, order and volume period ({@link
   *     ScreenerSort#comparator}), a total order that ends on the ISIN
   * @param isin the bond to place
   * @return the bond's position, the matching total and its neighbours; when the bond does not
   *     match, the total with a {@code null} position and neighbours
   * @throws IllegalArgumentException if no row has {@code isin}
   */
  public static BondPosition of(
      Collection<ScreenerBond> rows,
      Predicate<ScreenerBond> matcher,
      Comparator<ScreenerBond> comparator,
      Isin isin) {
    ScreenerBond bond = find(rows, isin);
    boolean bondMatches = matcher.test(bond);
    int total = 0;
    int before = 0;
    ScreenerBond previous = null;
    ScreenerBond next = null;
    for (ScreenerBond row : rows) {
      if (!matcher.test(row)) {
        continue;
      }
      total++;
      if (!bondMatches) {
        continue;
      }
      int placed = comparator.compare(row, bond);
      if (placed < 0) {
        before++;
        if (previous == null || comparator.compare(row, previous) > 0) {
          previous = row;
        }
      } else if (placed > 0 && (next == null || comparator.compare(row, next) < 0)) {
        next = row;
      }
    }
    if (!bondMatches) {
      return new BondPosition(null, total, null, null);
    }
    return new BondPosition(before + 1, total, previous, next);
  }

  private static ScreenerBond find(Collection<ScreenerBond> rows, Isin isin) {
    for (ScreenerBond row : rows) {
      if (row.isin().equals(isin)) {
        return row;
      }
    }
    throw new IllegalArgumentException("The bond to place is not among the rows");
  }
}
