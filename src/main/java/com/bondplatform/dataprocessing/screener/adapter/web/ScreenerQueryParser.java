package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.CashFlowTable;
import com.bondplatform.dataprocessing.screener.domain.CouponRange;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroupKey;
import com.bondplatform.dataprocessing.screener.domain.IssuerType;
import com.bondplatform.dataprocessing.screener.domain.MaturityRange;
import com.bondplatform.dataprocessing.screener.domain.PriceRange;
import com.bondplatform.dataprocessing.screener.domain.RatingAgencyGroup;
import com.bondplatform.dataprocessing.screener.domain.RatingGrade;
import com.bondplatform.dataprocessing.screener.domain.RepaymentPriority;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerListOptions;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.SortOrder;
import com.bondplatform.dataprocessing.screener.domain.Structure;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.VolumeRange;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.screener.domain.VolumeWindow;
import com.bondplatform.dataprocessing.shared.adapter.web.ApiProblemException;
import com.bondplatform.dataprocessing.shared.adapter.web.ProblemType;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Turns the raw query of the screener routes into validated values (LLD sections 20.7, 20.8, 20.12
 * to 20.14). Repeated values are de-duplicated; a single-valued parameter repeated with different
 * values is refused. Every refusal is a {@code 400} {@link ProblemType#INVALID_REQUEST} problem
 * whose detail names at most the parameters of this API involved, never a value and never an
 * unknown name. Lengths are counted in UTF-16 code units ({@link String#length()}), as {@link
 * ScreenerFilters} and {@link ScreenerFacets} count them. Stateless.
 */
public final class ScreenerQueryParser {

  /** The filter parameters the list, the facets and the position route accept. */
  private static final Set<String> FILTER_NAMES =
      Set.of(
          "q",
          "issuer",
          "ratingGrade",
          "ratingAgency",
          "couponMin",
          "couponMax",
          "maturityMinYears",
          "maturityMaxYears",
          "includeMatured",
          "issuerType",
          "security",
          "seniority",
          "interestFrequency",
          "structure",
          "hideDefaults",
          "priceMin",
          "priceMax",
          "creditEnhanced",
          "industry",
          "industryNotKnown",
          "taxTreatment",
          "sharesListed");

  /** The parameters only the bond list accepts. */
  private static final Set<String> LIST_NAMES =
      Set.of("sort", "order", "volumePeriod", "groupBy", "group", "pageToken");

  /** The list parameters the position route accepts (decision 0025). */
  private static final Set<String> POSITION_NAMES = Set.of("sort", "order", "volumePeriod");

  private static final String ISSUER_SEARCH = "issuerSearch";
  private static final String QUANTITY_NAME = "quantity";
  private static final String SCOPE_NAME = "scope";
  private static final String PERIOD_NAME = "period";
  private static final String BUCKET_NAME = "bucket";
  private static final Set<String> VOLUMES_NAMES =
      Set.of(SCOPE_NAME, PERIOD_NAME, BUCKET_NAME, "from", "to", "minUnits", "maxUnits");

  /** A chosen day: {@code yyyy-MM-dd}. */
  private static final Pattern DAY = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

  /** A count of bonds: up to twelve digits, no sign or leading zero. */
  private static final Pattern UNITS = Pattern.compile("0|[1-9][0-9]{0,11}");

  private static final String GROUP_BY_ISSUER = "issuer";

  /** No sign, no exponent, no leading zero, at most two decimals. */
  private static final Pattern DECIMAL = Pattern.compile("(?:0|[1-9][0-9]?)(?:\\.[0-9]{1,2})?");

  /** A price in rupees: no sign, no exponent, no leading zero, at most 10 digits and 2 decimals. */
  private static final Pattern PRICE = Pattern.compile("(?:0|[1-9][0-9]{0,9})(?:\\.[0-9]{1,2})?");

  private static final BigDecimal QUARTER = new BigDecimal("0.25");
  private static final Pattern WHITE_SPACE = Pattern.compile("\\p{IsWhite_Space}");

  /** An ISIN as a path segment: 12 letters or digits, either case. */
  private static final Pattern ISIN = Pattern.compile("[A-Za-z0-9]{12}");

  /** A whole number of bonds: no sign, no leading zero, at most 5 digits. */
  private static final Pattern QUANTITY = Pattern.compile("[1-9][0-9]{0,4}");

  /**
   * The validated request of {@code GET /v1/screener/bonds/{isin}} (decision 0014).
   *
   * @param isin the bond, uppercased
   * @param quantity the number of bonds of the cash-flow table, 1 by default
   */
  public record BondDetailQuery(Isin isin, int quantity) {}

  /**
   * A volume series query (decision 0015).
   *
   * @param isin the bond
   * @param scope the bond alone or its issuer
   * @param window the period ending on the anchor date, or the chosen days
   * @param bucket the bar length
   * @param range the reader's own volume range, or {@code null}
   */
  public record VolumesQuery(
      Isin isin,
      VolumeScope scope,
      VolumeWindow window,
      VolumeBucket bucket,
      @Nullable VolumeRange range) {}

  /**
   * The validated query of {@code GET /v1/screener/bonds/{isin}/position} (decision 0025).
   *
   * @param isin the bond, uppercased
   * @param filters the list's filters
   * @param sort the list's sort
   * @param order the list's order
   * @param volumePeriod the volume period the {@code volume} sort reads
   */
  public record BondPositionQuery(
      Isin isin,
      ScreenerFilters filters,
      ScreenerSort sort,
      SortOrder order,
      VolumePeriod volumePeriod) {}

  /** The validated query of {@code GET /v1/screener/bonds}. */
  public record BondListQuery(ScreenerFilters filters, ScreenerListOptions options) {}

  /**
   * The validated query of {@code GET /v1/screener/facets}.
   *
   * @param filters the filter parameters
   * @param issuerSearch the {@code issuerSearch} text as sent, at most 64 characters, or {@code
   *     null}
   */
  public record FacetsQuery(ScreenerFilters filters, @Nullable String issuerSearch) {}

  /** Creates the parser. */
  public ScreenerQueryParser() {
    // Stateless: one instance serves every request.
  }

  /**
   * Reads the query of the bond list: the filter parameters and the list parameters.
   *
   * @param query each parameter name with its values in the order sent
   * @return the filters and the list options, defaults applied
   * @throws ApiProblemException {@code 400} for an unknown or misplaced name, a value outside its
   *     allow-list or caps, {@code couponMin > couponMax}, or {@code group} with {@code groupBy}
   */
  public BondListQuery parseBondList(Map<String, List<String>> query) {
    requireAccepted(query, LIST_NAMES);
    ScreenerFilters filters = filters(query);
    ScreenerSort sort = sort(query);
    SortOrder order = order(query, sort);
    VolumePeriod period = volumePeriod(query);
    boolean groupByIssuer =
        lookUp(
            query,
            "groupBy",
            text -> GROUP_BY_ISSUER.equals(text) ? Optional.of(true) : Optional.empty(),
            false);
    IssuerGroupKey group = group(query);
    if (groupByIssuer && group != null) {
      throw problem("The group parameter is not accepted with groupBy.");
    }
    String pageToken = capped(query, "pageToken", ScreenerListOptions.MAX_PAGE_TOKEN_LENGTH);
    if (pageToken != null && pageToken.isEmpty()) {
      // An empty token is the first page, as no token is
      pageToken = null;
    }
    return new BondListQuery(
        filters, new ScreenerListOptions(sort, order, period, groupByIssuer, group, pageToken));
  }

  /**
   * Reads the path ISIN and the query of a bond's position (LLD section 20.14, decision 0025): the
   * filter parameters and the list's {@code sort}, {@code order} and {@code volumePeriod}, by the
   * list's rules.
   *
   * @param isinText the path segment as routed
   * @param query each parameter name with its values in the order sent
   * @return the ISIN, the filters and the sort, defaults applied
   * @throws ApiProblemException {@code 400} for an ISIN that is not 12 letters or digits, {@code
   *     groupBy}, {@code group}, {@code pageToken} or any other parameter the route does not take,
   *     or a value the list would refuse
   */
  public BondPositionQuery parseBondPosition(String isinText, Map<String, List<String>> query) {
    if (!ISIN.matcher(isinText).matches()) {
      throw problem("The isin path segment is not valid.");
    }
    requireAccepted(query, POSITION_NAMES);
    ScreenerFilters filters = filters(query);
    ScreenerSort sort = sort(query);
    return new BondPositionQuery(
        Isin.of(isinText), filters, sort, order(query, sort), volumePeriod(query));
  }

  private static ScreenerSort sort(Map<String, List<String>> query) {
    return lookUp(query, "sort", ScreenerSort::forWireName, ScreenerSort.RATING);
  }

  private static SortOrder order(Map<String, List<String>> query, ScreenerSort sort) {
    return lookUp(query, "order", SortOrder::forWireName, sort.defaultOrder());
  }

  private static VolumePeriod volumePeriod(Map<String, List<String>> query) {
    return lookUp(query, "volumePeriod", VolumePeriod::forWireName, VolumePeriod.ONE_MONTH);
  }

  /**
   * Reads the query of the facets: the filter parameters and {@code issuerSearch}.
   *
   * @param query each parameter name with its values in the order sent
   * @return the filters and the issuer search text
   * @throws ApiProblemException {@code 400} for an unknown name, a list parameter, a value outside
   *     its allow-list or caps, or {@code couponMin > couponMax}
   */
  public FacetsQuery parseFacets(Map<String, List<String>> query) {
    requireAccepted(query, Set.of(ISSUER_SEARCH));
    return new FacetsQuery(
        filters(query), capped(query, ISSUER_SEARCH, ScreenerFacets.MAX_ISSUER_SEARCH_LENGTH));
  }

  /**
   * Reads the path ISIN and the query of one bond's details.
   *
   * @param isinText the path segment as routed
   * @param query each parameter name with its values in the order sent
   * @return the ISIN and the quantity
   * @throws ApiProblemException {@code 400} for an ISIN that is not 12 letters or digits, a
   *     parameter other than {@code quantity}, or a quantity that is not a whole number from 1 to
   *     10,000
   */
  public BondDetailQuery parseBondDetail(String isinText, Map<String, List<String>> query) {
    if (!ISIN.matcher(isinText).matches()) {
      throw problem("The isin path segment is not valid.");
    }
    for (String name : query.keySet()) {
      if (!QUANTITY_NAME.equals(name)) {
        throw problem("The query has an unknown parameter.");
      }
    }
    String text = single(query, QUANTITY_NAME);
    int quantity = 1;
    if (text != null) {
      if (!QUANTITY.matcher(text).matches()
          || Integer.parseInt(text) > CashFlowTable.MAX_QUANTITY) {
        throw invalid(QUANTITY_NAME);
      }
      quantity = Integer.parseInt(text);
    }
    return new BondDetailQuery(Isin.of(isinText), quantity);
  }

  /**
   * Parses a volume series request (LLD section 20.13, decision 0015): {@code scope} {@code BOND}
   * (default) or {@code ISSUER}, {@code period} a volume period (default {@code 3M}), {@code
   * bucket} {@code DAY} (default), {@code WEEK} or {@code MONTH}. Since decision 0018, {@code from}
   * and {@code to} choose the days instead of {@code period}, and {@code minUnits} and {@code
   * maxUnits} give the reader's own range per bar.
   *
   * @param isinText the path segment
   * @param query the query parameters
   * @return the parsed query
   * @throws ApiProblemException 400 for an invalid ISIN, an unknown name or an invalid value
   */
  public VolumesQuery parseVolumes(String isinText, Map<String, List<String>> query) {
    if (!ISIN.matcher(isinText).matches()) {
      throw problem("The isin path segment is not valid.");
    }
    for (String name : query.keySet()) {
      if (!VOLUMES_NAMES.contains(name)) {
        throw problem("The query has an unknown parameter.");
      }
    }
    return new VolumesQuery(
        Isin.of(isinText),
        choice(query, SCOPE_NAME, VolumeScope::forWireName, VolumeScope.BOND),
        window(query),
        choice(query, BUCKET_NAME, VolumeBucket::forWireName, VolumeBucket.DAY),
        range(query));
  }

  private static VolumeWindow window(Map<String, List<String>> query) {
    LocalDate from = date(query, "from");
    LocalDate to = date(query, "to");
    if (from == null && to == null) {
      return VolumeWindow.of(
          choice(query, PERIOD_NAME, ScreenerQueryParser::seriesPeriod, VolumePeriod.THREE_MONTHS));
    }
    if (single(query, PERIOD_NAME) != null) {
      throw problem("The period parameter is not accepted with from or to.");
    }
    if (from != null && to != null && from.isAfter(to)) {
      throw problem("The from parameter must not exceed to.");
    }
    return new VolumeWindow(null, from, to);
  }

  private static @Nullable LocalDate date(Map<String, List<String>> query, String name) {
    String text = single(query, name);
    if (text == null) {
      return null;
    }
    if (!DAY.matcher(text).matches()) {
      throw invalid(name);
    }
    try {
      return LocalDate.parse(text);
    } catch (DateTimeParseException e) {
      throw invalid(name);
    }
  }

  private static @Nullable VolumeRange range(Map<String, List<String>> query) {
    BigInteger min = units(query, "minUnits");
    BigInteger max = units(query, "maxUnits");
    if (min == null && max == null) {
      return null;
    }
    if (min != null && max != null && min.compareTo(max) > 0) {
      throw problem("The minUnits parameter must not exceed maxUnits.");
    }
    return new VolumeRange(min, max);
  }

  private static @Nullable BigInteger units(Map<String, List<String>> query, String name) {
    String text = single(query, name);
    if (text == null) {
      return null;
    }
    if (!UNITS.matcher(text).matches()) {
      throw invalid(name);
    }
    return new BigInteger(text);
  }

  /** A volume series' period: a volume period of at least a week, as the read OpenAPI lists. */
  private static Optional<VolumePeriod> seriesPeriod(String wireName) {
    return VolumePeriod.forWireName(wireName).filter(period -> period != VolumePeriod.ONE_DAY);
  }

  private static <T> T choice(
      Map<String, List<String>> query,
      String name,
      Function<String, Optional<T>> byWireName,
      T fallback) {
    String text = single(query, name);
    return text == null ? fallback : byWireName.apply(text).orElseThrow(() -> invalid(name));
  }

  private static void requireAccepted(Map<String, List<String>> query, Set<String> routeNames) {
    for (String name : query.keySet()) {
      if (FILTER_NAMES.contains(name) || routeNames.contains(name)) {
        continue;
      }
      // Only a name of this API is shown; any other name is the caller's text
      if (LIST_NAMES.contains(name) || ISSUER_SEARCH.equals(name) || QUANTITY_NAME.equals(name)) {
        throw problem("The " + name + " parameter is not accepted by this route.");
      }
      throw problem("The query has an unknown parameter.");
    }
  }

  private static ScreenerFilters filters(Map<String, List<String>> query) {
    return new ScreenerFilters(
        searchText(query),
        names(query, "issuer", ScreenerFilters.MAX_ISSUERS, ScreenerFilters.MAX_ISSUER_LENGTH),
        enums(query, "ratingGrade", RatingGrade.values()),
        enums(query, "ratingAgency", RatingAgencyGroup.values()),
        couponRange(query),
        maturityRange(query),
        flag(query, "includeMatured"),
        enums(query, "issuerType", IssuerType.values()),
        enums(query, "security", Backing.values()),
        enums(query, "seniority", RepaymentPriority.values()),
        enums(query, "interestFrequency", InterestFrequency.values()),
        enums(query, "structure", Structure.values()),
        flag(query, "hideDefaults"),
        priceRange(query),
        flag(query, "creditEnhanced"),
        names(
            query, "industry", ScreenerFilters.MAX_INDUSTRIES, ScreenerFilters.MAX_INDUSTRY_LENGTH),
        flag(query, "industryNotKnown"),
        enums(query, "taxTreatment", TaxTreatment.values()),
        enums(query, "sharesListed", SharesListed.values()));
  }

  private static @Nullable String searchText(Map<String, List<String>> query) {
    String text = single(query, "q");
    if (text == null) {
      return null;
    }
    String trimmed = stripWhiteSpace(text);
    if (trimmed.isEmpty()) {
      return null;
    }
    if (trimmed.length() > ScreenerFilters.MAX_QUERY_LENGTH) {
      throw tooLong("q");
    }
    return trimmed;
  }

  /**
   * The values of a repeated name parameter ({@code issuer}, or {@code industry} since decision
   * 0024): at most {@code maxValues}, each 1 to {@code maxLength} characters.
   */
  private static Set<String> names(
      Map<String, List<String>> query, String name, int maxValues, int maxLength) {
    List<String> names = distinct(query, name);
    if (names.size() > maxValues) {
      throw problem("The " + name + " parameter has too many values.");
    }
    for (String value : names) {
      if (value.isEmpty()) {
        throw invalid(name);
      }
      if (value.length() > maxLength) {
        throw tooLong(name);
      }
    }
    return new LinkedHashSet<>(names);
  }

  private static <E extends Enum<E>> Set<E> enums(
      Map<String, List<String>> query, String name, E[] allowed) {
    Set<E> chosen = new LinkedHashSet<>();
    for (String text : distinct(query, name)) {
      chosen.add(
          Arrays.stream(allowed)
              .filter(value -> value.name().equals(text))
              .findFirst()
              .orElseThrow(() -> invalid(name)));
    }
    return chosen;
  }

  private static CouponRange couponRange(Map<String, List<String>> query) {
    BigDecimal min = gridValue(query, "couponMin", CouponRange.OPEN_TOP, BigDecimal.ZERO);
    BigDecimal max = gridValue(query, "couponMax", CouponRange.OPEN_TOP, CouponRange.OPEN_TOP);
    requireOrdered(min, max, "couponMin", "couponMax");
    return new CouponRange(min, max);
  }

  private static MaturityRange maturityRange(Map<String, List<String>> query) {
    BigDecimal top = MaturityRange.OPEN_TOP;
    BigDecimal min = gridValue(query, "maturityMinYears", top, BigDecimal.ZERO);
    BigDecimal max = gridValue(query, "maturityMaxYears", top, top);
    requireOrdered(min, max, "maturityMinYears", "maturityMaxYears");
    return new MaturityRange(min, max);
  }

  private static PriceRange priceRange(Map<String, List<String>> query) {
    BigDecimal min = price(query, "priceMin");
    BigDecimal max = price(query, "priceMax");
    if (min != null && max != null) {
      requireOrdered(min, max, "priceMin", "priceMax");
    }
    return new PriceRange(min, max);
  }

  private static @Nullable BigDecimal price(Map<String, List<String>> query, String name) {
    String text = single(query, name);
    if (text == null) {
      return null;
    }
    if (!PRICE.matcher(text).matches()) {
      throw invalid(name);
    }
    return new BigDecimal(text);
  }

  private static BigDecimal gridValue(
      Map<String, List<String>> query, String name, BigDecimal top, BigDecimal absent) {
    String text = single(query, name);
    if (text == null) {
      return absent;
    }
    if (!DECIMAL.matcher(text).matches()) {
      throw invalid(name);
    }
    BigDecimal value = new BigDecimal(text);
    if (value.compareTo(top) > 0 || value.remainder(QUARTER).signum() != 0) {
      throw invalid(name);
    }
    return value;
  }

  private static void requireOrdered(
      BigDecimal min, BigDecimal max, String minName, String maxName) {
    if (min.compareTo(max) > 0) {
      throw problem("The " + minName + " parameter must not exceed " + maxName + ".");
    }
  }

  private static boolean flag(Map<String, List<String>> query, String name) {
    return lookUp(
        query,
        name,
        text -> Stream.of(true, false).filter(value -> value.toString().equals(text)).findFirst(),
        false);
  }

  private static @Nullable IssuerGroupKey group(Map<String, List<String>> query) {
    String text = capped(query, "group", IssuerGroupKey.MAX_LENGTH);
    if (text == null) {
      return null;
    }
    return IssuerGroupKey.decode(text).orElseThrow(() -> invalid("group"));
  }

  private static <T> T lookUp(
      Map<String, List<String>> query,
      String name,
      Function<String, Optional<T>> allowList,
      T absent) {
    String text = single(query, name);
    return text == null ? absent : allowList.apply(text).orElseThrow(() -> invalid(name));
  }

  private static @Nullable String capped(
      Map<String, List<String>> query, String name, int maxLength) {
    String text = single(query, name);
    if (text != null && text.length() > maxLength) {
      throw tooLong(name);
    }
    return text;
  }

  private static @Nullable String single(Map<String, List<String>> query, String name) {
    List<String> values = distinct(query, name);
    if (values.size() > 1) {
      throw problem("The " + name + " parameter must have one value.");
    }
    return values.isEmpty() ? null : values.getFirst();
  }

  private static List<String> distinct(Map<String, List<String>> query, String name) {
    List<String> values = query.get(name);
    return values == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(values));
  }

  /** Strips Unicode whitespace from both ends without a backtracking pattern. */
  private static String stripWhiteSpace(String text) {
    Matcher white = WHITE_SPACE.matcher(text);
    int start = 0;
    int end = text.length();
    while (start < end && white.region(start, start + 1).matches()) {
      start++;
    }
    while (end > start && white.region(end - 1, end).matches()) {
      end--;
    }
    return text.substring(start, end);
  }

  private static ApiProblemException invalid(String name) {
    return problem("The " + name + " parameter is not valid.");
  }

  private static ApiProblemException tooLong(String name) {
    return problem("The " + name + " parameter is too long.");
  }

  private static ApiProblemException problem(String detail) {
    return new ApiProblemException(ProblemType.INVALID_REQUEST, detail);
  }
}
