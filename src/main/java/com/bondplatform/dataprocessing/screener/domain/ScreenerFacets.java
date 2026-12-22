package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The counts of the facets response (LLD section 20.8), computed over a copy's rows in one pass.
 * Totals apply every filter; every other part applies every filter except its own group's.
 *
 * <p>Cost: one pass over {@code n} rows doing the filter checks of {@link ScreenerBondMatcher} once
 * per row, a constant number of counter updates, and a binary search over 32, 20 or 17 bin edges;
 * then a sort of the {@code i} issuer names, {@code O(n + i log i)} in all.
 *
 * @param totals the counts over the matching rows
 * @param ratingGrade every rating grade with its count, in wire order
 * @param ratingAgency every agency group with the rows it rates, in wire order
 * @param issuerType every issuer type with its count
 * @param security every backing with its count
 * @param seniority every repayment priority with its count
 * @param interestFrequency every interest frequency with its count
 * @param structure every structure with its count
 * @param taxTreatment every tax treatment with its count (decision 0024)
 * @param sharesListed every listed-shares value with its count (decision 0024)
 * @param issuers the top issuers by count then name, then each selected issuer that is missing
 * @param industries the top industries by count then name, then each selected industry that is
 *     missing (decision 0024)
 * @param industryNotKnownCount the rows without an industry that pass every filter except the
 *     industry group
 * @param couponHistogram the coupon bins
 * @param maturityHistogram the maturity bins
 * @param priceHistogram the close-price bins (decision 0013)
 * @param creditEnhancedCount the credit-enhanced rows that pass every filter except {@code
 *     creditEnhanced} (decision 0013)
 */
