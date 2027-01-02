package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.bondplatform.dataprocessing.screener.application.DatedBondPosition;
import com.bondplatform.dataprocessing.screener.application.DatedScreenerFacets;
import com.bondplatform.dataprocessing.screener.application.GetScreenerBondDetail;
import com.bondplatform.dataprocessing.screener.application.GetScreenerBondPosition;
import com.bondplatform.dataprocessing.screener.application.GetScreenerFacets;
import com.bondplatform.dataprocessing.screener.application.GetScreenerVolumes;
import com.bondplatform.dataprocessing.screener.application.InvalidPageTokenException;
import com.bondplatform.dataprocessing.screener.application.IssuerNotOnRecordException;
import com.bondplatform.dataprocessing.screener.application.ListScreenerBonds;
import com.bondplatform.dataprocessing.screener.application.ScreenerBondList;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyUnavailableException;
import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.BondDetail;
import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.screener.domain.BondPosition;
import com.bondplatform.dataprocessing.screener.domain.BondYield;
import com.bondplatform.dataprocessing.screener.domain.CashFlowScheduler;
import com.bondplatform.dataprocessing.screener.domain.CashFlowTable;
import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.screener.domain.DataAge;
import com.bondplatform.dataprocessing.screener.domain.DatedVolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroup;
import com.bondplatform.dataprocessing.screener.domain.IssuerType;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.LiquidityStatistics;
import com.bondplatform.dataprocessing.screener.domain.Notch;
import com.bondplatform.dataprocessing.screener.domain.OriginSecrets;
import com.bondplatform.dataprocessing.screener.domain.OutstandingFaceValue;
import com.bondplatform.dataprocessing.screener.domain.PurchaseSums;
import com.bondplatform.dataprocessing.screener.domain.RatingAgencyGroup;
import com.bondplatform.dataprocessing.screener.domain.RatingGrade;
import com.bondplatform.dataprocessing.screener.domain.RepaymentPriority;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.CouponHistogram;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRating;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.SortOrder;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.Structure;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.TradingSummary;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.VolumeRange;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.screener.domain.VolumeSeries;
import com.bondplatform.dataprocessing.screener.domain.VolumeWindow;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.adapter.web.GlobalExceptionHandler;
import com.bondplatform.dataprocessing.shared.adapter.web.ProblemDetailFactory;
import com.bondplatform.dataprocessing.shared.adapter.web.SecurityHeadersFilter;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.ModelAndView;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test case U-SCR-07 (LLD section 20.10) and the response mapping of LLD sections 20.7 and 20.8
 * (AC-7, AC-8): through the origin filter, the controller and the shared exception handler, a
 * {@code 200} carries {@code Cache-Control: public, max-age=60}, every problem carries {@code
 * no-store}, and no response carries a CORS header.
 */
class ScreenerControllerTest {

  private static final String SECRET = "controller-test-origin-value-0123456789";
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
  private static final LocalDate AS_OF = LocalDate.parse("2026-11-28");
  private static final LocalDate ANCHOR = LocalDate.parse("2026-11-27");
  private static final String MARKER = "zqxmarker";
  private static final List<String> BOND_PROPERTIES =
      List.of(
          "isin",
          "issuerName",
          "bseScripCode",
          "bseShortName",
          "rating",
          "ratings",
          "couponRate",
          "incomePerLakhFaceValuePerYear",
          "interestFrequency",
          "structure",
          "redemptionDate",
          "matured",
          "timeToMaturity",
          "lastTrade",
          "tradedVolume",
          "backing",
          "repaymentPriority",
          "issuerType",
          "industry",
          "taxTreatment",
          "sharesListed",
          "defaultOnRecord",
          "creditEnhanced",
          "ytm",
          "noYieldReason",
          "scheduleNote");
  private static final List<String> RATING_PROPERTIES =
      List.of("grade", "notch", "text", "agency", "agencyName", "ratingDate", "outlook");
  private static final List<String> GROUP_PROPERTIES =
      List.of(
          "groupKey",
          "issuerName",
          "bondCount",
          "bestRating",
          "worstRating",
          "couponRange",
          "maturityRange",
          "tradedVolume",
          "issuerType",
          "defaultOnRecordCount",
          "bond");

  /** Words that would show a field this API never returns (AC-7, AC-8, LLD section 20.1). */
  private static final List<String> FORBIDDEN_WORDS =
      List.of(
          "yield",
          "nse",
          "symbol",
          "bsename",
          "outstanding",
          "principal",
          "s3",
          "bucket",
          "url",
          "source",
          "location",
          "presigned",
          "versionid");

  private final ListScreenerBonds listBonds = mock(ListScreenerBonds.class);
  private final GetScreenerFacets getFacets = mock(GetScreenerFacets.class);
  private final GetScreenerBondDetail getBondDetail = mock(GetScreenerBondDetail.class);
  private final GetScreenerVolumes getVolumes = mock(GetScreenerVolumes.class);
  private final GetScreenerBondPosition getPosition = mock(GetScreenerBondPosition.class);
  private final MockMvc http =
      MockMvcBuilders.standaloneSetup(
              new ScreenerController(
                  new ScreenerQueryParser(),
                  listBonds,
                  getFacets,
                  getBondDetail,
                  getVolumes,
                  getPosition))
          .setControllerAdvice(
              new GlobalExceptionHandler(new ProblemDetailFactory(UUID::randomUUID)))
          .addFilters(new SecurityHeadersFilter(), originFilter())
          .build();

