package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.BondDetail;
import com.bondplatform.dataprocessing.screener.domain.BondYield;
import com.bondplatform.dataprocessing.screener.domain.CashFlowScheduler;
import com.bondplatform.dataprocessing.screener.domain.CashFlowTable;
import com.bondplatform.dataprocessing.screener.domain.DataAge;
import com.bondplatform.dataprocessing.screener.domain.FaceValueBasis;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.IssuerType;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.OutstandingFaceValue;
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
        SharesListed.NOT_KNOWN);
  }
}