public record ScreenerFacets(
    Totals totals,
    List<ValueCount<RatingGrade>> ratingGrade,
    List<ValueCount<RatingAgencyGroup>> ratingAgency,
    List<ValueCount<IssuerType>> issuerType,
    List<ValueCount<Backing>> security,
    List<ValueCount<RepaymentPriority>> seniority,
    List<ValueCount<InterestFrequency>> interestFrequency,
    List<ValueCount<Structure>> structure,
    List<ValueCount<TaxTreatment>> taxTreatment,
    List<ValueCount<SharesListed>> sharesListed,
    List<IssuerCount> issuers,
    List<IndustryCount> industries,
    int industryNotKnownCount,
    CouponHistogram couponHistogram,
    MaturityHistogram maturityHistogram,
    PriceHistogram priceHistogram,
    int creditEnhancedCount) {

  /** The most issuers listed by count. */
  public static final int TOP_ISSUERS = 40;

  /** The longest {@code issuerSearch} text, in characters. */
  public static final int MAX_ISSUER_SEARCH_LENGTH = 64;

  /** The width of a coupon bin, in percentage points. */
  private static final BigDecimal COUPON_BIN_WIDTH = new BigDecimal("0.5");

  private static final int COUPON_BINS = 32;

  private static final Set<RatingGrade> A_OR_BETTER =
      Set.of(RatingGrade.AAA, RatingGrade.AA, RatingGrade.A);

  private static final int MATURITY_BINS = 20;

  private static final int MATURITY_BIN_MONTHS = 6;

  /** The lower edge of each coupon bin, {@code k/2}. */
  private static final List<BigDecimal> COUPON_EDGES = couponEdges();

  /** Keeps unmodifiable copies of the lists. */
  public ScreenerFacets {
    ratingGrade = List.copyOf(ratingGrade);
    ratingAgency = List.copyOf(ratingAgency);
    issuerType = List.copyOf(issuerType);
    security = List.copyOf(security);
    seniority = List.copyOf(seniority);
    interestFrequency = List.copyOf(interestFrequency);
    structure = List.copyOf(structure);
    taxTreatment = List.copyOf(taxTreatment);
    sharesListed = List.copyOf(sharesListed);
    issuers = List.copyOf(issuers);
    industries = List.copyOf(industries);
  }

  /**
   * Counts the facets of one request over a copy's rows.
   *
   * @param rows the copy's rows, in any order
   * @param filters the request's filters
   * @param asOfDate the as-of date of the copy that holds {@code rows}, the one their {@code
   *     matured} flags were derived with; the maturity range and the maturity bins are measured
   *     from it
   * @param issuerSearch text the listed issuer names contain, ignoring case, or {@code null} for
   *     all
   * @return the totals, the nine chip groups, the issuers, the industries, the three histograms and
   *     the credit-enhanced count
   * @throws IllegalArgumentException if {@code issuerSearch} is longer than 64 characters
   */
  public static ScreenerFacets of(
      Collection<ScreenerBond> rows,
      ScreenerFilters filters,
      LocalDate asOfDate,
      @Nullable String issuerSearch) {
    if (issuerSearch != null && issuerSearch.length() > MAX_ISSUER_SEARCH_LENGTH) {
      throw new IllegalArgumentException("Issuer search must be within the cap");
    }
    ScreenerBondMatcher matcher = new ScreenerBondMatcher(filters, asOfDate);
    List<LocalDate> maturityEdges = new ArrayList<>(MATURITY_BINS);
    for (int bin = 0; bin < MATURITY_BINS; bin++) {
      maturityEdges.add(asOfDate.plusMonths((long) bin * MATURITY_BIN_MONTHS));
    }
    Tally<RatingGrade> grades = new Tally<>(RatingGrade.class);
    Tally<RatingAgencyGroup> agencies = new Tally<>(RatingAgencyGroup.class);
    Tally<IssuerType> issuerTypes = new Tally<>(IssuerType.class);
    Tally<Backing> backings = new Tally<>(Backing.class);
    Tally<RepaymentPriority> priorities = new Tally<>(RepaymentPriority.class);
    Tally<InterestFrequency> frequencies = new Tally<>(InterestFrequency.class);
    Tally<Structure> structures = new Tally<>(Structure.class);
    Tally<TaxTreatment> taxTreatments = new Tally<>(TaxTreatment.class);
    Tally<SharesListed> sharesListed = new Tally<>(SharesListed.class);
    int industryNotKnown = 0;
    Map<String, Integer> industryCounts = new HashMap<>();
    int[] couponBins = new int[COUPON_BINS];
    int[] maturityBins = new int[MATURITY_BINS];
    int[] priceBins = new int[PriceHistogram.EDGES.size()];
    int priceUnknown = 0;
    int creditEnhanced = 0;
    int matching = 0;
    int ratedAtLeastA = 0;
    int couponUnknown = 0;
    int maturityUnknown = 0;
    int matured = 0;
    Set<String> matchingIssuers = new HashSet<>();
    Map<String, Integer> issuerCounts = new HashMap<>();
    for (ScreenerBond row : rows) {
      int failed = matcher.failedFacetGroups(row);
      // A row failing one left-out group counts only in that group's facet; failing two, in none.
      if (failed == ScreenerBondMatcher.EXCLUDED || Integer.bitCount(failed) > 1) {
        continue;
      }
      if (failed == 0) {
        matching++;
        ratedAtLeastA += A_OR_BETTER.contains(row.grade()) ? 1 : 0;
        if (row.issuerName() != null) {
          matchingIssuers.add(row.issuerName());
        }
      }
      grades.addIf(counts(failed, FacetGroup.RATING_GRADE), row.grade());
      if (counts(failed, FacetGroup.RATING_AGENCY)) {
        for (RatingAgencyGroup agency : row.ratedBy()) {
          agencies.addIf(true, agency);
        }
      }
      issuerTypes.addIf(counts(failed, FacetGroup.ISSUER_TYPE), row.issuerType());
      backings.addIf(counts(failed, FacetGroup.SECURITY), row.backing());
      priorities.addIf(counts(failed, FacetGroup.SENIORITY), row.repaymentPriority());
      frequencies.addIf(counts(failed, FacetGroup.INTEREST_FREQUENCY), row.interestFrequency());
      structures.addIf(counts(failed, FacetGroup.STRUCTURE), row.structure());
      if (counts(failed, FacetGroup.ISSUER) && row.issuerName() != null) {
        issuerCounts.merge(row.issuerName(), 1, Integer::sum);
      }
      taxTreatments.addIf(counts(failed, FacetGroup.TAX_TREATMENT), row.taxTreatment());
      sharesListed.addIf(counts(failed, FacetGroup.SHARES_LISTED), row.sharesListed());
      if (counts(failed, FacetGroup.INDUSTRY)) {
        if (row.industry() == null) {
          industryNotKnown++;
        } else {
          industryCounts.merge(row.industry(), 1, Integer::sum);
        }
      }
      if (counts(failed, FacetGroup.COUPON)) {
        BigDecimal coupon = row.couponRate();
        if (coupon == null) {
          couponUnknown++;
        } else {
          couponBins[lastEdgeAtOrBelow(COUPON_EDGES, coupon)]++;
        }
      }
      if (counts(failed, FacetGroup.MATURITY)) {
        LocalDate redemption = row.redemptionDate();
        if (redemption == null) {
          maturityUnknown++;
        } else if (row.matured()) {
          matured++;
        } else {
          maturityBins[lastEdgeAtOrBelow(maturityEdges, redemption)]++;
        }
      }
      if (counts(failed, FacetGroup.PRICE)) {
        BigDecimal price = row.closePrice();
        if (price == null) {
          priceUnknown++;
        } else {
          priceBins[lastEdgeAtOrBelow(PriceHistogram.EDGES, price)]++;
        }
      }
      if (counts(failed, FacetGroup.CREDIT_ENHANCEMENT) && row.creditEnhanced()) {
        creditEnhanced++;
      }
    }
    return new ScreenerFacets(
        new Totals(matching, ratedAtLeastA, matchingIssuers.size()),
        grades.counts(),
        agencies.counts(),
        issuerTypes.counts(),
        backings.counts(),
        priorities.counts(),
        frequencies.counts(),
        structures.counts(),
        taxTreatments.counts(),
        sharesListed.counts(),
        topCounts(issuerCounts, issuerSearch, filters.issuers()),
        topCounts(industryCounts, null, filters.industries()).stream()
            .map(industry -> new IndustryCount(industry.name(), industry.count()))
            .toList(),
        industryNotKnown,
        new CouponHistogram(couponBins(couponBins), couponUnknown),
        new MaturityHistogram(maturityBins(maturityBins), maturityUnknown, matured),
        PriceHistogram.of(priceBins, priceUnknown),
        creditEnhanced);
  }

  /**
   * Returns whether a row that fails {@code failed} counts in the facet that leaves out a group.
   */
  private static boolean counts(int failed, FacetGroup group) {
    return failed == 0 || failed == group.bit();
  }

  /** Returns the index of the last edge at or below the value; the first edge is never above it. */
  private static <T extends Comparable<? super T>> int lastEdgeAtOrBelow(List<T> edges, T value) {
    int low = 0;
    int high = edges.size() - 1;
    while (low < high) {
      int middle = (low + high + 1) >>> 1;
      if (edges.get(middle).compareTo(value) <= 0) {
        low = middle;
      } else {
        high = middle - 1;
      }
    }
    return low;
  }

  /** Lists the top names by count then name, then each selected name that is missing. */
  private static List<IssuerCount> topCounts(
      Map<String, Integer> counts, @Nullable String search, Set<String> selected) {
    Comparator<IssuerCount> order =
        Comparator.comparingInt(IssuerCount::count)
            .reversed()
            .thenComparing(IssuerCount::name, CodePointOrder::compare);
    List<IssuerCount> found = new ArrayList<>();
    counts.forEach(
        (name, count) -> {
          if (search == null || ScreenerBondMatcher.containsIgnoringCase(name, search)) {
            found.add(new IssuerCount(name, count));
          }
        });
    found.sort(order);
    List<IssuerCount> listed =
        new ArrayList<>(found.subList(0, Math.min(TOP_ISSUERS, found.size())));
    Set<String> listedNames = new HashSet<>();
    listed.forEach(issuer -> listedNames.add(issuer.name()));
    List<IssuerCount> added = new ArrayList<>();
    for (String name : selected) {
      if (!listedNames.contains(name)) {
        added.add(new IssuerCount(name, counts.getOrDefault(name, 0)));
      }
    }
    added.sort(order);
    listed.addAll(added);
    return listed;
  }

  private static List<BigDecimal> couponEdges() {
    List<BigDecimal> edges = new ArrayList<>(COUPON_BINS);
    for (int bin = 0; bin < COUPON_BINS; bin++) {
      edges.add(COUPON_BIN_WIDTH.multiply(BigDecimal.valueOf(bin)));
    }
    return List.copyOf(edges);
  }

  private static List<CouponBin> couponBins(int[] counts) {
    List<CouponBin> bins = new ArrayList<>(COUPON_BINS);
    for (int bin = 0; bin < COUPON_BINS; bin++) {
      BigDecimal to = bin + 1 < COUPON_BINS ? COUPON_EDGES.get(bin + 1) : null;
      bins.add(new CouponBin(COUPON_EDGES.get(bin), to, counts[bin]));
    }
    return bins;
  }

  private static List<MaturityBin> maturityBins(int[] counts) {
    List<MaturityBin> bins = new ArrayList<>(MATURITY_BINS);
    for (int bin = 0; bin < MATURITY_BINS; bin++) {
      int from = bin * MATURITY_BIN_MONTHS;
      Integer to = bin + 1 < MATURITY_BINS ? from + MATURITY_BIN_MONTHS : null;
      bins.add(new MaturityBin(from, to, counts[bin]));
    }
    return bins;
  }

  /** Counts per value of one chip group, every value from zero, in declaration (wire) order. */
  private static final class Tally<E extends Enum<E>> {

    private final Class<E> type;
    private final EnumMap<E, Integer> counts;

    Tally(Class<E> type) {
      this.type = type;
      this.counts = new EnumMap<>(type);
    }

    void addIf(boolean counted, E value) {
      if (counted) {
        counts.merge(value, 1, Integer::sum);
      }
    }

    List<ValueCount<E>> counts() {
      List<ValueCount<E>> result = new ArrayList<>();
      for (E value : type.getEnumConstants()) {
        result.add(new ValueCount<>(value, counts.getOrDefault(value, 0)));
      }
      return result;
    }
  }

  /**
   * The totals over the rows that pass every filter.
   *
   * @param matching the matching rows
   * @param ratedAtLeastA ({@code ratedAOrBetter} on the wire) the matching rows whose lead grade is
   *     {@code AAA}, {@code AA} or {@code A}
   * @param issuers the distinct non-null issuer names among them
   */
  public record Totals(int matching, int ratedAtLeastA, int issuers) {}

  /**
   * One chip and its count.
   *
   * @param value the chip's value
   * @param count the rows with that value that pass every filter except the chip's group
   * @param <E> the chip group's enum
   */
  public record ValueCount<E extends Enum<E>>(E value, int count) {}

  /**
   * One issuer and its count.
   *
   * @param name the issuer name as stored
   * @param count its rows that pass every filter except {@code issuer}; may be 0 for a selected one
   */
  public record IssuerCount(String name, int count) {}

  /**
   * One industry and its count (decision 0024).
   *
   * @param name the finest industry level as stored
   * @param count its rows that pass every filter except the industry group; may be 0 for a selected
   *     one
   */
  public record IndustryCount(String name, int count) {}

  /**
   * A coupon bin holding coupons in {@code [from, to)}.
   *
   * @param from the inclusive lower edge, in percentage points
   * @param to the exclusive upper edge, or {@code null} for the open last bin
   * @param count the rows in the bin
   */
  public record CouponBin(BigDecimal from, @Nullable BigDecimal to, int count) {}

  /**
   * The coupon histogram, over every filter except the coupon range.
   *
   * @param bins 32 bins of 0.5 percentage points from 0, the last open from 15.5
   * @param unknownCount the rows without a coupon
   */
  public record CouponHistogram(List<CouponBin> bins, int unknownCount) {

    /** Keeps an unmodifiable copy of the bins. */
    public CouponHistogram {
      bins = List.copyOf(bins);
    }
  }

  /**
   * A maturity bin holding rows whose whole months to redemption are in {@code [fromMonths,
   * toMonths)}.
   *
   * @param fromMonths the inclusive lower edge, in months from the as-of date
   * @param toMonths the exclusive upper edge, or {@code null} for the open last bin
   * @param count the rows in the bin
   */
  public record MaturityBin(int fromMonths, @Nullable Integer toMonths, int count) {}

  /**
   * The maturity histogram, over every filter except the maturity range.
   *
   * @param bins 20 bins of 6 months from the as-of date, the last open from 114 months
   * @param unknownCount the rows without a redemption date
   * @param maturedCount the matured rows, present only with {@code includeMatured=true}
   */
  public record MaturityHistogram(List<MaturityBin> bins, int unknownCount, int maturedCount) {

    /** Keeps an unmodifiable copy of the bins. */
    public MaturityHistogram {
      bins = List.copyOf(bins);
    }
  }
}