  /**
   * U-SCR-07, decision 0014: one bond's details are public for 60 seconds, carry every property
   * with every amount worked out, and pass the path ISIN and quantity to the use case.
   */
  @Test
  void bondDetailIsPublicForSixtySecondsWithEveryPropertyAndWorkedOutAmounts() throws Exception {
    ScreenerBond bond = fullBond();
    CashFlowTable table =
        CashFlowScheduler.schedule(
            List.of(
                new StoredCashFlow(
                    "Full Redemption",
                    LocalDate.parse("2029-06-08"),
                    null,
                    new BigDecimal("1089400.0"),
                    null,
                    Instant.parse("2026-01-01T00:00:00Z"))),
            new BigDecimal("1000000"),
            AS_OF,
            3);
    BondDetail detail =
        new BondDetail(
            ANCHOR,
            AS_OF,
            bond,
            LocalDate.parse("2019-06-10"),
            new BondDetail.SecurityCover(new BigDecimal("100"), "Principal"),
            List.of(new BondDetailFacts.CollateralAsset("Receivables", null, null)),
            TradingSummary.of(bond, List.of(bond)),
            table,
            DataAge.of(ANCHOR, AS_OF),
            false,
            OutstandingFaceValue.resolve(
                table.faceValueAtAsOf(), false, new BigDecimal("1000000"), null),
            PurchaseSums.of(bond.closePrice(), table),
            BondYield.notYetComputed(),
            new BondDetail.Issuer(
                null, SharesListed.NOT_KNOWN, null, BondDetail.IndustryLevels.NONE),
            BondDetail.Issue.NONE,
            new BondDetail.Tax(null, null),
            new BondDetail.Guarantee(null, List.of()),
            new BondDetail.Redemption(null, null, null, null));
    when(getBondDetail.find(Isin.of("INE831R08076"), 3)).thenReturn(Optional.of(detail));

    MockHttpServletResponse response = send(get("/v1/screener/bonds/ine831r08076?quantity=3"));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("public, max-age=60");
    assertNoCorsHeader(response);
    JsonNode body = JSON.readTree(response.getContentAsString());
    assertThat(body.propertyNames())
        .containsExactly(
            "latestTradeDate",
            "asOfDate",
            "volumePeriod",
            "bond",
            "lastTradeAgeDays",
            "priceStale",
            "thinlyTraded",
            "outstandingFaceValue",
            "issueDate",
            "securityCover",
            "collateralAssets",
            "trading",
            "cashFlows",
            "yieldToMaturity",
            "names",
            "issuer",
            "issue",
            "tax",
            "guarantee",
            "redemption");
    assertThat(body.get("bond").propertyNames()).containsExactlyElementsOf(BOND_PROPERTIES);
    // Decision 0024: every part present with every property, null or empty without a source
    assertThat(body.get("names").propertyNames())
        .containsExactly("bondName", "bseShortName", "formerIssuerNames");
    assertThat(body.at("/names/bondName").asString()).isEqualTo("ABHFL 8.94% 2029");
    assertThat(body.at("/names/bseShortName").asString()).isEqualTo("ABHFL8.94");
    assertThat(body.at("/names/formerIssuerNames/0").asString()).isEqualTo("ABHFL OLD NAME");
    assertThat(body.get("issuer").propertyNames())
        .containsExactly("cin", "sharesListed", "nature", "industry");
    assertThat(body.at("/issuer/industry").propertyNames())
        .containsExactly("macro", "sector", "industry", "basicIndustry");
    assertThat(body.at("/issuer/sharesListed").asString()).isEqualTo("NOT_KNOWN");
    assertThat(body.get("issue").propertyNames())
        .containsExactly(
            "mode", "scheduledOpeningDate", "scheduledClosingDate", "actualClosingDate");
    assertThat(body.get("tax").propertyNames()).containsExactly("taxFree", "incomeTaxSection");
    assertThat(body.at("/tax/taxFree").isNull()).isTrue();
    assertThat(body.get("guarantee").propertyNames()).containsExactly("status", "guarantors");
    assertThat(body.at("/guarantee/guarantors").isEmpty()).isTrue();
    assertThat(body.get("redemption").propertyNames())
        .containsExactly("type", "defaulted", "callOption", "putOption");
    assertThat(body.at("/redemption/callOption").isNull()).isTrue();
    assertThat(body.get("volumePeriod").asString()).isEqualTo("1M");
    assertThat(body.at("/securityCover/value/value").decimalValue()).isEqualByComparingTo("100");
    assertThat(body.at("/securityCover/basis").asString()).isEqualTo("Principal");
    assertThat(body.at("/collateralAssets/0").propertyNames())
        .containsExactly("assetType", "description", "remarks");
    assertThat(body.at("/trading").propertyNames()).containsExactly("issuerBondCount", "periods");
    assertThat(body.at("/trading/periods"))
        .extracting(period -> period.get("period").asString())
        .containsExactly("1W", "1M", "3M", "6M");
    assertThat(body.at("/cashFlows").propertyNames())
        .containsExactly(
            "quantity",
            "payments",
            "totalPerBond",
            "totalForQuantity",
            "youPay",
            "youReceive",
            "youEarn",
            "youGetBack");
    assertThat(body.at("/cashFlows/quantity").asInt()).isEqualTo(3);
    assertThat(body.at("/cashFlows/payments/0/kind").asString()).isEqualTo("FULL_REDEMPTION");
    assertThat(body.at("/cashFlows/payments/0/perBond/interest").toString()).isEqualTo("89400.0");
    assertThat(body.at("/cashFlows/payments/0/forQuantity/total").toString())
        .isEqualTo("3268200.0");
    assertThat(body.at("/cashFlows/totalForQuantity/principal").toString()).isEqualTo("3000000");
    // Decision 0016: the derived values, worked out by the use case and written as sent
    assertThat(body.get("lastTradeAgeDays").asInt()).isEqualTo(1);
    assertThat(body.get("priceStale").asBoolean()).isFalse();
    assertThat(body.get("thinlyTraded").asBoolean()).isFalse();
    assertThat(body.get("outstandingFaceValue").propertyNames())
        .containsExactly("value", "basis", "changedOn");
    assertThat(body.at("/outstandingFaceValue/basis").asString()).isEqualTo("ORIGINAL_FACE_VALUE");
    assertThat(body.at("/cashFlows/youPay").toString()).isEqualTo("342600.00");
    assertThat(body.at("/cashFlows/youReceive").toString()).isEqualTo("3268200.0");
    assertThat(body.at("/cashFlows/youGetBack/comparedWithYouPay").asString()).isEqualTo("MORE");
    String text = response.getContentAsString().toLowerCase(Locale.ROOT);
    FORBIDDEN_WORDS.stream()
        .filter(
            word ->
                !word.equals("principal") && !word.equals("outstanding") && !word.equals("yield"))
        .forEach(word -> assertThat(text).doesNotContain("\"" + word));
    // The only text starting "outstanding is the property naming the face value on the as-of date
    assertThat(text.split("\"outstanding", -1)).hasSize(2);
    assertThat(text).contains("\"outstandingfacevalue\"");
    // Decision 0020: the only text starting "yield is the property yieldToMaturity; the yields
    // themselves are asserted by path
    assertThat(text.split("\"yield", -1)).hasSize(2);
    assertThat(text).contains("\"yieldtomaturity\"");
    assertThat(body.get("yieldToMaturity").propertyNames())
        .containsExactly(
            "status",
            "reason",
            "priceDate",
            "priceAgeDays",
            "settlementDate",
            "cleanPrice",
            "accruedInterest",
            "dirtyPrice",
            "vwapPrice",
            "streetYieldCompounding",
            "priceBasis",
            "priceBasisSource",
            "xirr",
            "streetYield",
            "vwapYield",
            "calculationVersion",
            "computedAt");
    assertThat(body.at("/yieldToMaturity/status").asString()).isEqualTo("UNAVAILABLE");
    assertThat(body.at("/yieldToMaturity/xirr/reason").asString()).isEqualTo("NOT_YET_COMPUTED");
    assertThat(body.at("/yieldToMaturity/priceDate").asString()).isEqualTo("2026-11-27");
    assertThat(body.at("/yieldToMaturity/priceAgeDays").asInt()).isEqualTo(1);
    assertThat(body.at("/bond/ytm/value").decimalValue()).isEqualByComparingTo("0.076949999999");
    assertThat(body.at("/bond/ytm/percent").toString()).isEqualTo("7.69");
  }

