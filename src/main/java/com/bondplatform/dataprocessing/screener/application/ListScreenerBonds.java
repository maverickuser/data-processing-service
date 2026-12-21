package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.review.domain.PageToken;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroup;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroupKey;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBondMatcher;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerPage;
import com.bondplatform.dataprocessing.screener.domain.ScreenerPosition;
import com.bondplatform.dataprocessing.screener.domain.ScreenerPosition.AfterBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerPosition.AfterGroup;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import com.bondplatform.dataprocessing.screener.domain.SortOrder;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Answers {@code GET /v1/screener/bonds} (LLD section 20.7) over the execution environment's copy:
 * one keyset page of rows, of issuer groups ({@code groupBy=issuer}), or of one group's rows
 * ({@code group=<groupKey>}), and the token of the next page.
 *
 * <p>A token is a {@link PageToken} whose scope is the hashed canonical parameters ({@link
 * ScreenerListScope}) and whose position is a {@link StampedPosition}. Every token issued is at
 * most {@link PageToken#MAX_LENGTH} characters: within an expansion the row position leaves out the
 * issuer name, which the group key fixes, and when the last item's position would still make the
 * token too long the page ends at the last item whose token fits, so the next page starts there.
 */
public class ListScreenerBonds {

  private final ScreenerCopyHolder holder;

  /** Creates the use case over the environment's holder. */
  public ListScreenerBonds(ScreenerCopyHolder holder) {
    this.holder = holder;
  }

  /**
   * Returns one page of the list.
   *
   * @param filters the request's filters
   * @param sort the request's sort
   * @param order the request's order, its default already applied
   * @param period the request's volume period
   * @param groupByIssuer whether the list holds one row per issuer ({@code groupBy=issuer})
   * @param group the group whose rows the list is restricted to, or {@code null}; never together
   *     with {@code groupByIssuer}
   * @param pageToken the previous page's {@code nextToken}, or {@code null} for the first page
   * @return the page with the serving copy's dates and the next page's token
   * @throws InvalidPageTokenException if the token was not issued for these parameters, was
   *     changed, or holds a malformed position
   * @throws ScreenerCopyUnavailableException when the copy is due and its load fails
   * @throws IllegalStateException if no item of a full page has a position that fits a token
   */
  public ScreenerBondList list(
      ScreenerFilters filters,
      ScreenerSort sort,
      SortOrder order,
      VolumePeriod period,
      boolean groupByIssuer,
      @Nullable IssuerGroupKey group,
      @Nullable String pageToken) {
    if (groupByIssuer && group != null) {
      throw new IllegalArgumentException("A group is expanded only without groupBy");
    }
    String scope = ScreenerListScope.of(filters, sort, order, period, groupByIssuer, group);
    String after = pageToken == null ? null : afterText(pageToken, scope);
    // Every part of the token is checked before the copy is read, so a refused token loads nothing
    AfterGroup afterGroup =
        after == null || !groupByIssuer
            ? null
            : valid(ScreenerPosition.decodeAfterGroup(after, sort));
    AfterBond afterBond = after == null || groupByIssuer ? null : afterBond(after, sort, group);
    ScreenerCopy copy = holder.current().copy();
    Predicate<ScreenerBond> matcher = new ScreenerBondMatcher(filters, copy.asOfDate());
    Page page;
    if (groupByIssuer) {
      ScreenerPage groups =
          ScreenerPage.ofGroups(copy.rows(), matcher, sort, order, period, afterGroup);
      page = new Page(List.of(), groups.groups(), groups.next() != null);
    } else {
      AfterBond position = afterBond;
      Predicate<ScreenerBond> rows = group == null ? matcher : matcher.and(group::matches);
      ScreenerPage items = ScreenerPage.ofRows(copy.rows(), rows, sort, order, period, position);
      page = new Page(items.items(), null, items.next() != null);
    }
    return page.withFittingToken(copy, scope, sort, period, group);
  }

  private static String afterText(String pageToken, String scope) {
    return valid(PageToken.decode(pageToken, scope).flatMap(StampedPosition::decode)).position();
  }

  /** Reads a row position; within an expansion its issuer name is the group's. */
  private static AfterBond afterBond(
      String text, ScreenerSort sort, @Nullable IssuerGroupKey group) {
    AfterBond read = valid(ScreenerPosition.decodeAfterBond(text, sort));
    return group == null || sort != ScreenerSort.ISSUER
        ? read
        : withIssuerName(read, group.issuerName());
  }

  private static AfterBond withIssuerName(AfterBond position, @Nullable String issuerName) {
    return new AfterBond(
        position.sort(),
        position.leadNotch(),
        position.couponRate(),
        position.redemptionDate(),
        position.closePrice(),
        position.shownYield(),
        issuerName,
        position.volume(),
        position.isin());
  }

  private static <T> T valid(Optional<T> decoded) {
    return decoded.orElseThrow(() -> new InvalidPageTokenException());
  }

  /** A selected page before its token is built; {@code more} when items follow its last one. */
  private record Page(List<ScreenerBond> items, @Nullable List<IssuerGroup> groups, boolean more) {

    /** Ends the page at its last item whose next-page token fits, and builds that token. */
    ScreenerBondList withFittingToken(
        ScreenerCopy copy,
        String scope,
        ScreenerSort sort,
        VolumePeriod period,
        @Nullable IssuerGroupKey group) {
      int count = groups == null ? items.size() : groups.size();
      if (!more) {
        return list(copy, period, count, null);
      }
      for (int last = count - 1; last >= 0; last--) {
        ScreenerPosition position =
            groups == null
                ? rowPosition(items.get(last), sort, period, group)
                : AfterGroup.after(groups.get(last), sort);
        String token =
            new PageToken(
                    scope,
                    new StampedPosition(copy.anchorDate(), copy.asOfDate(), position.encode())
                        .encode())
                .encode();
        if (token.length() <= PageToken.MAX_LENGTH) {
          return list(copy, period, last + 1, token);
        }
      }
      throw new IllegalStateException("No item of the page has a position that fits a page token");
    }

    private static AfterBond rowPosition(
        ScreenerBond row, ScreenerSort sort, VolumePeriod period, @Nullable IssuerGroupKey group) {
      AfterBond position = AfterBond.after(row, sort, period);
      return group == null ? position : withIssuerName(position, null);
    }

    private ScreenerBondList list(
        ScreenerCopy copy, VolumePeriod period, int count, @Nullable String nextToken) {
      return new ScreenerBondList(
          copy.anchorDate(),
          copy.asOfDate(),
          period,
          groups == null ? items.subList(0, count) : List.of(),
          groups == null ? null : groups.subList(0, count),
          nextToken);
    }
  }
}
