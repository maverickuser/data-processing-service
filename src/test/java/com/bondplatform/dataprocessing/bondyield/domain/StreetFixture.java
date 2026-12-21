package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.bondyield.domain.YieldCashFlows.CashFlow;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A street-yield case read from the {@code street} section of {@code golden.json}, with the
 * expected periods and yields (LLD section 24.11).
 *
 * @param name the case name
 * @param settlement the settlement date
 * @param allotment the allotment date, or null
 * @param redemption the redemption date
 * @param dirty the dirty price
 * @param flows the cash flows and resolved coupon dates as {@link YieldCashFlows}
 * @param compounding the expected compounding name, or null when no street yield is attempted
 * @param periods the expected periods (Python {@code decimal}, 40 digits), empty when none
 * @param hand the hand value, or null
 * @param quantlib QuantLib's yield, or null
 * @param differs whether the LLD and QuantLib are expected to differ
 */
record StreetFixture(
    String name,
    LocalDate settlement,
    @Nullable LocalDate allotment,
    LocalDate redemption,
    BigDecimal dirty,
    YieldCashFlows flows,
    @Nullable String compounding,
    List<BigDecimal> periods,
    @Nullable BigDecimal hand,
    @Nullable BigDecimal quantlib,
    boolean differs) {

  /** Reads every street fixture of {@code golden.json}. */
  static List<StreetFixture> load() throws IOException {
    try (InputStream in =
        Objects.requireNonNull(
            StreetFixture.class.getResourceAsStream("/fixtures/yield/golden.json"))) {
      JsonNode root = JsonMapper.builder().build().readTree(in);
      List<StreetFixture> fixtures = new ArrayList<>();
      for (JsonNode node : root.get("street")) {
        fixtures.add(read(node));
      }
      return fixtures;
    }
  }

  private static StreetFixture read(JsonNode node) {
    List<CashFlow> cashFlows = new ArrayList<>();
    for (JsonNode flow : node.get("cashFlows")) {
      cashFlows.add(
          new CashFlow(
              LocalDate.parse(flow.get(0).asString()), new BigDecimal(flow.get(1).asString())));
    }
    List<LocalDate> coupons = new ArrayList<>();
    for (JsonNode date : node.get("couponDates")) {
      coupons.add(LocalDate.parse(date.asString()));
    }
    List<BigDecimal> periods = new ArrayList<>();
    for (JsonNode period : node.get("periods")) {
      periods.add(new BigDecimal(period.asString()));
    }
    YieldCashFlows flows =
        new YieldCashFlows(
            null, cashFlows, coupons, node.get("cumulative").asBoolean(), BigDecimal.ZERO);
    return new StreetFixture(
        node.get("name").asString(),
        LocalDate.parse(node.get("settlement").asString()),
        text(node, "allotment") == null ? null : LocalDate.parse(text(node, "allotment")),
        LocalDate.parse(node.get("redemption").asString()),
        new BigDecimal(node.get("dirty").asString()),
        flows,
        text(node, "compounding"),
        periods,
        text(node, "hand") == null ? null : new BigDecimal(text(node, "hand")),
        text(node, "quantlib") == null ? null : new BigDecimal(text(node, "quantlib")),
        node.get("differs").asBoolean());
  }

  private static @Nullable String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asString();
  }

  /** The cash flow amounts in order. */
  List<BigDecimal> amounts() {
    return flows.cashFlows().stream().map(CashFlow::amount).toList();
  }
}