  /** U-SCR-07, decision 0014: a bond outside the universe is a no-store 404 problem. */
  @Test
  void bondDetailOutsideTheUniverseIsNotFound() throws Exception {
    when(getBondDetail.find(any(), anyInt())).thenReturn(Optional.empty());

    MockHttpServletResponse response = send(get("/v1/screener/bonds/INE000000000"));

    JsonNode problem = assertProblem(response, 404, "NOT_FOUND");
    assertThat(problem.get("detail").asString()).isEqualTo("No screener bond has this ISIN.");
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
  }

  /**
   * U-SCR-07, decision 0015: a volume series is public for 60 seconds and carries every bar's units
   * and height, the total and the band, as worked out by the use case.
   */
  @Test
  void volumesArePublicForSixtySecondsWithEveryBarWorkedOut() throws Exception {
    LocalDate day = LocalDate.parse("2026-11-26");
    DailyVolumes volumes =
        new DailyVolumes(List.of(day, ANCHOR), Map.of(day, BigInteger.valueOf(40)));
    DatedVolumeSeries series =
        new DatedVolumeSeries(
            ANCHOR,
            AS_OF,
            VolumeScope.ISSUER,
            VolumePeriod.ONE_WEEK,
            VolumeBucket.DAY,
            LocalDate.parse("2026-11-21"),
            ANCHOR,
            2,
            VolumeSeries.of(volumes, VolumeBucket.DAY),
            LiquidityStatistics.of(volumes),
            null);
    when(getVolumes.find(
            Isin.of("INE831R08076"),
            VolumeScope.ISSUER,
            VolumeWindow.of(VolumePeriod.ONE_WEEK),
            VolumeBucket.DAY,
            null))
        .thenReturn(Optional.of(series));

    MockHttpServletResponse response =
        send(get("/v1/screener/bonds/INE831R08076/volumes?scope=ISSUER&period=1W"));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("public, max-age=60");
    assertNoCorsHeader(response);
    JsonNode body = JSON.readTree(response.getContentAsString());
    assertThat(body.get("latestTradeDate").asString()).isEqualTo(ANCHOR.toString());
    assertThat(body.get("scope").asString()).isEqualTo("ISSUER");
    assertThat(body.get("period").asString()).isEqualTo("1W");
    assertThat(body.get("bucket").asString()).isEqualTo("DAY");
    assertThat(body.get("firstDay").asString()).isEqualTo("2026-11-21");
    assertThat(body.get("bondCount").asInt()).isEqualTo(2);
    assertThat(body.get("totalUnits").asInt()).isEqualTo(40);
    assertThat(body.get("bars")).hasSize(2);
    assertThat(body.get("bars").get(0).get("units").asInt()).isEqualTo(40);
    assertThat(body.get("bars").get(0).get("heightPercent").asInt()).isEqualTo(100);
    assertThat(body.get("bars").get(1).get("heightPercent").asInt()).isZero();
    assertThat(body.get("band").get("low").asInt()).isZero();
    assertThat(body.get("band").get("high").asInt()).isEqualTo(40);
    assertThat(body.get("statistics").propertyNames())
        .containsExactly(
            "firstTradedDay", "marketDays", "daysTraded", "longestNoTradeDays", "lastTradedDay");
    assertThat(body.at("/statistics/firstTradedDay").asString()).isEqualTo(day.toString());
    assertThat(body.at("/statistics/longestNoTradeDays").asInt()).isEqualTo(1);
  }

  /** Review R7: a window without market days is a 200 with no bars and a null band. */
  @Test
  void volumesOfWindowWithoutMarketDaysHaveNoBarsAndNullBand() throws Exception {
    when(getVolumes.find(any(), any(), any(), any(), any()))
        .thenReturn(
            Optional.of(
                new DatedVolumeSeries(
                    ANCHOR,
                    AS_OF,
                    VolumeScope.BOND,
                    VolumePeriod.THREE_MONTHS,
                    VolumeBucket.WEEK,
                    LocalDate.parse("2026-08-28"),
                    ANCHOR,
                    1,
                    VolumeSeries.of(new DailyVolumes(List.of(), Map.of()), VolumeBucket.WEEK),
                    LiquidityStatistics.of(new DailyVolumes(List.of(), Map.of())),
                    null)));

    JsonNode body =
        JSON.readTree(
            send(get("/v1/screener/bonds/INE831R08076/volumes?bucket=WEEK")).getContentAsString());

    assertThat(body.get("bars")).isEmpty();
    assertThat(body.get("totalUnits").asInt()).isZero();
    assertThat(body.has("band")).isTrue();
    assertThat(body.get("band").isNull()).isTrue();
  }

  /**
   * U-SCR-84, decision 0045: the reader's size range reaches the use case, which marks the chart.
   */
  @Test
  void volumesPassTheReadersSizeRangeToTheUseCase() throws Exception {
    when(getVolumes.find(any(), any(), any(), any(), any())).thenReturn(Optional.empty());

    send(get("/v1/screener/bonds/INE831R08076/volumes?minUnits=10&maxUnits=500"));

    verify(getVolumes)
        .find(
            Isin.of("INE831R08076"),
            VolumeScope.BOND,
            VolumeWindow.of(VolumePeriod.THREE_MONTHS),
            VolumeBucket.DAY,
            new VolumeRange(BigInteger.TEN, BigInteger.valueOf(500)));
  }

  /** U-SCR-07, decision 0015: no series for a bond outside the universe or an unnamed issuer. */
  @Test
  void volumesOutsideTheUniverseOrWithoutAnIssuerNameAreNotFound() throws Exception {
    when(getVolumes.find(any(), any(), any(), any(), any()))
        .thenReturn(Optional.empty())
        .thenThrow(new IssuerNotOnRecordException());

    MockHttpServletResponse outside = send(get("/v1/screener/bonds/INE000000000/volumes"));
    MockHttpServletResponse nameless =
        send(get("/v1/screener/bonds/INE000000000/volumes?scope=ISSUER"));

    assertThat(assertProblem(outside, 404, "NOT_FOUND").get("detail").asString())
        .isEqualTo("No screener bond has this ISIN.");
    assertThat(assertProblem(nameless, 404, "NOT_FOUND").get("detail").asString())
        .isEqualTo("The bond has no issuer name on record.");
    assertThat(nameless.getHeaders("Cache-Control")).containsExactly("no-store");
  }

