package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.screener.domain.ScreenerPosition.AfterBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerPosition.AfterGroup;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * One page of the screener list (LLD section 20.7): up to {@link #SIZE} rows, or up to {@link
 * #SIZE} issuer groups, and where it ended when more follow. A page is chosen by keyset over the
 * copy's rows: the matching rows or groups that the sort's comparator puts strictly after the
 * previous page's position, never an offset.
 *
 * @param items the rows in sort order; empty in group mode
 * @param groups the groups in sort order in group mode, otherwise {@code null}
 * @param next the position after the last row or group when more follow, otherwise {@code null}
 */
public record ScreenerPage(
    List<ScreenerBond> items, @Nullable List<IssuerGroup> groups, @Nullable ScreenerPosition next) {

  /** Rows or groups per page. */
  public static final int SIZE = 50;

  /** Keeps unmodifiable copies of the lists. */
  public ScreenerPage {
    items = List.copyOf(items);
    groups = groups == null ? null : List.copyOf(groups);
  }

  /**
   * Selects a page of rows. For a group expansion ({@code group=<groupKey>}), {@code matcher} also
   * requires {@link IssuerGroupKey#matches}.
   *
   * @param rows the copy's rows, in any order
   * @param matcher the request's filters
   * @param sort the request's sort
   * @param order the request's order
   * @param period the request's volume period
   * @param after the previous page's position, or {@code null} for the first page
   * @return the first {@link #SIZE} matching rows after {@code after} in comparator order
   * @throws IllegalArgumentException if {@code after} belongs to another sort
   */
  public static ScreenerPage ofRows(
      Collection<ScreenerBond> rows,
      Predicate<ScreenerBond> matcher,
      ScreenerSort sort,
      SortOrder order,
      VolumePeriod period,
      @Nullable AfterBond after) {
    requireSort(after, sort);
    Comparator<BondSortKey> comparator = sort.keyComparator(order, period);
    List<ScreenerBond> candidates = new ArrayList<>();
    for (ScreenerBond row : rows) {
      if (matcher.test(row) && (after == null || comparator.compare(row, after) > 0)) {
        candidates.add(row);
      }
    }
    List<ScreenerBond> shown = firstPage(candidates, comparator);
    ScreenerPosition next =
        candidates.size() > SIZE ? AfterBond.after(shown.getLast(), sort, period) : null;
    return new ScreenerPage(shown, null, next);
  }

  /**
   * Selects a page of issuer groups ({@code groupBy=issuer}). Each group aggregates every matching
   * row of its issuer, whichever page the group falls on.
   *
   * @param rows the copy's rows, in any order
   * @param matcher the request's filters
   * @param sort the request's sort
   * @param order the request's order
   * @param period the request's volume period, summed per group
   * @param after the previous page's position, or {@code null} for the first page
   * @return the first {@link #SIZE} groups after {@code after} in group comparator order, with
   *     empty {@code items}
   * @throws IllegalArgumentException if {@code after} belongs to another sort
   */
  public static ScreenerPage ofGroups(
      Collection<ScreenerBond> rows,
      Predicate<ScreenerBond> matcher,
      ScreenerSort sort,
      SortOrder order,
      VolumePeriod period,
      @Nullable AfterGroup after) {
    requireSort(after, sort);
    List<ScreenerBond> matching = new ArrayList<>();
    for (ScreenerBond row : rows) {
      if (matcher.test(row)) {
        matching.add(row);
      }
    }
    Comparator<GroupSortKey> comparator = sort.groupKeyComparator(order);
    List<IssuerGroup> candidates = new ArrayList<>();
    for (IssuerGroup group : IssuerGroup.groupByIssuer(matching, period)) {
      if (after == null || comparator.compare(group, after) > 0) {
        candidates.add(group);
      }
    }
    List<IssuerGroup> shown = firstPage(candidates, comparator);
    ScreenerPosition next =
        candidates.size() > SIZE ? AfterGroup.after(shown.getLast(), sort) : null;
    return new ScreenerPage(List.of(), shown, next);
  }

  private static void requireSort(@Nullable ScreenerPosition after, ScreenerSort sort) {
    if (after != null && after.sort() != sort) {
      throw new IllegalArgumentException("A page position must belong to the requested sort");
    }
  }

  private static <T> List<T> firstPage(List<T> candidates, Comparator<? super T> comparator) {
    candidates.sort(comparator);
    return candidates.subList(0, Math.min(SIZE, candidates.size()));
  }
}
