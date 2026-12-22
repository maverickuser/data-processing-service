package com.bondplatform.dataprocessing.screener.application;

import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.ANCHOR;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.AS_OF;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.copy;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.isin;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.mixedRows;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.review.domain.PageToken;
import com.bondplatform.dataprocessing.screener.application.ScreenerRows.SettableHolder;
import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.CouponRange;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroup;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroupKey;
import com.bondplatform.dataprocessing.screener.domain.IssuerType;
import com.bondplatform.dataprocessing.screener.domain.MaturityRange;
import com.bondplatform.dataprocessing.screener.domain.PriceRange;
import com.bondplatform.dataprocessing.screener.domain.RatingAgencyGroup;
import com.bondplatform.dataprocessing.screener.domain.RatingGrade;
import com.bondplatform.dataprocessing.screener.domain.RepaymentPriority;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBondMatcher;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerPage;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import com.bondplatform.dataprocessing.screener.domain.SortOrder;
import com.bondplatform.dataprocessing.screener.domain.Structure;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * Test case U-SCR-04: paging the screener list through {@link ListScreenerBonds} with real page
 * tokens (LLD section 20.7): every row or group once in comparator order for the 12 sort × order
 * combinations and group mode, continuity across a refresh, the scope check, the copy stamp, and
 * the 1,024-character token cap with issuer names of the maximum length.
 */
class ListScreenerBondsTest {

  private static final VolumePeriod PERIOD = VolumePeriod.ONE_MONTH;

  /** 256 characters, each three UTF-8 bytes: the longest issuer filter value, non-ASCII. */
  private static final String DEVANAGARI_256 = "अ".repeat(ScreenerFilters.MAX_ISSUER_LENGTH);

  private static final ScreenerFilters NOT_AAA =
      new ScreenerFilters(
          null,
          Set.of(),
          Set.of(RatingGrade.AA, RatingGrade.BELOW_BBB, RatingGrade.DEFAULT, RatingGrade.UNRATED),
          Set.of(),
          CouponRange.WHOLE,
          MaturityRange.WHOLE,
          true,
          Set.of(),
          Set.of(),
          Set.of(),
          Set.of(),
          Set.of(),
          false,
          PriceRange.WHOLE,
          false,
          Set.of(),
          false,
          Set.of(),
          Set.of());

  private final List<ScreenerBond> rows = mixedRows(0, 1_234, 20261130L);
  private final SettableHolder holder = new SettableHolder(copy(rows));
  private final ListScreenerBonds useCase = new ListScreenerBonds(holder);

  static Stream<Arguments> sortsAndOrders() {
    return Stream.of(ScreenerSort.values())
        .flatMap(sort -> Stream.of(SortOrder.values()).map(order -> Arguments.of(sort, order)));
  }

  @ParameterizedTest
  @MethodSource("sortsAndOrders")
  void walkingRowPagesReturnsEveryMatchingRowOnceInComparatorOrder(
      ScreenerSort sort, SortOrder order) {
    List<ScreenerBond> expected = matching(rows, NOT_AAA, row -> true);
    expected.sort(sort.comparator(order, PERIOD));

    List<ScreenerBondList> pages = walk(NOT_AAA, sort, order, false, null);

    assertThat(pages.stream().flatMap(page -> page.items().stream()).toList())
        .containsExactlyElementsOf(expected);
    assertThat(pages).hasSizeGreaterThan(2);
    pages.forEach(page -> assertThat(page.groups()).isNull());
  }

  @ParameterizedTest
  @MethodSource("sortsAndOrders")
  void walkingGroupPagesReturnsEveryGroupOnceInComparatorOrder(ScreenerSort sort, SortOrder order) {
    List<IssuerGroup> expected =
        new ArrayList<>(IssuerGroup.groupByIssuer(matching(rows, NOT_AAA, row -> true), PERIOD));
    expected.sort(sort.groupComparator(order));

    List<ScreenerBondList> pages = walk(NOT_AAA, sort, order, true, null);

    assertThat(pages.stream().flatMap(page -> groupsOf(page).stream()).toList())
        .containsExactlyElementsOf(expected);
    assertThat(pages).hasSizeGreaterThan(2);
    pages.forEach(page -> assertThat(page.items()).isEmpty());
  }