  /** U-SCR-07, decision 0015: a refused parameter is a 400 before the use case runs. */
  @Test
  void volumesWithRefusedParameterIsBadRequest() throws Exception {
    assertProblem(
        send(get("/v1/screener/bonds/INE831R08076/volumes?bucket=YEAR")), 400, "INVALID_REQUEST");
    verifyNoInteractions(getVolumes);
  }

  /** U-SCR-07, decision 0014: a refused ISIN or quantity is a 400 before the use case runs. */
  @Test
  void bondDetailWithRefusedIsinOrQuantityIsBadRequest() throws Exception {
    assertProblem(send(get("/v1/screener/bonds/INE-31R08076")), 400, "INVALID_REQUEST");
    assertProblem(send(get("/v1/screener/bonds/INE831R08076?quantity=0")), 400, "INVALID_REQUEST");
    verifyNoInteractions(getBondDetail);
  }

  @Test
  void bondPageIsPublicForSixtySecondsWithEveryPropertyAndNoCorsHeader() throws Exception {
    when(listBonds.list(any(), any(), any(), any(), anyBoolean(), any(), any()))
        .thenReturn(
            new ScreenerBondList(
                ANCHOR, AS_OF, VolumePeriod.ONE_MONTH, List.of(fullBond(), bareBond()), null, "t"));

    MockHttpServletResponse response =
        send(get("/v1/screener/bonds").header("Origin", "https://bonds.kagent.app"));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("public, max-age=60");
    assertNoCorsHeader(response);
    JsonNode body = JSON.readTree(response.getContentAsString());
    assertThat(body.propertyNames())
        .containsExactly(
            "latestTradeDate",
            "asOfDate",
            "latestTradeAgeDays",
            "stale",
            "volumePeriod",
            "items",
            "groups",
            "nextToken");
    assertThat(body.get("latestTradeDate").asString()).isEqualTo("2026-11-27");
    assertThat(body.get("latestTradeAgeDays").asInt()).isEqualTo(1);
    assertThat(body.get("stale").asBoolean()).isFalse();
    assertThat(body.get("asOfDate").asString()).isEqualTo("2026-11-28");
    assertThat(body.get("volumePeriod").asString()).isEqualTo("1M");
    assertThat(body.get("groups").isNull()).isTrue();
    assertThat(body.get("nextToken").asString()).isEqualTo("t");

    JsonNode full = body.at("/items/0");
    assertThat(full.propertyNames()).containsExactlyElementsOf(BOND_PROPERTIES);
    assertThat(full.get("isin").asString()).isEqualTo("INE831R08076");
    assertThat(full.get("bseScripCode").asString()).isEqualTo("976009");
    assertThat(full.get("rating").propertyNames()).containsExactlyElementsOf(RATING_PROPERTIES);
    assertThat(full.at("/rating/grade").asString()).isEqualTo("AA");
    assertThat(full.at("/rating/notch").asString()).isEqualTo("AA+");
    assertThat(full.at("/rating/text").asString()).isEqualTo("IND AA+/Stable");
    assertThat(full.at("/rating/agency").asString()).isEqualTo("INDIA_RATINGS");
    assertThat(full.at("/rating/ratingDate").asString()).isEqualTo("2025-02-15");
    assertThat(full.at("/rating/outlook").asString()).isEqualTo("Stable");
    assertThat(full.get("ratings")).hasSize(2);
    assertThat(full.at("/ratings/1/notch").asString()).isEqualTo("BBB-");
    assertThat(full.at("/ratings/1/grade").asString()).isEqualTo("BBB");
    assertThat(full.at("/couponRate/value").decimalValue()).isEqualByComparingTo("8.94");
    assertThat(full.at("/couponRate/unit").asString()).isEqualTo("PERCENT");
    assertThat(full.get("incomePerLakhFaceValuePerYear").toString()).isEqualTo("8940.00");
    assertThat(full.get("interestFrequency").asString()).isEqualTo("YEARLY");
    assertThat(full.get("structure").asString()).isEqualTo("REGULAR");
    assertThat(full.get("redemptionDate").asString()).isEqualTo("2029-06-08");
    assertThat(full.at("/timeToMaturity/value").decimalValue()).isEqualByComparingTo("2.5");
    assertThat(full.at("/timeToMaturity/unit").asString()).isEqualTo("YEARS");
    assertThat(full.get("matured").asBoolean()).isFalse();
    assertThat(full.get("lastTrade").propertyNames())
        .containsExactly("tradeDate", "closePrice", "faceValue", "tradedVolume");
    assertThat(full.at("/lastTrade/closePrice").toString()).isEqualTo("114200.00");
    assertThat(full.at("/lastTrade/faceValue").toString()).isEqualTo("100000.00");
    assertThat(full.at("/lastTrade/tradedVolume").asLong()).isEqualTo(14);
    assertThat(full.get("tradedVolume").asLong()).as("the 1M volume").isEqualTo(120);
    assertThat(full.get("backing").asString()).isEqualTo("UNSECURED");
    assertThat(full.get("repaymentPriority").asString()).isEqualTo("SUBORDINATED");
    assertThat(full.get("issuerType").asString()).isEqualTo("NON_PSU");
    assertThat(full.get("defaultOnRecord").asBoolean()).isFalse();
    // Decision 0024: the row's four bond page values, and no other
    assertThat(full.get("bseShortName").asString()).isEqualTo("ABHFL8.94");
    assertThat(full.get("industry").asString()).isEqualTo("Housing Finance Company");
    assertThat(full.get("taxTreatment").asString()).isEqualTo("TAXABLE");
    assertThat(full.get("sharesListed").asString()).isEqualTo("NOT_LISTED");

    JsonNode bare = body.at("/items/1");
    assertThat(bare.propertyNames()).containsExactlyElementsOf(BOND_PROPERTIES);
    for (String name :
        List.of(
            "issuerName",
            "bseScripCode",
            "rating",
            "couponRate",
            "incomePerLakhFaceValuePerYear",
            "redemptionDate",
            "bseShortName",
            "industry")) {
      assertThat(bare.get(name).isNull()).as(name).isTrue();
    }
    assertThat(bare.get("taxTreatment").asString()).isEqualTo("NOT_KNOWN");
    assertThat(bare.get("sharesListed").asString()).isEqualTo("NOT_KNOWN");
    assertThat(bare.get("ratings")).hasSize(1);
    assertThat(bare.at("/ratings/0").propertyNames()).containsExactlyElementsOf(RATING_PROPERTIES);
    assertThat(bare.at("/ratings/0/notch").isNull()).isTrue();
    assertThat(bare.at("/ratings/0/grade").asString()).isEqualTo("UNRATED");
    assertThat(bare.at("/ratings/0/agencyName").isNull()).isTrue();
    assertThat(bare.at("/ratings/0/agency").asString()).isEqualTo("OTHER");
    assertThat(bare.at("/lastTrade/closePrice").isNull()).isTrue();
    assertThat(bare.at("/lastTrade/tradedVolume").isNull()).isTrue();
    assertThat(bare.get("tradedVolume").asLong()).isZero();
    assertNoForbiddenField(body);
  }

