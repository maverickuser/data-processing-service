package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.BondDetail;
import com.bondplatform.dataprocessing.screener.domain.BondYield;
import com.bondplatform.dataprocessing.screener.domain.CashFlowScheduler;
import com.bondplatform.dataprocessing.screener.domain.CashFlowTable;
import com.bondplatform.dataprocessing.screener.domain.DataAge;
import com.bondplatform.dataprocessing.screener.domain.FaceValueBasis;
import com.bondplatform.dataprocessing.screener.domain.Guarantor;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.IssuerType;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.OptionTerms;
import com.bondplatform.dataprocessing.screener.domain.OutstandingFaceValue;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.PurchaseSums;
import com.bondplatform.dataprocessing.screener.domain.RepaymentPriority;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.Structure;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.TradingSummary;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldCompounding;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Test case U-SCR-26, decision 0016: one bond's details write the price age, the thin-trading flag,
 * the outstanding face value and the purchase sums once each, with their JSON names and types,
 * {@code null} where LLD section 20.12 allows it, decimals exact with their sign and enums as
 * constant names.
 */
class ScreenerBondDetailResponseTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-28");
  private static final LocalDate CHANGED_ON = LocalDate.parse("2026-05-01");

  @Test
  void writesEveryDerivedValueWithItsNameAndType() {
    JsonNode body =
        ResponseJson.tree(
            detail(
                new DataAge(8, true),
                true,
                new OutstandingFaceValue(
                    new BigDecimal("600.00"), FaceValueBasis.PARTIAL_REDEMPTION, CHANGED_ON),
                new PurchaseSums(
                    new BigDecimal("2040.50"),
                    new BigDecimal("2000.25"),
                    new BigDecimal("-40.25"),
                    new PurchaseSums.GetBack(
                        PurchaseSums.Comparison.LESS, new BigDecimal("40.25")))));

    assertThat(body.get("lastTradeAgeDays").isIntegralNumber()).isTrue();
    assertThat(body.get("lastTradeAgeDays").asInt()).isEqualTo(8);
    assertThat(body.get("priceStale").asBoolean()).isTrue();
    assertThat(body.get("thinlyTraded").isBoolean()).isTrue();
    assertThat(body.get("thinlyTraded").asBoolean()).isTrue();
    JsonNode faceValue = body.get("outstandingFaceValue");
    assertThat(faceValue.propertyNames()).containsExactly("value", "basis", "changedOn");
    assertThat(faceValue.get("value").toString()).isEqualTo("600.00");
    assertThat(faceValue.get("basis").asString()).isEqualTo("PARTIAL_REDEMPTION");
    assertThat(faceValue.get("changedOn").asString()).isEqualTo("2026-05-01");
    JsonNode cashFlows = body.get("cashFlows");
    assertThat(cashFlows.get("youPay").toString()).isEqualTo("2040.50");
    assertThat(cashFlows.get("youReceive").toString()).isEqualTo("2000.25");
    assertThat(cashFlows.get("youEarn").toString()).isEqualTo("-40.25");
    assertThat(cashFlows.get("youGetBack").propertyNames())
        .containsExactly("comparedWithYouPay", "by");
    assertThat(cashFlows.at("/youGetBack/comparedWithYouPay").asString()).isEqualTo("LESS");
    assertThat(cashFlows.at("/youGetBack/by").toString()).isEqualTo("40.25");
    String text = ResponseJson.text(body);
    for (String name :
        List.of(
            "lastTradeAgeDays",
            "priceStale",
            "thinlyTraded",
            "outstandingFaceValue",
            "youPay",
            "youReceive",
            "youEarn",
            "youGetBack")) {
      assertThat(text.split("\"" + name + "\"", -1)).as(name).hasSize(2);
    }
  }

  @Test
  void writesNullWhereNoRuleGivesValues() {
    JsonNode body =
        ResponseJson.tree(detail(null, false, null, new PurchaseSums(null, null, null, null)));

    for (String pointer :
        List.of(
            "/lastTradeAgeDays",
            "/priceStale",
            "/outstandingFaceValue",
            "/cashFlows/youPay",
            "/cashFlows/youReceive",
            "/cashFlows/youEarn",
            "/cashFlows/youGetBack")) {
      assertThat(body.at(pointer).isNull()).as(pointer).isTrue();
    }
    assertThat(body.get("thinlyTraded").asBoolean()).isFalse();
  }

  @Test
  void writesFullRedemptionAsZeroAndOtherBasesWithoutDate() {
    JsonNode redeemed =
        ResponseJson.tree(
            detail(
                null,
                false,
                new OutstandingFaceValue(
                    BigDecimal.ZERO, FaceValueBasis.FULL_REDEMPTION, CHANGED_ON),
                new PurchaseSums(null, null, null, null)));
    JsonNode traded =
        ResponseJson.tree(
            detail(
                null,
                false,
                new OutstandingFaceValue(BigDecimal.TEN, FaceValueBasis.LAST_TRADE, null),
                new PurchaseSums(null, null, null, null)));

    assertThat(redeemed.at("/outstandingFaceValue/value").asInt()).isZero();
    assertThat(redeemed.at("/outstandingFaceValue/basis").asString()).isEqualTo("FULL_REDEMPTION");
    assertThat(traded.at("/outstandingFaceValue/basis").asString()).isEqualTo("LAST_TRADE");
    assertThat(traded.at("/outstandingFaceValue/changedOn").isNull()).isTrue();
  }

  /** Test case U-SCR-31, task D-4b: an available record writes every property as stored. */
  @Test
  void writesAnAvailableYieldRecordWithPercentsAndStoredScales() {
    JsonNode yield =
        yieldOf(
            record(
                YieldFigure.shown(new BigDecimal("0.076917402113")),
                YieldFigure.shown(new BigDecimal("0.078000000000")),
                YieldCompounding.YEARLY));

    assertThat(yield.propertyNames())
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
    assertThat(yield.get("status").asString()).isEqualTo("AVAILABLE");
    assertThat(yield.get("reason").isNull()).isTrue();
    assertThat(yield.get("priceDate").asString()).isEqualTo(AS_OF.minusDays(8).toString());
    assertThat(yield.get("priceAgeDays").asInt()).isEqualTo(8);
    assertThat(yield.get("settlementDate").asString()).isEqualTo("2026-11-30");
    assertThat(yield.get("cleanPrice").toString()).isEqualTo("1000.00");
    assertThat(yield.get("accruedInterest").toString()).isEqualTo("-12.50");
    assertThat(yield.get("dirtyPrice").toString()).isEqualTo("987.50");
    assertThat(yield.get("vwapPrice").toString()).isEqualTo("998.00");
    assertThat(yield.get("streetYieldCompounding").asString()).isEqualTo("YEARLY");
    assertThat(yield.at("/xirr").propertyNames()).containsExactly("value", "percent", "reason");
    assertThat(yield.at("/xirr/value").toString()).isEqualTo("0.076917402113");
    assertThat(yield.at("/xirr/percent").toString()).isEqualTo("7.69");
    assertThat(yield.at("/streetYield/percent").toString()).isEqualTo("7.80");
    assertThat(yield.at("/vwapYield/percent").toString()).isEqualTo("8.10");
    assertThat(yield.get("priceBasis").asString()).isEqualTo("DIRTY");
    assertThat(yield.get("priceBasisSource").asString()).isEqualTo("INFERRED");
    assertThat(yield.get("calculationVersion").asInt()).isEqualTo(3);
    assertThat(yield.get("computedAt").asString()).isEqualTo("2026-11-28T10:00:00Z");
  }

  /** Test case U-SCR-31, task D-4b: an unavailable headline is UNAVAILABLE with its reason. */
  @Test
  void writesAnUnavailableHeadlineWithItsReasonAndNoValue() {
    JsonNode yield =
        yieldOf(
            record(
                YieldFigure.absent(YieldReason.NOT_CONVERGED),
                YieldFigure.absent(YieldReason.IRREGULAR_SCHEDULE),
                null));

    assertThat(yield.get("status").asString()).isEqualTo("UNAVAILABLE");
    assertThat(yield.get("reason").asString()).isEqualTo("NOT_CONVERGED");
    assertThat(yield.at("/xirr/value").isNull()).isTrue();
    assertThat(yield.at("/xirr/percent").isNull()).isTrue();
    assertThat(yield.at("/streetYield/reason").asString()).isEqualTo("IRREGULAR_SCHEDULE");
    assertThat(yield.get("streetYieldCompounding").isNull()).isTrue();
    assertThat(yield.at("/vwapYield/percent").toString()).isEqualTo("8.10");
  }

  /** Test case U-SCR-31, task D-4b: an out-of-range value is never sent. */
  @Test
  void neverSendsAnOutOfRangeValue() {
    JsonNode yield =
        yieldOf(
            record(
                YieldFigure.outOfRange(new BigDecimal("9.500000000000")),
                YieldFigure.absent(YieldReason.OUT_OF_RANGE),
                YieldCompounding.MONTHLY));

    assertThat(yield.get("status").asString()).isEqualTo("UNAVAILABLE");
    assertThat(yield.get("reason").asString()).isEqualTo("OUT_OF_RANGE");
    assertThat(yield.at("/xirr/value").isNull()).isTrue();
    assertThat(yield.at("/xirr/percent").isNull()).isTrue();
    assertThat(ResponseJson.text(yield)).doesNotContain("9.5");
  }

  /** Test case U-SCR-42: a value too close to maturity is never sent. */
  @Test
  void neverSendsValuesTooCloseToMaturity() {
    JsonNode yield =
        yieldOf(
            record(
                YieldFigure.tooCloseToMaturity(new BigDecimal("9.500000000000")),
                YieldFigure.tooCloseToMaturity(null),
                YieldCompounding.MONTHLY));

    assertThat(yield.get("status").asString()).isEqualTo("UNAVAILABLE");
    assertThat(yield.get("reason").asString()).isEqualTo("TOO_CLOSE_TO_MATURITY");
    assertThat(yield.at("/xirr/value").isNull()).isTrue();
    assertThat(yield.at("/xirr/percent").isNull()).isTrue();
    assertThat(ResponseJson.text(yield)).doesNotContain("9.5");
  }

  /** Test case U-SCR-31, task D-4b: without a record, not yet computed, never null as a whole. */
  @Test
  void writesNotYetComputedEverywhereWithoutRecord() {
    JsonNode yield = yieldOf(BondYield.notYetComputed());

    assertThat(yield.isObject()).isTrue();
    assertThat(yield.get("status").asString()).isEqualTo("UNAVAILABLE");
    assertThat(yield.get("reason").asString()).isEqualTo("NOT_YET_COMPUTED");
    for (String figure : List.of("xirr", "streetYield", "vwapYield")) {
      assertThat(yield.at("/" + figure + "/reason").asString()).isEqualTo("NOT_YET_COMPUTED");
      assertThat(yield.at("/" + figure + "/value").isNull()).isTrue();
      assertThat(yield.at("/" + figure + "/percent").isNull()).isTrue();
    }
    assertThat(yield.get("priceDate").asString()).isEqualTo(AS_OF.minusDays(8).toString());
    assertThat(yield.get("priceAgeDays").asInt()).isEqualTo(8);
    for (String name :
        List.of(
            "settlementDate",
            "cleanPrice",
            "accruedInterest",
            "dirtyPrice",
            "vwapPrice",
            "streetYieldCompounding",
            "calculationVersion",
            "computedAt")) {
      assertThat(yield.get(name).isNull()).as(name).isTrue();
    }
  }

  /** Test case U-SCR-31, task D-4b: the price age is null with no trade age. */
  @Test
  void writesNullPriceAgeWithoutDataAge() {
    JsonNode body =
        ResponseJson.tree(
            detail(
                null,
                false,
                null,
                new PurchaseSums(null, null, null, null),
                BondYield.notYetComputed()));

    assertThat(body.at("/yieldToMaturity/priceAgeDays").isNull()).isTrue();
    assertThat(body.at("/yieldToMaturity/reason").asString()).isEqualTo("NOT_YET_COMPUTED");
  }

  /**
   * U-SCR-35 (serialised body) and U-SCR-36 (decision 0024): every bond page part is written with
   * every property; a corporate guarantor is named, and the stored name, nature text and details of
   * a personal one appear nowhere in the body.
   */
  @Test
  void writesEveryBondPagePartAndNoPersonalGuarantorText() {
    BondDetail detail =
        pageDetail(
            new BondDetail.Issuer(
                "L65922MH2009PLC191071",
                SharesListed.LISTED,
                "Housing Finance Company",
                new BondDetail.IndustryLevels(
                    "Financial Services", "Finance", "Finance", "Housing Finance Company")),
            new BondDetail.Issue(
                "Private Placement",
                LocalDate.parse("2019-06-01"),
                LocalDate.parse("2019-06-05"),
                LocalDate.parse("2019-06-06")),
            BondDetail.Tax.of(TaxTreatment.TAX_FREE, "10(15)(iv)(h)"),
            new BondDetail.Guarantee(
                "Guaranteed",
                List.of(
                    Guarantor.of(
                        "ACME HOLDINGS LIMITED",
                        "Corporate",
                        "Unconditional",
                        new BigDecimal("100")),
                    Guarantor.of(
                        "ZQXPERSONNAME",
                        "Personal ZQXNATURE",
                        "ZQXDETAILS",
                        new BigDecimal("50")))),
            new BondDetail.Redemption(
                "Full Redemption",
                "Not applicable",
                OptionTerms.of("NA;NA;NA", "16.03.2027", "30 days", "Par", AS_OF),
                OptionTerms.of(null, "At the end of 36 Months", null, null, AS_OF)));

    JsonNode body = ResponseJson.tree(ScreenerBondDetailResponse.of(detail));
    String text = ResponseJson.text(ScreenerBondDetailResponse.of(detail));

    assertThat(body.get("names").propertyNames())
        .containsExactly("bondName", "bseShortName", "formerIssuerNames");
    assertThat(body.at("/names/bondName").isNull()).isTrue();
    assertThat(body.at("/names/formerIssuerNames").isEmpty()).isTrue();
    assertThat(body.at("/issuer/cin").asString()).isEqualTo("L65922MH2009PLC191071");
    assertThat(body.at("/issuer/sharesListed").asString()).isEqualTo("LISTED");
    assertThat(body.at("/issuer/nature").asString()).isEqualTo("Housing Finance Company");
    assertThat(body.at("/issuer/industry/macro").asString()).isEqualTo("Financial Services");
    assertThat(body.at("/issuer/industry/basicIndustry").asString())
        .isEqualTo("Housing Finance Company");
    assertThat(body.at("/issue/mode").asString()).isEqualTo("Private Placement");
    assertThat(body.at("/issue/scheduledOpeningDate").asString()).isEqualTo("2019-06-01");
    assertThat(body.at("/issue/scheduledClosingDate").asString()).isEqualTo("2019-06-05");
    assertThat(body.at("/issue/actualClosingDate").asString()).isEqualTo("2019-06-06");
    assertThat(body.at("/tax/taxFree").asBoolean()).isTrue();
    assertThat(body.at("/tax/incomeTaxSection").asString()).isEqualTo("10(15)(iv)(h)");
    assertThat(body.at("/guarantee/status").asString()).isEqualTo("Guaranteed");
    JsonNode corporate = body.at("/guarantee/guarantors/0");
    assertThat(corporate.propertyNames())
        .containsExactly("kind", "name", "nature", "percent", "details");
    assertThat(corporate.get("kind").asString()).isEqualTo("CORPORATE");
    assertThat(corporate.get("name").asString()).isEqualTo("ACME HOLDINGS LIMITED");
    assertThat(corporate.get("nature").asString()).isEqualTo("Corporate");
    assertThat(corporate.get("details").asString()).isEqualTo("Unconditional");
    assertThat(corporate.get("percent").decimalValue()).isEqualByComparingTo("100");
    JsonNode personal = body.at("/guarantee/guarantors/1");
    assertThat(personal.propertyNames())
        .containsExactly("kind", "name", "nature", "percent", "details");
    assertThat(personal.get("kind").asString()).isEqualTo("OTHER");
    assertThat(personal.get("name").isNull()).isTrue();
    assertThat(personal.get("nature").isNull()).isTrue();
    assertThat(personal.get("details").isNull()).isTrue();
    assertThat(personal.get("percent").decimalValue()).isEqualByComparingTo("50");
    assertThat(text.toUpperCase(java.util.Locale.ROOT))
        .doesNotContain("ZQXPERSONNAME")
        .doesNotContain("ZQXNATURE")
        .doesNotContain("ZQXDETAILS");
    assertThat(body.at("/redemption/type").asString()).isEqualTo("Full Redemption");
    assertThat(body.at("/redemption/defaulted").asString()).isEqualTo("Not applicable");
    JsonNode call = body.at("/redemption/callOption");
    assertThat(call.propertyNames())
        .containsExactly(
            "firstDate", "firstDatePassed", "dates", "deadline", "notice", "priceBasis");
    assertThat(call.get("firstDate").asString()).isEqualTo("2027-03-16");
    assertThat(call.get("firstDatePassed").asBoolean()).isFalse();
    assertThat(call.get("dates").asString()).isEqualTo("NA;NA;NA");
    assertThat(call.get("notice").asString()).isEqualTo("30 days");
    assertThat(call.get("priceBasis").asString()).isEqualTo("Par");
    JsonNode put = body.at("/redemption/putOption");
    assertThat(put.get("firstDate").isNull()).isTrue();
    assertThat(put.get("firstDatePassed").isNull()).isTrue();
    assertThat(put.get("deadline").asString()).isEqualTo("At the end of 36 Months");
    assertThat(put.get("dates").isNull()).isTrue();
  }

  /** U-SCR-35: a guarantor with a personal nature is written as PERSONAL with nothing named. */
  @Test
  void writesPersonalGuarantorWithoutItsTexts() {
    BondDetail detail =
        pageDetail(
            new BondDetail.Issuer(
                null, SharesListed.NOT_KNOWN, null, BondDetail.IndustryLevels.NONE),
            BondDetail.Issue.NONE,
            BondDetail.Tax.of(TaxTreatment.TAXABLE, null),
            new BondDetail.Guarantee(
                null, List.of(Guarantor.of("ZQXPERSONNAME", " personal ", "ZQXDETAILS", null))),
            new BondDetail.Redemption(null, null, null, null));

    JsonNode body = ResponseJson.tree(ScreenerBondDetailResponse.of(detail));

    assertThat(body.at("/guarantee/guarantors/0/kind").asString()).isEqualTo("PERSONAL");
    assertThat(body.at("/tax/taxFree").asBoolean()).isFalse();
    assertThat(body.at("/redemption/putOption").isNull()).isTrue();
    assertThat(ResponseJson.text(ScreenerBondDetailResponse.of(detail)))
        .doesNotContain("ZQXPERSONNAME")
        .doesNotContain("personal")
        .doesNotContain("ZQXDETAILS");
  }

  private static BondDetail pageDetail(
      BondDetail.Issuer issuer,
      BondDetail.Issue issue,
      BondDetail.Tax tax,
      BondDetail.Guarantee guarantee,
      BondDetail.Redemption redemption) {
    ScreenerBond bond = bond();
    return new BondDetail(
        AS_OF.minusDays(1),
        AS_OF,
        bond,
        null,
        null,
        List.of(),
        TradingSummary.of(bond, List.of(bond)),
        CashFlowScheduler.schedule(List.of(), null, AS_OF, 1),
        null,
        false,
        null,
        new PurchaseSums(null, null, null, null),
        BondYield.notYetComputed(),
        issuer,
        issue,
        tax,
        guarantee,
        redemption);
  }

  private static JsonNode yieldOf(BondYield stored) {
    return ResponseJson.tree(
            detail(
                new DataAge(8, true),
                false,
                null,
                new PurchaseSums(null, null, null, null),
                stored))
        .get("yieldToMaturity");
  }

  private static BondYield record(
      YieldFigure xirr, YieldFigure street, @Nullable YieldCompounding compounding) {
    return new BondYield(
        3,
        LocalDate.parse("2026-11-30"),
        new BigDecimal("1000.00"),
        new BigDecimal("-12.50"),
        new BigDecimal("987.50"),
        new BigDecimal("998.00"),
        compounding,
        PriceBasis.DIRTY,
        PriceBasisSource.INFERRED,
        xirr,
        street,
        YieldFigure.shown(new BigDecimal("0.081000000000")),
        Instant.parse("2026-11-28T10:00:00Z"));
  }

  private static ScreenerBondDetailResponse detail(
      @Nullable DataAge age,
      boolean thinlyTraded,
      @Nullable OutstandingFaceValue faceValue,
      PurchaseSums purchase) {
    return detail(age, thinlyTraded, faceValue, purchase, BondYield.notYetComputed());
  }

  private static ScreenerBondDetailResponse detail(
      @Nullable DataAge age,
      boolean thinlyTraded,
      @Nullable OutstandingFaceValue faceValue,
      PurchaseSums purchase,
      BondYield yield) {
    ScreenerBond bond = bond();
    CashFlowTable table =
        CashFlowScheduler.schedule(
            List.of(
                new StoredCashFlow(
                    "Interest",
                    AS_OF.plusMonths(6),
                    null,
                    new BigDecimal("80"),
                    null,
                    Instant.parse("2026-01-01T00:00:00Z"))),
            new BigDecimal("1000"),
            AS_OF,
            1);
    return ScreenerBondDetailResponse.of(
        new BondDetail(
            AS_OF.minusDays(1),
            AS_OF,
            bond,
            null,
            null,
            List.of(),
            TradingSummary.of(bond, List.of(bond)),
            table,
            age,
            thinlyTraded,
            faceValue,
            purchase,
            yield,
            new BondDetail.Issuer(
                null, SharesListed.NOT_KNOWN, null, BondDetail.IndustryLevels.NONE),
            BondDetail.Issue.NONE,
            new BondDetail.Tax(null, null),
            new BondDetail.Guarantee(null, List.of()),
            new BondDetail.Redemption(null, null, null, null)));
  }

  private static ScreenerBond bond() {
    Map<VolumePeriod, BigInteger> volumes = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      volumes.put(period, BigInteger.ZERO);
    }
    return new ScreenerBond(
        Isin.of("INE831R08076"),
        null,
        null,
        null,
        List.of(),
        Set.of(),
        null,
        null,
        InterestFrequency.OTHER,
        Structure.NOT_KNOWN,
        null,
        false,
        new LastTrade(AS_OF.minusDays(8), null, null, null),
        new TradedVolumes(volumes),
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
}