  @ParameterizedTest
  @MethodSource("sortsAndOrders")
  void walkingAnExpansionReturnsTheGroupsRowsOnce(ScreenerSort sort, SortOrder order) {
    List<ScreenerBond> expansionRows = new ArrayList<>(rows);
    for (int i = 0; i < 130; i++) {
      expansionRows.add(row(isin(5_000 + i), DEVANAGARI_256, null, "7", null, null, i % 3));
    }
    holder.serve(copy(expansionRows));
    IssuerGroupKey key = new IssuerGroupKey(DEVANAGARI_256);
    List<ScreenerBond> expected = matching(expansionRows, ScreenerFilters.NONE, key::matches);
    expected.sort(sort.comparator(order, PERIOD));

    List<ScreenerBondList> pages = walk(ScreenerFilters.NONE, sort, order, false, key);

    assertThat(pages.stream().flatMap(page -> page.items().stream()).toList())
        .containsExactlyElementsOf(expected);
    // The issuer name is left out of the row position, so every page is full
    assertThat(pages).hasSize(3);
    assertThat(pages.get(1).items()).hasSize(ScreenerPage.SIZE);
  }

  @ParameterizedTest
  @EnumSource(ScreenerSort.class)
  void keepsEveryTokenWithinTheCapWhenIssuerNamesHaveTheMaximumLength(ScreenerSort sort) {
    List<ScreenerBond> longNamed = new ArrayList<>();
    for (int i = 0; i < 400; i++) {
      // 256 characters: three-byte ones, which make the token too long, or supplementary ones
      // (four bytes, two chars), which fit; every other name is short, so pages end early
      String tail = i % 3 == 0 ? "𝔅".repeat(126) + "x" : DEVANAGARI_256.substring(3);
      String name = String.format("%03d", i) + (i % 2 == 0 ? "" : tail);
      longNamed.add(row(isin(i), name, "CRISIL AA", null, null, null, i % 5));
    }
    holder.serve(copy(longNamed));
    for (boolean grouped : new boolean[] {false, true}) {
      for (SortOrder order : SortOrder.values()) {
        List<ScreenerBondList> pages = walk(ScreenerFilters.NONE, sort, order, grouped, null);
        boolean endedEarly =
            pages.stream()
                .anyMatch(
                    page ->
                        page.nextToken() != null
                            && (grouped ? groupsOf(page).size() : page.items().size())
                                < ScreenerPage.SIZE);
        // Group positions always hold the name, row positions only for sort=issuer; in ascending
        // order a page boundary falls on a name that does not fit
        if (order == SortOrder.ASC) {
          assertThat(endedEarly).isEqualTo(grouped || sort == ScreenerSort.ISSUER);
        }

        if (grouped) {
          List<IssuerGroup> expected =
              new ArrayList<>(IssuerGroup.groupByIssuer(longNamed, PERIOD));
          expected.sort(sort.groupComparator(order));
          assertThat(pages.stream().flatMap(page -> groupsOf(page).stream()).toList())
              .containsExactlyElementsOf(expected);
        } else {
          List<ScreenerBond> expected = new ArrayList<>(longNamed);
          expected.sort(sort.comparator(order, PERIOD));
          assertThat(pages.stream().flatMap(page -> page.items().stream()).toList())
              .containsExactlyElementsOf(expected);
        }
      }
    }
  }

  @Test
  void endsThePageEarlyAtTheLastGroupWhoseTokenFits() {
    List<ScreenerBond> named = new ArrayList<>();
    for (int i = 0; i < 60; i++) {
      // Issuer order puts the long names, which do not fit a token, at the end of page 1
      String name = i < 45 ? String.format("A%02d", i) : "B" + i + DEVANAGARI_256.substring(3);
      named.add(row(isin(i), name, null, null, null, null, 0));
    }
    holder.serve(copy(named));

    ScreenerBondList first =
        useCase.list(
            ScreenerFilters.NONE, ScreenerSort.ISSUER, SortOrder.ASC, PERIOD, true, null, null);

    assertThat(groupsOf(first)).hasSize(45);
    assertThat(groupsOf(first).getLast().issuerName()).isEqualTo("A44");
    assertThat(first.nextToken()).isNotNull().hasSizeLessThanOrEqualTo(PageToken.MAX_LENGTH);
  }

  @Test
  void anAsciiIssuerNameOfTheMaximumLengthFitsWithoutEndingThePageEarly() {
    List<ScreenerBond> named = new ArrayList<>();
    for (int i = 0; i < 60; i++) {
      named.add(
          row(isin(i), String.format("%03d", i) + "X".repeat(253), null, null, null, null, 0));
    }
    holder.serve(copy(named));

    ScreenerBondList first =
        useCase.list(
            ScreenerFilters.NONE, ScreenerSort.ISSUER, SortOrder.ASC, PERIOD, true, null, null);

    assertThat(groupsOf(first)).hasSize(ScreenerPage.SIZE);
    assertThat(first.nextToken()).isNotNull();
  }