  @Test
  void groupPageMapsEveryAggregate() throws Exception {
    List<IssuerGroup> groups =
        IssuerGroup.groupByIssuer(
            List.of(fullBond(), bond("INE831R08084", null), bareBond()), VolumePeriod.ONE_WEEK);
    when(listBonds.list(any(), any(), any(), any(), anyBoolean(), any(), any()))
        .thenReturn(
            new ScreenerBondList(null, AS_OF, VolumePeriod.ONE_WEEK, List.of(), groups, null));

    MockHttpServletResponse response = send(get("/v1/screener/bonds?groupBy=issuer"));

    assertThat(response.getHeaders("Cache-Control")).containsExactly("public, max-age=60");
    JsonNode body = JSON.readTree(response.getContentAsString());
    assertThat(body.get("latestTradeDate").isNull()).isTrue();
    assertThat(body.get("latestTradeAgeDays").isNull()).isTrue();
    assertThat(body.get("stale").isNull()).isTrue();
    assertThat(body.get("volumePeriod").asString()).isEqualTo("1W");
    assertThat(body.get("items")).isEmpty();
    assertThat(body.get("nextToken").isNull()).isTrue();
    assertThat(body.get("groups")).hasSize(2);
    JsonNode named = body.at("/groups/0");
    assertThat(named.propertyNames()).containsExactlyElementsOf(GROUP_PROPERTIES);
    assertThat(named.get("groupKey").asString()).isEqualTo(groups.getFirst().groupKey().encode());
    assertThat(named.get("bondCount").asInt()).isEqualTo(2);
    assertThat(named.get("bestRating").propertyNames()).containsExactly("grade", "notch");
    assertThat(named.at("/bestRating/notch").asString()).isEqualTo("AA+");
    assertThat(named.at("/bestRating/grade").asString()).isEqualTo("AA");
    assertThat(named.at("/worstRating/notch").asString()).isEqualTo("BBB-");
    assertThat(named.at("/couponRange/min/value").decimalValue()).isEqualByComparingTo("7.5");
    assertThat(named.at("/couponRange/max/value").decimalValue()).isEqualByComparingTo("8.94");
    assertThat(named.at("/couponRange/max/unit").asString()).isEqualTo("PERCENT");
    assertThat(named.at("/maturityRange/earliest").asString()).isEqualTo("2027-01-01");
    assertThat(named.at("/maturityRange/latest").asString()).isEqualTo("2029-06-08");
    assertThat(named.get("tradedVolume").asLong()).as("the 1W volumes").isEqualTo(10);
    assertThat(named.get("issuerType").asString()).isEqualTo("NOT_KNOWN");
    assertThat(named.get("defaultOnRecordCount").asInt()).isZero();
    assertThat(named.get("bond").isNull()).isTrue();
    JsonNode unnamed = body.at("/groups/1");
    assertThat(unnamed.propertyNames()).containsExactlyElementsOf(GROUP_PROPERTIES);
    assertThat(unnamed.get("groupKey").asString()).isEqualTo("n");
    assertThat(unnamed.get("issuerName").isNull()).isTrue();
    for (String name : List.of("bestRating", "worstRating", "couponRange", "maturityRange")) {
      assertThat(unnamed.get(name).isNull()).as(name).isTrue();
    }
    assertThat(unnamed.at("/bond").propertyNames()).containsExactlyElementsOf(BOND_PROPERTIES);
    assertThat(unnamed.at("/bond/isin").asString()).isEqualTo("INE000000Z01");
    assertNoForbiddenField(body);
    // Test case U-SCR-07, task D-4b: the yield is only in the row's ytm, asserted by path
    assertThat(unnamed.at("/bond/ytm").propertyNames())
        .containsExactly("value", "percent", "reason");
    assertThat(unnamed.at("/bond/ytm/value").isNull()).isTrue();
    assertThat(unnamed.at("/bond/ytm/percent").isNull()).isTrue();
    assertThat(unnamed.at("/bond/ytm/reason").asString()).isEqualTo("NOT_YET_COMPUTED");
  }

  @Test
  void listParametersReachTheUseCaseParsed() throws Exception {
    when(listBonds.list(any(), any(), any(), any(), anyBoolean(), any(), any()))
        .thenReturn(
            new ScreenerBondList(ANCHOR, AS_OF, VolumePeriod.TWO_MONTHS, List.of(), null, null));

    MockHttpServletResponse response =
        send(get("/v1/screener/bonds?sort=coupon&volumePeriod=2M&pageToken="));

    assertThat(response.getStatus()).isEqualTo(200);
    verify(listBonds)
        .list(
            any(ScreenerFilters.class),
            eq(ScreenerSort.COUPON),
            eq(SortOrder.DESC),
            eq(VolumePeriod.TWO_MONTHS),
            eq(false),
            isNull(),
            isNull());
  }

  @Test
  void facetsArePublicForSixtySecondsWithTheWireNames() throws Exception {
    ScreenerBond bond = fullBond();
    ScreenerFacets facets =
        ScreenerFacets.of(List.of(bond, bareBond()), ScreenerFilters.NONE, AS_OF, null);
    when(getFacets.facets(any(), eq("adi")))
        .thenReturn(new DatedScreenerFacets(null, AS_OF, facets));

    MockHttpServletResponse response =
        send(get("/v1/screener/facets?issuerSearch=adi").header("Origin", "https://x.example"));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("public, max-age=60");
    assertNoCorsHeader(response);
    JsonNode body = JSON.readTree(response.getContentAsString());
    assertThat(body.propertyNames())
        .containsExactly(
            "latestTradeDate",
            "asOfDate",
            "latestTradeAgeDays",
            "stale",
            "totals",
            "groups",
            "issuers",
            "industries",
            "industryNotKnownCount",
            "couponHistogram",
            "maturityHistogram",
            "priceHistogram",
            "creditEnhancedCount");
    assertThat(body.get("latestTradeDate").isNull()).isTrue();
    assertThat(body.get("latestTradeAgeDays").isNull()).isTrue();
    assertThat(body.get("stale").isNull()).isTrue();
    assertThat(body.get("totals").propertyNames())
        .containsExactly("matching", "ratedAOrBetter", "issuers");
    assertThat(body.at("/totals/matching").asInt()).isEqualTo(2);
    assertThat(body.at("/totals/ratedAOrBetter").asInt()).isEqualTo(1);
    assertThat(body.at("/totals/issuers").asInt()).isEqualTo(1);
    assertThat(body.get("groups").propertyNames())
        .containsExactly(
            "ratingGrade",
            "ratingAgency",
            "issuerType",
            "security",
            "seniority",
            "interestFrequency",
            "structure",
            "taxTreatment",
            "sharesListed");
    assertThat(body.at("/groups/taxTreatment"))
        .extracting(chip -> chip.get("value").asString())
        .containsExactly("TAX_FREE", "TAXABLE", "NOT_KNOWN");
    assertThat(body.at("/groups/taxTreatment/1/count").asInt()).isEqualTo(1);
    assertThat(body.at("/groups/sharesListed"))
        .extracting(chip -> chip.get("value").asString())
        .containsExactly("LISTED", "NOT_LISTED", "NOT_KNOWN");
    assertThat(body.at("/groups/sharesListed/1/count").asInt()).isEqualTo(1);
    assertThat(body.at("/industries/0").propertyNames()).containsExactly("name", "count");
    assertThat(body.at("/industries/0/name").asString()).isEqualTo("Housing Finance Company");
    assertThat(body.at("/industries/0/count").asInt()).isEqualTo(1);
    assertThat(body.at("/industryNotKnownCount").asInt()).isEqualTo(1);
    assertThat(body.at("/groups/ratingGrade"))
        .extracting(chip -> chip.get("value").asString())
        .containsExactly("AAA", "AA", "A", "BBB", "BELOW_BBB", "DEFAULT", "UNRATED");
    assertThat(body.at("/groups/ratingGrade/1/count").asInt()).isEqualTo(1);
    assertThat(body.at("/groups/ratingAgency"))
        .extracting(chip -> chip.get("value").asString())
        .containsExactly("CRISIL", "ICRA", "INDIA_RATINGS", "CARE", "OTHER");
    assertThat(body.at("/groups/security")).hasSize(3);
    assertThat(body.at("/priceHistogram/bins")).hasSize(17);
    assertThat(body.at("/priceHistogram/bins/0/from").isNumber()).isTrue();
    assertThat(body.at("/priceHistogram/bins/16/to").isNull()).isTrue();
    assertThat(body.at("/creditEnhancedCount").isInt()).isTrue();
    assertThat(body.at("/groups/seniority")).hasSize(3);
    assertThat(body.at("/groups/issuerType")).hasSize(3);
    assertThat(body.at("/groups/interestFrequency")).hasSize(6);
    assertThat(body.at("/groups/structure")).hasSize(4);
    assertThat(body.at("/issuers/0").propertyNames()).containsExactly("name", "count");
    assertThat(body.at("/couponHistogram/bins")).hasSize(32);
    assertThat(body.at("/couponHistogram/bins/0").propertyNames())
        .containsExactly("from", "to", "count");
    assertThat(body.at("/couponHistogram/bins/31/to").isNull()).isTrue();
    assertThat(body.at("/couponHistogram/unknownCount").asInt()).isEqualTo(1);
    assertThat(body.at("/maturityHistogram/bins")).hasSize(20);
    assertThat(body.at("/maturityHistogram/bins/0").propertyNames())
        .containsExactly("fromMonths", "toMonths", "count");
    assertThat(body.at("/maturityHistogram/bins/19/toMonths").isNull()).isTrue();
    assertThat(body.at("/maturityHistogram").propertyNames())
        .containsExactly("bins", "unknownCount", "maturedCount");
    assertNoForbiddenField(body);
  }