  @ParameterizedTest
  @MethodSource("lastNameLengths")
  void issuesTokenOfExactlyTheCapButNotOneCharacterMore(int lastNameLength, int expectedGroups) {
    List<ScreenerBond> named = new ArrayList<>();
    for (int i = 0; i < 60; i++) {
      String name = String.format("A%02d", i);
      // The 50th group's name makes its token exactly the cap long, or a little longer
      named.add(
          row(
              isin(i),
              i == 49 ? name + "X".repeat(lastNameLength - 3) : name,
              null,
              null,
              null,
              null,
              0));
    }
    holder.serve(copy(named));

    ScreenerBondList first =
        useCase.list(
            ScreenerFilters.NONE, ScreenerSort.ISSUER, SortOrder.ASC, PERIOD, true, null, null);

    assertThat(groupsOf(first)).hasSize(expectedGroups);
    assertThat(first.nextToken()).isNotNull().hasSizeLessThanOrEqualTo(PageToken.MAX_LENGTH);
  }

  static Stream<Arguments> lastNameLengths() {
    // Payload bytes: 50 of version and scope, 22 of stamp, 4 of name length; 755 bytes is the
    // longest payload whose token (Base64, a dot and 16 characters of check) has 1,024 characters
    return Stream.of(
        Arguments.of(679, ScreenerPage.SIZE), Arguments.of(682, ScreenerPage.SIZE - 1));
  }

  @Test
  void endsFullPageAfterItsFirstGroupWhenOnlyThatOneFits() {
    List<ScreenerBond> named = new ArrayList<>();
    named.add(row(isin(0), "A", null, null, null, null, 0));
    for (int i = 1; i < 50; i++) {
      named.add(
          row(isin(i), "B" + (100 + i) + DEVANAGARI_256.substring(4), null, null, null, null, 0));
    }
    for (int i = 50; i < 60; i++) {
      // Short names after the long ones, so the second page can end
      named.add(row(isin(i), "C" + i, null, null, null, null, 0));
    }
    holder.serve(copy(named));

    ScreenerBondList first =
        useCase.list(
            ScreenerFilters.NONE, ScreenerSort.ISSUER, SortOrder.ASC, PERIOD, true, null, null);
    ScreenerBondList second =
        useCase.list(
            ScreenerFilters.NONE,
            ScreenerSort.ISSUER,
            SortOrder.ASC,
            PERIOD,
            true,
            null,
            first.nextToken());

    assertThat(groupsOf(first)).extracting(IssuerGroup::issuerName).containsExactly("A");
    assertThat(first.nextToken()).isNotNull().hasSizeLessThanOrEqualTo(PageToken.MAX_LENGTH);
    assertThat(groupsOf(second)).hasSize(ScreenerPage.SIZE);
    assertThat(groupsOf(second).getFirst().issuerName()).startsWith("B101");
  }

  @Test
  void collisionShapedParametersHaveDifferentScopes() {
    ScreenerFilters joined = withIssuers(Set.of("a,b"));
    ScreenerFilters split = withIssuers(Set.of("a", "b"));
    ScreenerFilters smuggled = withIssuers(Set.of("a&ratingGrade=1,2:AA"));
    ScreenerFilters real =
        new ScreenerFilters(
            null,
            Set.of("a"),
            Set.of(RatingGrade.AA),
            Set.of(),
            CouponRange.WHOLE,
            MaturityRange.WHOLE,
            false,
            Set.of(),
            Set.of(),
            Set.of(),
            Set.of(),
            Set.of(),
            false,
            PriceRange.WHOLE,
            false,
            Set.of(),
            false,
            Set.of(),
            Set.of());

    assertThat(scopeOf(joined)).isNotEqualTo(scopeOf(split));
    assertThat(scopeOf(smuggled)).isNotEqualTo(scopeOf(real));
    assertThat(scopeOf(withQuery("a b"))).isNotEqualTo(scopeOf(withQuery("ab")));
  }

  @Test
  void queriesWithTheSameSearchWordsShareTheScope() {
    assertThat(scopeOf(withQuery("Foo"))).isEqualTo(scopeOf(withQuery("foo")));
    assertThat(scopeOf(withQuery("a  b"))).isEqualTo(scopeOf(withQuery("a b")));
    assertThat(scopeOf(withQuery("b" + Character.toString(0x00A0) + "A a")))
        .isEqualTo(scopeOf(withQuery("a b")));
    // Folded as regionMatches compares ignoring case: upper case, then lower case
    assertThat(scopeOf(withQuery("İΣ"))).isEqualTo(scopeOf(withQuery("iς")));
    assertThat(scopeOf(withQuery("foo"))).isNotEqualTo(scopeOf(withQuery("fooo")));
    assertThat(scopeOf(withQuery("foo"))).isNotEqualTo(scopeOf(ScreenerFilters.NONE));
  }

  @Test
  void queryFoldNeverMergesWordsTheMatcherTellsApart() {
    // A fold that merged these would let a token of one list page another (D12b review)
    assertThat(scopeOf(withQuery("ß"))).isNotEqualTo(scopeOf(withQuery("ss")));
    assertThat(scopeOf(withQuery("a-b"))).isNotEqualTo(scopeOf(withQuery("ab")));
    assertThat(scopeOf(withQuery("ﬀ"))).isNotEqualTo(scopeOf(withQuery("ff")));
  }

  /**
   * Property: every two Basic Multilingual Plane letters the scope folds together match each other
   * under the matcher (a row named by one is found by a query of the other), so a shared scope
   * never lists different rows.
   */
  @Test
  void everyCodePointPairTheScopeMergesTheMatcherMatchesAlike() {
    Map<String, List<String>> byScope = new HashMap<>();
    for (int point = 0x21; point < 0x10000; point++) {
      if (Character.isSurrogate((char) point)
          || Character.isWhitespace(point)
          || !Character.isLetter(point)) {
        continue;
      }
      String text = Character.toString(point);
      byScope.computeIfAbsent(scopeOf(withQuery(text)), scope -> new ArrayList<>()).add(text);
    }
    int merged = 0;
    for (List<String> letters : byScope.values()) {
      for (String a : letters) {
        for (String b : letters) {
          ScreenerBond named = row(isin(0), b, null, null, null, null, 0);
          assertThat(new ScreenerBondMatcher(withQuery(a), AS_OF).test(named))
              .as("U+%04X and U+%04X", a.codePointAt(0), b.codePointAt(0))
              .isTrue();
          merged += a.equals(b) ? 0 : 1;
        }
      }
    }
    assertThat(merged).as("the property saw merged pairs").isPositive();
  }

  @Test
  void tokenIssuedForOneSpellingOfTheQueryPagesAnother() {
    holder.serve(
        copy(
            IntStream.range(0, 120)
                .mapToObj(i -> row(isin(i), "Big Bank", null, "9", null, null, 0))
                .toList()));
    String token =
        useCase
            .list(
                withQuery("BANK  big"),
                ScreenerSort.RATING,
                SortOrder.ASC,
                PERIOD,
                false,
                null,
                null)
            .nextToken();

    ScreenerBondList second =
        useCase.list(
            withQuery("big bank"), ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null, token);

    assertThat(second.items()).hasSize(ScreenerPage.SIZE);
  }

  private static String scopeOf(ScreenerFilters filters) {
    return ScreenerListScope.of(filters, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null);
  }

  private static ScreenerFilters withIssuers(Set<String> issuers) {
    return new ScreenerFilters(
        null,
        issuers,
        Set.of(),
        Set.of(),
        CouponRange.WHOLE,
        MaturityRange.WHOLE,
        false,
        Set.of(),
        Set.of(),
        Set.of(),
        Set.of(),
        Set.of(),
        false,
        PriceRange.WHOLE,
        false,
        Set.of(),
        false,
        Set.of(),
        Set.of());
  }