  static Stream<Arguments> problems() {
    return Stream.of(
        Arguments.of(
            "unknown parameter",
            get("/v1/screener/bonds?" + MARKER + "=1"),
            400,
            "INVALID_REQUEST"),
        Arguments.of(
            "value outside its allow-list",
            get("/v1/screener/facets?ratingGrade=" + MARKER),
            400,
            "INVALID_REQUEST"),
        Arguments.of(
            "list parameter sent to the facets",
            get("/v1/screener/facets?sort=rating"),
            400,
            "INVALID_REQUEST"),
        Arguments.of("method not allowed", post("/v1/screener/bonds"), 405, "METHOD_NOT_ALLOWED"),
        Arguments.of("unknown screener path", get("/v1/screener/" + MARKER), 404, "NOT_FOUND"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("problems")
  void everyProblemIsNoStoreAndTouchesNoUseCase(
      String name, MockHttpServletRequestBuilder request, int status, String code)
      throws Exception {
    MockHttpServletResponse response = send(request);

    assertProblem(response, status, code);
    verifyNoInteractions(listBonds, getFacets, getPosition);
  }

  /**
   * U-SCR-39 (decision 0025): a position is public for 60 seconds with every property, and the
   * filters and sort reach the use case parsed as the list parses them.
   */
  @Test
  void positionIsPublicForSixtySecondsWithEveryPropertyAndParsedQuery() throws Exception {
    ScreenerBond previous = bond("INE020B08BU9", null);
    when(getPosition.find(
            Isin.of("INE831R08076"),
            new ScreenerQueryParser()
                .parseBondList(
                    Map.of("industry", List.of("Housing Finance Company"), "q", List.of("abhfl")))
                .filters(),
            ScreenerSort.ISSUER,
            SortOrder.DESC,
            VolumePeriod.THREE_MONTHS))
        .thenReturn(
            Optional.of(
                new DatedBondPosition(ANCHOR, AS_OF, new BondPosition(2, 2, previous, null))));

    MockHttpServletResponse response =
        send(
            get(
                "/v1/screener/bonds/ine831r08076/position?sort=issuer&order=desc"
                    + "&volumePeriod=3M&industry=Housing Finance Company&q=abhfl"));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("public, max-age=60");
    assertNoCorsHeader(response);
    JsonNode body = JSON.readTree(response.getContentAsString());
    assertThat(body.propertyNames())
        .containsExactly(
            "latestTradeDate", "asOfDate", "isin", "position", "total", "previous", "next");
    assertThat(body.get("latestTradeDate").asString()).isEqualTo("2026-11-27");
    assertThat(body.get("asOfDate").asString()).isEqualTo("2026-11-28");
    assertThat(body.get("isin").asString()).isEqualTo("INE831R08076");
    assertThat(body.get("position").asInt()).isEqualTo(2);
    assertThat(body.get("total").asInt()).isEqualTo(2);
    assertThat(body.get("previous").propertyNames()).containsExactly("isin", "issuerName");
    assertThat(body.at("/previous/isin").asString()).isEqualTo("INE020B08BU9");
    assertThat(body.at("/previous/issuerName").asString())
        .isEqualTo("ADITYA BIRLA HOUSING FINANCE LIMITED");
    assertThat(body.get("next").isNull()).isTrue();
  }

  /** U-SCR-39: a bond outside the list has a null position and neighbours, and the total. */
  @Test
  void positionOutsideTheListIsNullWithTheTotal() throws Exception {
    when(getPosition.find(any(), any(), any(), any(), any()))
        .thenReturn(
            Optional.of(new DatedBondPosition(null, AS_OF, new BondPosition(null, 7, null, null))));

    MockHttpServletResponse response = send(get("/v1/screener/bonds/INE831R08076/position"));

    assertThat(response.getStatus()).isEqualTo(200);
    JsonNode body = JSON.readTree(response.getContentAsString());
    assertThat(body.get("latestTradeDate").isNull()).isTrue();
    assertThat(body.get("position").isNull()).isTrue();
    assertThat(body.get("total").asInt()).isEqualTo(7);
    assertThat(body.get("previous").isNull()).isTrue();
    assertThat(body.get("next").isNull()).isTrue();
    verify(getPosition)
        .find(
            Isin.of("INE831R08076"),
            ScreenerFilters.NONE,
            ScreenerSort.RATING,
            SortOrder.ASC,
            VolumePeriod.ONE_MONTH);
  }

  /** U-SCR-39: an ISIN outside the copy is a no-store 404 problem. */
  @Test
  void positionOutsideTheCopyIsNotFound() throws Exception {
    when(getPosition.find(any(), any(), any(), any(), any())).thenReturn(Optional.empty());

    MockHttpServletResponse response = send(get("/v1/screener/bonds/INE000000000/position"));

    JsonNode problem = assertProblem(response, 404, "NOT_FOUND");
    assertThat(problem.get("detail").asString()).isEqualTo("No screener bond has this ISIN.");
  }

  /**
   * U-SCR-39: the list's paging and grouping parameters, the details' quantity, an unknown name and
   * a bad ISIN are 400 problems before the use case runs.
   */
  @ParameterizedTest
  @MethodSource("refusedPositionQueries")
  void positionWithRefusedParameterIsBadRequest(String query, String detail) throws Exception {
    MockHttpServletResponse response = send(get("/v1/screener/bonds/" + query));

    JsonNode problem = assertProblem(response, 400, "INVALID_REQUEST");
    assertThat(problem.get("detail").asString()).isEqualTo(detail);
    verifyNoInteractions(getPosition);
  }

  static Stream<Arguments> refusedPositionQueries() {
    String position = "INE831R08076/position?";
    return Stream.of(
        Arguments.of(
            position + "groupBy=issuer", "The groupBy parameter is not accepted by this route."),
        Arguments.of(position + "group=n", "The group parameter is not accepted by this route."),
        Arguments.of(
            position + "pageToken=x", "The pageToken parameter is not accepted by this route."),
        Arguments.of(
            position + "quantity=2", "The quantity parameter is not accepted by this route."),
        Arguments.of(position + MARKER + "=1", "The query has an unknown parameter."),
        Arguments.of(position + "sort=" + MARKER, "The sort parameter is not valid."),
        Arguments.of("INE831R0807/position", "The isin path segment is not valid."));
  }

  @Test
  void refusedOriginIsNoStoreAndReachesNoUseCase() throws Exception {
    MockHttpServletResponse response =
        send(get("/v1/screener/bonds").header(ScreenerOriginFilter.HEADER, "wrong"));

    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
    assertNoCorsHeader(response);
    verifyNoInteractions(listBonds, getFacets);
  }

  @Test
  void refusedPageTokenIsBadRequestNamingItWithoutItsText() throws Exception {
    String token = MARKER + "token";
    when(listBonds.list(any(), any(), any(), any(), anyBoolean(), any(), eq(token)))
        .thenThrow(new InvalidPageTokenException());

    MockHttpServletResponse response = send(get("/v1/screener/bonds?pageToken=" + token));

    JsonNode problem = assertProblem(response, 400, "INVALID_REQUEST");
    assertThat(problem.get("detail").asString()).isEqualTo("The pageToken is not valid.");
  }

  @Test
  void copyThatCannotLoadIsUnavailableWithRetryAfterAndNoStore() throws Exception {
    when(getFacets.facets(any(), any()))
        .thenThrow(new ScreenerCopyUnavailableException(new QueryTimeoutException(MARKER)));

    MockHttpServletResponse response = send(get("/v1/screener/facets"));

    assertProblem(response, 503, "SERVICE_UNAVAILABLE");
    assertThat(response.getHeader("Retry-After")).isEqualTo("5");
  }

  /**
   * U-SCR-07, D14 review R1: a body that fails while it is written, after the controller asked for
   * a cacheable 200, is a 500 that no cache may keep.
   */
  @Test
  void bodyThatFailsWhileWrittenIsAnUncacheableInternalError() throws Exception {
    ScreenerFacets counted =
        ScreenerFacets.of(List.of(fullBond()), ScreenerFilters.NONE, AS_OF, null);
    CouponHistogram failing = mock(CouponHistogram.class);
    when(failing.bins()).thenThrow(new IllegalStateException(MARKER + " while writing"));
    ScreenerFacets facets =
        new ScreenerFacets(
            counted.totals(),
            counted.ratingGrade(),
            counted.ratingAgency(),
            counted.issuerType(),
            counted.security(),
            counted.seniority(),
            counted.interestFrequency(),
            counted.structure(),
            counted.taxTreatment(),
            counted.sharesListed(),
            counted.issuers(),
            counted.industries(),
            counted.industryNotKnownCount(),
            failing,
            counted.maturityHistogram(),
            counted.priceHistogram(),
            counted.creditEnhancedCount());
    when(getFacets.facets(any(), any())).thenReturn(new DatedScreenerFacets(ANCHOR, AS_OF, facets));

    MockHttpServletResponse response = send(get("/v1/screener/facets"));

    JsonNode problem = assertProblem(response, 500, "INTERNAL_ERROR");
    assertThat(problem.get("detail").asString()).isEqualTo("The request could not be completed.");
  }

  @Test
  void pageWhoseTokenCannotFitIsAnInternalErrorThatShowsNothingOfTheCause() throws Exception {
    when(listBonds.list(any(), any(), any(), any(), anyBoolean(), any(), any()))
        .thenThrow(new IllegalStateException(MARKER + " no item fits a page token"));

    MockHttpServletResponse response = send(get("/v1/screener/bonds?sort=issuer"));

    JsonNode problem = assertProblem(response, 500, "INTERNAL_ERROR");
    assertThat(problem.get("detail").asString()).isEqualTo("The request could not be completed.");
  }

  /** Sends the request with the accepted origin header unless it names its own. */
  private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
    boolean named =
        Collections.list(request.buildRequest(new MockServletContext()).getHeaderNames())
            .contains(ScreenerOriginFilter.HEADER);
    MockHttpServletRequestBuilder sent =
        named ? request : request.header(ScreenerOriginFilter.HEADER, SECRET);
    return http.perform(sent).andReturn().getResponse();
  }

  private static JsonNode assertProblem(MockHttpServletResponse response, int status, String code)
      throws Exception {
    assertThat(response.getStatus()).isEqualTo(status);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
    assertNoCorsHeader(response);
    assertThat(response.getContentType()).startsWith("application/problem+json");
    String text = response.getContentAsString();
    assertThat(text).doesNotContain(MARKER).doesNotContain(SECRET);
    JsonNode problem = JSON.readTree(text);
    assertThat(problem.get("code").asString()).isEqualTo(code);
    return problem;
  }

  private static void assertNoCorsHeader(MockHttpServletResponse response) {
    assertThat(response.getHeaderNames())
        .noneMatch(header -> header.toLowerCase(Locale.ROOT).startsWith("access-control"));
  }

  /** No property name anywhere in the body names a field the screener never returns. */
  private static void assertNoForbiddenField(JsonNode node) {
    List<String> names = new ArrayList<>();
    collectNames(node, names);
    for (String name : names) {
      // Decision 0039: the sentence saying why there is no yield is not a yield figure
      String lower = name.equals("noYieldReason") ? "" : name.toLowerCase(Locale.ROOT);
      assertThat(FORBIDDEN_WORDS).as(name).noneMatch(lower::contains);
    }
  }

  private static void collectNames(JsonNode node, List<String> names) {
    if (node.isObject()) {
      for (String name : node.propertyNames()) {
        names.add(name);
        collectNames(node.get(name), names);
      }
    } else if (node.isArray()) {
      node.forEach(child -> collectNames(child, names));
    }
  }

  private static ScreenerOriginFilter originFilter() {
    return new ScreenerOriginFilter(
        OriginSecrets.parse(SECRET),
        // In the application the shared handler writes the problem; here only its status
        (request, response, handler, exception) -> {
          response.setStatus(403);
          return new ModelAndView();
        });
  }

  /** The LLD section 20.7 example row, with a second agency's rating. */
  private static ScreenerBond fullBond() {
    ScreenerRating lead =
        new ScreenerRating(
            RatingGrade.AA,
            Notch.AA_PLUS,
            "IND AA+/Stable",
            RatingAgencyGroup.INDIA_RATINGS,
            "INDIA RATING AND RESEARCH PVT. LTD",
            LocalDate.parse("2025-02-15"),
            "Stable");
    ScreenerRating other = ScreenerRating.of("ACUITE", "ACUITE BBB-", null, null);
    Map<VolumePeriod, BigInteger> volumes = volumes();
    volumes.put(VolumePeriod.ONE_MONTH, BigInteger.valueOf(120));
    volumes.put(VolumePeriod.ONE_WEEK, BigInteger.valueOf(7));
    return new ScreenerBond(
        Isin.of("INE831R08076"),
        "ADITYA BIRLA HOUSING FINANCE LIMITED",
        "976009",
        lead,
        List.of(lead, other),
        Set.of(RatingAgencyGroup.INDIA_RATINGS, RatingAgencyGroup.OTHER),
        new BigDecimal("8.94"),
        new BigDecimal("8940.00"),
        InterestFrequency.YEARLY,
        Structure.REGULAR,
        LocalDate.parse("2029-06-08"),
        false,
        new LastTrade(
            ANCHOR,
            new BigDecimal("114200.00"),
            new BigDecimal("100000.00"),
            BigInteger.valueOf(14)),
        new TradedVolumes(volumes),
        Backing.UNSECURED,
        RepaymentPriority.SUBORDINATED,
        IssuerType.NON_PSU,
        false,
        false,
        YieldFigure.shown(new BigDecimal("0.076949999999")),
        "ABHFL 8.94% 2029",
        "ABHFL8.94",
        List.of("ABHFL OLD NAME"),
        "Housing Finance Company",
        TaxTreatment.TAXABLE,
        SharesListed.NOT_LISTED,
        null);
  }

  private static ScreenerBond bond(String isin, @Nullable String scripCode) {
    ScreenerRating rating = ScreenerRating.of("ACUITE", "ACUITE BBB-", null, null);
    Map<VolumePeriod, BigInteger> volumes = volumes();
    volumes.put(VolumePeriod.ONE_WEEK, BigInteger.valueOf(3));
    return new ScreenerBond(
        Isin.of(isin),
        "ADITYA BIRLA HOUSING FINANCE LIMITED",
        scripCode,
        rating,
        List.of(rating),
        Set.of(RatingAgencyGroup.OTHER),
        new BigDecimal("7.5"),
        null,
        InterestFrequency.OTHER,
        Structure.NOT_KNOWN,
        LocalDate.parse("2027-01-01"),
        false,
        new LastTrade(ANCHOR, null, null, null),
        new TradedVolumes(volumes),
        Backing.NOT_KNOWN,
        RepaymentPriority.NOT_KNOWN,
        IssuerType.GOVERNMENT_PSU,
        false,
        false,
        YieldFigure.absent(YieldReason.NOT_YET_COMPUTED),
        null,
        null,
        List.of(),
        null,
        TaxTreatment.NOT_KNOWN,
        SharesListed.NOT_KNOWN,
        null);
  }

  /** A row with no value that can be missing: every such property is {@code null}. */
  private static ScreenerBond bareBond() {
    return new ScreenerBond(
        Isin.of("INE000000Z01"),
        null,
        null,
        null,
        List.of(ScreenerRating.of(null, "Withdrawn", null, null)),
        Set.of(),
        null,
        null,
        InterestFrequency.OTHER,
        Structure.NOT_KNOWN,
        null,
        false,
        new LastTrade(ANCHOR, null, null, null),
        new TradedVolumes(volumes()),
        Backing.NOT_KNOWN,
        RepaymentPriority.NOT_KNOWN,
        IssuerType.NOT_KNOWN,
        false,
        false,
        YieldFigure.absent(YieldReason.NOT_YET_COMPUTED),
        null,
        null,
        List.of(),
        null,
        TaxTreatment.NOT_KNOWN,
        SharesListed.NOT_KNOWN,
        null);
  }

  private static Map<VolumePeriod, BigInteger> volumes() {
    Map<VolumePeriod, BigInteger> volumes = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      volumes.put(period, BigInteger.ZERO);
    }
    return volumes;
  }
}