  @Test
  void failsRatherThanIssueAnOversizedTokenWhenNoGroupOfFullPageFits() {
    List<ScreenerBond> named = new ArrayList<>();
    for (int i = 0; i < 60; i++) {
      named.add(row(isin(i), i + DEVANAGARI_256.substring(3), null, null, null, null, 0));
    }
    holder.serve(copy(named));

    assertThatThrownBy(
            () ->
                useCase.list(
                    ScreenerFilters.NONE,
                    ScreenerSort.ISSUER,
                    SortOrder.ASC,
                    PERIOD,
                    true,
                    null,
                    null))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void issuesNoTokenOnTheLastPageAndWhenRowsFillItExactly() {
    holder.serve(copy(mixedRows(0, 2 * ScreenerPage.SIZE, 7L)));
    ScreenerFilters all = includingMatured();

    ScreenerBondList first =
        useCase.list(all, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null, null);
    ScreenerBondList second =
        useCase.list(
            all, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null, first.nextToken());

    assertThat(first.items()).hasSize(ScreenerPage.SIZE);
    assertThat(first.nextToken()).isNotNull();
    assertThat(second.items()).hasSize(ScreenerPage.SIZE);
    assertThat(second.nextToken()).isNull();
  }

  @Test
  void continuesByPositionAcrossRefreshWithoutRepeatingOrShiftingUnchangedRows() {
    ScreenerFilters all = includingMatured();
    ScreenerBondList first =
        useCase.list(all, ScreenerSort.COUPON, SortOrder.DESC, PERIOD, false, null, null);
    // The refresh changes one row's coupon, drops one row and adds one, on new dates
    ScreenerBond changed = first.items().get(10);
    ScreenerBond dropped =
        rows.stream().filter(row -> !first.items().contains(row)).findFirst().orElseThrow();
    List<ScreenerBond> refreshed = new ArrayList<>(rows);
    refreshed.remove(dropped);
    refreshed.set(
        refreshed.indexOf(changed),
        row(changed.isin().value(), changed.issuerName(), null, "1", null, null, 0));
    refreshed.add(row(isin(9_999), "NEW", null, "2", null, null, 0));
    LocalDate newAnchor = ANCHOR.plusDays(3);
    holder.serve(
        new ScreenerCopy(
            refreshed, newAnchor, AS_OF.plusDays(1), Instant.parse("2026-12-01T03:00:00Z")));

    List<ScreenerBond> walked = new ArrayList<>(first.items());
    String token = first.nextToken();
    LocalDate latest = null;
    while (token != null) {
      ScreenerBondList page =
          useCase.list(all, ScreenerSort.COUPON, SortOrder.DESC, PERIOD, false, null, token);
      walked.addAll(page.items());
      latest = page.latestTradeDate();
      assertThat(page.asOfDate()).isEqualTo(AS_OF.plusDays(1));
      token = page.nextToken();
    }

    List<ScreenerBond> unchanged =
        rows.stream().filter(row -> !row.equals(changed) && !row.equals(dropped)).toList();
    List<ScreenerBond> expectedUnchanged = new ArrayList<>(unchanged);
    expectedUnchanged.sort(ScreenerSort.COUPON.comparator(SortOrder.DESC, PERIOD));
    assertThat(walked.stream().filter(unchanged::contains).toList())
        .containsExactlyElementsOf(expectedUnchanged);
    assertThat(walked).doesNotContain(dropped);
    assertThat(walked.stream().map(row -> row.isin().value())).contains(isin(9_999));
    assertThat(latest).isEqualTo(newAnchor);
  }

  @Test
  void theTokenCarriesTheIssuingCopysStamp() {
    ScreenerBondList first =
        useCase.list(NOT_AAA, ScreenerSort.PRICE, SortOrder.ASC, PERIOD, false, null, null);
    String scope =
        ScreenerListScope.of(NOT_AAA, ScreenerSort.PRICE, SortOrder.ASC, PERIOD, false, null);

    StampedPosition stamped =
        PageToken.decode(Objects.requireNonNull(first.nextToken()), scope)
            .flatMap(StampedPosition::decode)
            .orElseThrow();

    assertThat(stamped.latestTradeDate()).isEqualTo(ANCHOR);
    assertThat(stamped.asOfDate()).isEqualTo(AS_OF);
    assertThat(first.latestTradeDate()).isEqualTo(ANCHOR);
    assertThat(first.asOfDate()).isEqualTo(AS_OF);
    assertThat(first.volumePeriod()).isEqualTo(PERIOD);
  }

  @Test
  void copyWithoutAnchorHasNoLatestTradeDateAndNoRows() {
    holder.serve(new ScreenerCopy(List.of(), null, AS_OF, Instant.parse("2026-11-30T03:00:00Z")));

    ScreenerBondList page =
        useCase.list(
            ScreenerFilters.NONE, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null, null);

    assertThat(page.latestTradeDate()).isNull();
    assertThat(page.asOfDate()).isEqualTo(AS_OF);
    assertThat(page.items()).isEmpty();
    assertThat(page.nextToken()).isNull();
  }

  @Test
  void refusesTokenIssuedForOtherParameters() {
    String token =
        useCase
            .list(NOT_AAA, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null, null)
            .nextToken();
    holder.calls.set(0);

    assertRefused(
        ScreenerFilters.NONE, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null, token);
    assertRefused(NOT_AAA, ScreenerSort.COUPON, SortOrder.ASC, PERIOD, false, null, token);
    assertRefused(NOT_AAA, ScreenerSort.RATING, SortOrder.DESC, PERIOD, false, null, token);
    assertRefused(
        NOT_AAA, ScreenerSort.RATING, SortOrder.ASC, VolumePeriod.ONE_DAY, false, null, token);
    assertRefused(NOT_AAA, ScreenerSort.RATING, SortOrder.ASC, PERIOD, true, null, token);
    assertRefused(
        NOT_AAA,
        ScreenerSort.RATING,
        SortOrder.ASC,
        PERIOD,
        false,
        new IssuerGroupKey(null),
        token);
    // A refused token never loads or reads the copy
    assertThat(holder.calls).hasValue(0);
  }

  @Test
  void everyParameterAloneChangesTheScope() {
    ScreenerFilters base = ScreenerFilters.NONE;
    List<ScreenerFilters> variants =
        List.of(
            base,
            withQuery("bank"),
            new ScreenerFilters(
                null,
                Set.of("A"),
                Set.of(),
                Set.of(),
                CouponRange.WHOLE,
                MaturityRange.WHOLE,
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(RatingGrade.AA),
                Set.of(),
                CouponRange.WHOLE,
                MaturityRange.WHOLE,
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(RatingAgencyGroup.ICRA),
                CouponRange.WHOLE,
                MaturityRange.WHOLE,
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                new CouponRange(new BigDecimal("1"), CouponRange.OPEN_TOP),
                MaturityRange.WHOLE,
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                new CouponRange(BigDecimal.ZERO, new BigDecimal("15")),
                MaturityRange.WHOLE,
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                CouponRange.WHOLE,
                new MaturityRange(new BigDecimal("1"), MaturityRange.OPEN_TOP),
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                CouponRange.WHOLE,
                new MaturityRange(BigDecimal.ZERO, new BigDecimal("9")),
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                CouponRange.WHOLE,
                MaturityRange.WHOLE,
                true,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                CouponRange.WHOLE,
                MaturityRange.WHOLE,
                false,
                Set.of(IssuerType.NON_PSU),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                CouponRange.WHOLE,
                MaturityRange.WHOLE,
                false,
                Set.of(),
                Set.of(Backing.SECURED),
                Set.of(),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                CouponRange.WHOLE,
                MaturityRange.WHOLE,
                false,
                Set.of(),
                Set.of(),
                Set.of(RepaymentPriority.SENIOR),
                Set.of(),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                CouponRange.WHOLE,
                MaturityRange.WHOLE,
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(InterestFrequency.MONTHLY),
                Set.of(),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                CouponRange.WHOLE,
                MaturityRange.WHOLE,
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(Structure.REGULAR),
                false,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()),
            new ScreenerFilters(
                null,
                Set.of(),
                Set.of(),
                Set.of(),
                CouponRange.WHOLE,
                MaturityRange.WHOLE,
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                true,
                PriceRange.WHOLE,
                false,
                Set.of(),
                false,
                Set.of(),
                Set.of()));
    variants = new ArrayList<>(variants);
    // Decision 0013: each new filter changes the scope; 1000 and 1000.00 share one
    variants.add(withPrice(new PriceRange(new BigDecimal("1000"), null), false));
    variants.add(withPrice(new PriceRange(null, new BigDecimal("1000")), false));
    variants.add(withPrice(PriceRange.WHOLE, true));
    Set<String> scopes = new HashSet<>();
    for (ScreenerFilters filters : variants) {
      scopes.add(
          ScreenerListScope.of(filters, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null));
    }
    scopes.add(ScreenerListScope.of(base, ScreenerSort.COUPON, SortOrder.ASC, PERIOD, false, null));
    scopes.add(
        ScreenerListScope.of(base, ScreenerSort.RATING, SortOrder.DESC, PERIOD, false, null));
    scopes.add(
        ScreenerListScope.of(
            base, ScreenerSort.RATING, SortOrder.ASC, VolumePeriod.ONE_DAY, false, null));
    scopes.add(ScreenerListScope.of(base, ScreenerSort.RATING, SortOrder.ASC, PERIOD, true, null));
    scopes.add(
        ScreenerListScope.of(
            base, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, new IssuerGroupKey(null)));
    scopes.add(
        ScreenerListScope.of(
            base, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, new IssuerGroupKey("A")));

    assertThat(scopes).hasSize(variants.size() + 6);
  }

  @Test
  void priceBoundsDifferingOnlyInTrailingZerosShareOneScope() {
    assertThat(
            ScreenerListScope.of(
                withPrice(new PriceRange(new BigDecimal("1000"), null), false),
                ScreenerSort.RATING,
                SortOrder.ASC,
                PERIOD,
                false,
                null))
        .isEqualTo(
            ScreenerListScope.of(
                withPrice(new PriceRange(new BigDecimal("1000.00"), null), false),
                ScreenerSort.RATING,
                SortOrder.ASC,
                PERIOD,
                false,
                null));
  }

  /**
   * U-SCR-04, decision 0013 review: a request without the newer filters keeps the scope of release
   * 1.1.0, so a page token issued before the deploy is still accepted after it.
   */
  @Test
  void requestWithoutNewerFiltersKeepsTheScopeItHadBeforeThem() {
    assertThat(
            ScreenerListScope.canonicalText(
                ScreenerFilters.NONE,
                ScreenerSort.RATING,
                SortOrder.ASC,
                VolumePeriod.ONE_MONTH,
                false,
                null))
        .isEqualTo(
            "couponMax=1,2:16&couponMin=1,1:0&group=0&groupBy=0&hideDefaults=1,5:false&"
                + "includeMatured=1,5:false&interestFrequency=0&issuer=0&issuerType=0&"
                + "maturityMaxYears=1,2:10&maturityMinYears=1,1:0&order=1,3:asc&q=0&"
                + "ratingAgency=0&ratingGrade=0&security=0&seniority=0&sort=1,6:rating&"
                + "structure=0&volumePeriod=1,2:1M&");
    assertThat(
            ScreenerListScope.canonicalText(
                withPrice(new PriceRange(BigDecimal.ONE, BigDecimal.TEN), true),
                ScreenerSort.RATING,
                SortOrder.ASC,
                VolumePeriod.ONE_MONTH,
                false,
                null))
        .contains("creditEnhanced=1,4:true&", "priceMax=1,2:10&", "priceMin=1,1:1&");
  }

  private static ScreenerFilters withPrice(PriceRange price, boolean creditEnhancedOnly) {
    ScreenerFilters none = ScreenerFilters.NONE;
    return new ScreenerFilters(
        none.query(),
        none.issuers(),
        none.ratingGrades(),
        none.ratingAgencies(),
        none.couponRange(),
        none.maturityRange(),
        none.includeMatured(),
        none.issuerTypes(),
        none.backings(),
        none.repaymentPriorities(),
        none.interestFrequencies(),
        none.structures(),
        none.hideDefaults(),
        price,
        creditEnhancedOnly,
        Set.of(),
        false,
        Set.of(),
        Set.of());
  }

  private static ScreenerFilters withQuery(String query) {
    return new ScreenerFilters(
        query,
        Set.of(),
        Set.of(),
        Set.of(),
        CouponRange.WHOLE,
        MaturityRange.WHOLE,
        false,
        Set.of(),
        Set.of(),
        Set.of(),
        Set.of(),
        Set.of(),
        false,
        PriceRange.WHOLE,
        false,
        Set.of(),
        false,
        Set.of(),
        Set.of());
  }

  @Test
  void refusesChangedTokenAndTokenOfAnotherList() {
    String token =
        Objects.requireNonNull(
            useCase
                .list(NOT_AAA, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null, null)
                .nextToken());
    char flipped = token.charAt(5) == 'A' ? 'B' : 'A';
    String changed = token.substring(0, 5) + flipped + token.substring(6);

    assertRefused(NOT_AAA, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null, changed);
    assertRefused(
        NOT_AAA,
        ScreenerSort.RATING,
        SortOrder.ASC,
        PERIOD,
        false,
        null,
        new PageToken("securities", "INE000000001").encode());
  }

  @Test
  void refusesTokenOfTheRightScopeWithMalformedStampOrPosition() {
    String scope =
        ScreenerListScope.of(NOT_AAA, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null);
    for (String position :
        List.of("", "2026-11-27,", "x,2026-11-30,-12:INE000000001", "-,2026-11-30,garbage")) {
      assertRefused(
          NOT_AAA,
          ScreenerSort.RATING,
          SortOrder.ASC,
          PERIOD,
          false,
          null,
          new PageToken(scope, position).encode());
    }
    String groupScope =
        ScreenerListScope.of(NOT_AAA, ScreenerSort.RATING, SortOrder.ASC, PERIOD, true, null);
    assertRefused(
        NOT_AAA,
        ScreenerSort.RATING,
        SortOrder.ASC,
        PERIOD,
        true,
        null,
        new PageToken(groupScope, "-,2026-11-30,garbage").encode());
    IssuerGroupKey key = new IssuerGroupKey("ISSUER 1");
    String expansionScope =
        ScreenerListScope.of(NOT_AAA, ScreenerSort.ISSUER, SortOrder.ASC, PERIOD, false, key);
    assertRefused(
        NOT_AAA,
        ScreenerSort.ISSUER,
        SortOrder.ASC,
        PERIOD,
        false,
        key,
        new PageToken(expansionScope, "-,2026-11-30,-").encode());
    // Valid scope and stamp with a malformed position: refused before the copy is read
    assertThat(holder.calls).hasValue(0);
  }

  @Test
  void acceptsTokenForTheSameParametersWrittenDifferently() {
    ScreenerFilters written = filters(Set.of("B", "A"), "8.50");
    ScreenerFilters rewritten = filters(new LinkedHashSet<>(List.of("A", "B")), "8.5");
    holder.serve(
        copy(
            IntStream.range(0, 120)
                .mapToObj(i -> row(isin(i), i % 2 == 0 ? "A" : "B", null, "9", null, null, 0))
                .toList()));

    String token =
        useCase
            .list(written, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null, null)
            .nextToken();
    ScreenerBondList second =
        useCase.list(rewritten, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null, token);

    assertThat(second.items()).hasSize(ScreenerPage.SIZE);
    assertThat(
            ScreenerListScope.canonicalText(
                written, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null))
        .isEqualTo(
            ScreenerListScope.canonicalText(
                rewritten, ScreenerSort.RATING, SortOrder.ASC, PERIOD, false, null));
  }

  @Test
  void theScopeIsFixedLengthHashOfEveryParameter() {
    ScreenerFilters wide =
        new ScreenerFilters(
            "x".repeat(ScreenerFilters.MAX_QUERY_LENGTH),
            new HashSet<>(
                IntStream.range(0, ScreenerFilters.MAX_ISSUERS)
                    .mapToObj(i -> i + DEVANAGARI_256.substring(3))
                    .toList()),
            Set.of(),
            Set.of(),
            CouponRange.WHOLE,
            MaturityRange.WHOLE,
            false,
            Set.of(),
            Set.of(),
            Set.of(),
            Set.of(),
            Set.of(),
            true,
            PriceRange.WHOLE,
            false,
            Set.of(),
            false,
            Set.of(),
            Set.of());

    String scope =
        ScreenerListScope.of(wide, ScreenerSort.ISSUER, SortOrder.DESC, PERIOD, false, null);

    assertThat(scope).hasSize(43);
    assertThat(
            ScreenerListScope.canonicalText(
                wide, ScreenerSort.ISSUER, SortOrder.DESC, PERIOD, false, null))
        .contains("hideDefaults=1,4:true&")
        .contains("sort=1,6:issuer&");
  }

  @Test
  void refusesGroupByTogetherWithGroup() {
    assertThatThrownBy(
            () ->
                useCase.list(
                    ScreenerFilters.NONE,
                    ScreenerSort.RATING,
                    SortOrder.ASC,
                    PERIOD,
                    true,
                    new IssuerGroupKey("A"),
                    null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void passesOnTheHoldersFailure() {
    ScreenerCopyUnavailableException failure =
        new ScreenerCopyUnavailableException(new DataAccessResourceFailureException("down"));
    holder.fail(failure);

    assertThatThrownBy(
            () ->
                useCase.list(
                    ScreenerFilters.NONE,
                    ScreenerSort.RATING,
                    SortOrder.ASC,
                    PERIOD,
                    false,
                    null,
                    null))
        .isSameAs(failure);
  }

  @Test
  void stampOfCopyWithoutAnchorRoundTrips() {
    StampedPosition stamped = new StampedPosition(null, AS_OF, "12:INE000000001");

    assertThat(StampedPosition.decode(stamped.encode())).contains(stamped);
    assertThat(stamped.encode()).isEqualTo("-,2026-11-30,12:INE000000001");
  }

  private void assertRefused(
      ScreenerFilters filters,
      ScreenerSort sort,
      SortOrder order,
      VolumePeriod period,
      boolean groupByIssuer,
      @Nullable IssuerGroupKey group,
      @Nullable String token) {
    int callsBefore = holder.calls.get();
    assertThatThrownBy(
            () -> useCase.list(filters, sort, order, period, groupByIssuer, group, token))
        .isInstanceOf(InvalidPageTokenException.class)
        .hasMessage("The pageToken is not valid.");
    // A refused token never loads or reads the copy
    assertThat(holder.calls).hasValue(callsBefore);
  }

  /** Walks every page, checking each token's length and that only the last page has none. */
  private List<ScreenerBondList> walk(
      ScreenerFilters filters,
      ScreenerSort sort,
      SortOrder order,
      boolean groupByIssuer,
      @Nullable IssuerGroupKey group) {
    List<ScreenerBondList> pages = new ArrayList<>();
    String token = null;
    do {
      ScreenerBondList page =
          useCase.list(filters, sort, order, PERIOD, groupByIssuer, group, token);
      int size = groupByIssuer ? groupsOf(page).size() : page.items().size();
      assertThat(size).isLessThanOrEqualTo(ScreenerPage.SIZE);
      pages.add(page);
      token = page.nextToken();
      if (token != null) {
        assertThat(token).hasSizeLessThanOrEqualTo(PageToken.MAX_LENGTH);
        assertThat(size).isPositive();
      }
    } while (token != null);
    return pages;
  }

  private static List<IssuerGroup> groupsOf(ScreenerBondList page) {
    List<IssuerGroup> groups = page.groups();
    assertThat(groups).isNotNull();
    return groups == null ? List.of() : groups;
  }

  private static List<ScreenerBond> matching(
      List<ScreenerBond> rows, ScreenerFilters filters, Predicate<ScreenerBond> also) {
    Predicate<ScreenerBond> matcher = new ScreenerBondMatcher(filters, AS_OF).and(also);
    return new ArrayList<>(rows.stream().filter(matcher).toList());
  }

  private static ScreenerFilters includingMatured() {
    return filters(Set.of(), "0");
  }

  private static ScreenerFilters filters(Set<String> issuers, String couponMin) {
    return new ScreenerFilters(
        null,
        issuers,
        Set.of(),
        Set.of(),
        new CouponRange(new BigDecimal(couponMin), CouponRange.OPEN_TOP),
        MaturityRange.WHOLE,
        true,
        Set.of(),
        Set.of(),
        Set.of(),
        Set.of(),
        Set.of(),
        false,
        PriceRange.WHOLE,
        false,
        Set.of(),
        false,
        Set.of(),
        Set.of());
  }
}
