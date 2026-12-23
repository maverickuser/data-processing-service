package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.net.URI;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * Test case I-SCR-20 through the route (LLD sections 20.7, 20.8 and 20.12, decision 0024): over
 * seeded PostgreSQL, the origin filter, the controller and a fixed clock, a bond with options, a
 * corporate and a personal guarantee and former names answers every bond page property, the
 * personal guarantor's stored texts appear nowhere in the body, {@code q} matches the bond name,
 * the latest BSE short name and a former issuer name (AC-4), and {@code industry}, {@code
 * industryNotKnown}, {@code taxTreatment} and {@code sharesListed} filter the list and the facets
 * over seeded {@code tax_free} and CIN values.
 */
class ScreenerBondPageFieldsIT extends ScreenerHttpTest {

  private static final String PERSON = "ZQXPERSON NAME";
  private static final String PERSON_DETAILS = "ZQXPERSONAL DEED";

  @Test
  void detailsCarryEveryBondPageFieldAndNoPersonalGuarantorText() throws Exception {
    String bond = isin('P', 1);
    seed(bond, "HFC 8.5 NCD 2029", "Yes", "L65922MH2009PLC000001", "Housing Finance Company");
    options(bond);
    guarantee(bond, "PARENT LIMITED", "Corporate", "Deed of guarantee", "100");
    guarantee(bond, PERSON, "Personal", PERSON_DETAILS, "25");
    shortName(bond, "HFC8.5-29");

    MockHttpServletResponse response = send(get(URI.create("/v1/screener/bonds/" + bond)));

    assertThat(response.getStatus()).isEqualTo(200);
    String text = response.getContentAsString();
    assertThat(text).doesNotContain(PERSON).doesNotContain(PERSON_DETAILS);
    assertThat(text).doesNotContain("\"Personal\"");
    JsonNode body = JSON.readTree(text);
    assertThat(body.at("/names/bondName").asString()).isEqualTo("HFC 8.5 NCD 2029");
    assertThat(body.at("/names/bseShortName").asString()).isEqualTo("HFC8.5-29");
    assertThat(body.at("/names/formerIssuerNames"))
        .extracting(JsonNode::asString)
        .containsExactly("OLD HOUSING FINANCE LIMITED");
    assertThat(body.at("/issuer/cin").asString()).isEqualTo("L65922MH2009PLC000001");
    assertThat(body.at("/issuer/sharesListed").asString()).isEqualTo("LISTED");
    assertThat(body.at("/issuer/nature").asString()).isEqualTo("NBFC");
    assertThat(body.at("/issuer/industry/macro").asString()).isEqualTo("Financial Services");
    assertThat(body.at("/issuer/industry/sector").isNull()).isTrue();
    assertThat(body.at("/issuer/industry/basicIndustry").asString())
        .isEqualTo("Housing Finance Company");
    assertThat(body.at("/issue/mode").asString()).isEqualTo("Public Issue");
    assertThat(body.at("/issue/actualClosingDate").asString()).isEqualTo("2024-03-12");
    assertThat(body.at("/tax/taxFree").asBoolean()).isTrue();
    assertThat(body.at("/tax/incomeTaxSection").asString()).isEqualTo("10(15)(iv)(h)");
    assertThat(body.at("/guarantee/status").asString()).isEqualTo("Guaranteed");
    assertThat(body.at("/guarantee/guarantors")).hasSize(2);
    assertThat(body.at("/guarantee/guarantors/0/kind").asString()).isEqualTo("CORPORATE");
    assertThat(body.at("/guarantee/guarantors/0/name").asString()).isEqualTo("PARENT LIMITED");
    assertThat(body.at("/guarantee/guarantors/1/kind").asString()).isEqualTo("PERSONAL");
    assertThat(body.at("/guarantee/guarantors/1/name").isNull()).isTrue();
    assertThat(body.at("/guarantee/guarantors/1/nature").isNull()).isTrue();
    assertThat(body.at("/guarantee/guarantors/1/details").isNull()).isTrue();
    assertThat(body.at("/guarantee/guarantors/1/percent").decimalValue())
        .isEqualByComparingTo("25");
    assertThat(body.at("/redemption/type").asString()).isEqualTo("Full Redemption");
    assertThat(body.at("/redemption/callOption/firstDate").asString())
        .isEqualTo(asOf().plusYears(1).toString());
    assertThat(body.at("/redemption/callOption/firstDatePassed").asBoolean()).isFalse();
    assertThat(body.at("/redemption/callOption/priceBasis").asString()).isEqualTo("Par");
    // NA;NA;NA;As per Term Sheet with NA deadline and notice is not on record
    assertThat(body.at("/redemption/putOption").isNull()).isTrue();
    assertThat(body.at("/bond/bseShortName").asString()).isEqualTo("HFC8.5-29");
    assertThat(body.at("/bond/taxTreatment").asString()).isEqualTo("TAX_FREE");
  }

  @Test
  void newFiltersAndFacetsSelectBySeededValuesAndQueryMatchesEveryName() throws Exception {
    final String housing = isin('Q', 1);
    final String bank = isin('Q', 2);
    final String unknown = isin('Q', 3);
    seed(housing, "HFC BOND", "Yes", "L65922MH2009PLC000001", "Housing Finance Company");
    shortName(housing, "HFCSHORT");
    seed(bank, "BANK BOND", "No", "U65922MH2009PLC000002", "Bank");
    seed(unknown, null, null, null, null);

    JsonNode all = bonds("");
    assertThat(isins(all)).containsExactlyInAnyOrder(housing, bank, unknown);
    JsonNode row = rowOf(all, housing);
    assertThat(row.get("bseShortName").asString()).isEqualTo("HFCSHORT");
    assertThat(row.get("industry").asString()).isEqualTo("Housing Finance Company");
    assertThat(row.get("taxTreatment").asString()).isEqualTo("TAX_FREE");
    assertThat(row.get("sharesListed").asString()).isEqualTo("LISTED");
    JsonNode bare = rowOf(all, unknown);
    assertThat(bare.get("bseShortName").isNull()).isTrue();
    assertThat(bare.get("industry").isNull()).isTrue();
    assertThat(bare.get("taxTreatment").asString()).isEqualTo("NOT_KNOWN");
    assertThat(bare.get("sharesListed").asString()).isEqualTo("NOT_KNOWN");
    assertThat(rowOf(all, bank).get("sharesListed").asString()).isEqualTo("NOT_LISTED");

    assertThat(isins(bonds("industry=Bank"))).containsExactly(bank);
    assertThat(isins(bonds("industryNotKnown=true"))).containsExactly(unknown);
    assertThat(isins(bonds("industry=Bank&industryNotKnown=true")))
        .containsExactlyInAnyOrder(bank, unknown);
    assertThat(isins(bonds("taxTreatment=TAX_FREE&taxTreatment=NOT_KNOWN")))
        .containsExactlyInAnyOrder(housing, unknown);
    assertThat(isins(bonds("sharesListed=NOT_LISTED"))).containsExactly(bank);
    assertThat(isins(bonds("sharesListed=LISTED&taxTreatment=TAXABLE"))).isEmpty();
    // AC-4: the bond name, the latest short name and a former issuer name
    assertThat(isins(bonds("q=bank%20bond"))).containsExactly(bank);
    assertThat(isins(bonds("q=hfcshort"))).containsExactly(housing);
    assertThat(isins(bonds("q=old%20housing"))).containsExactly(housing);

    JsonNode facets = facets("industry=Bank&taxTreatment=TAXABLE");
    assertThat(facets.at("/totals/matching").asInt()).isEqualTo(1);
    // The industry list leaves out its own group, so it counts the taxable rows of every industry
    assertThat(facets.get("industries"))
        .extracting(entry -> entry.get("name").asString() + "=" + entry.get("count").asInt())
        .containsExactly("Bank=1");
    assertThat(facets.get("industryNotKnownCount").asInt()).isZero();
    assertThat(facets.at("/groups/taxTreatment"))
        .extracting(chip -> chip.get("value").asString() + "=" + chip.get("count").asInt())
        .containsExactly("TAX_FREE=0", "TAXABLE=1", "NOT_KNOWN=0");
    JsonNode open = facets("");
    assertThat(open.get("industries"))
        .extracting(entry -> entry.get("name").asString() + "=" + entry.get("count").asInt())
        .containsExactly("Bank=1", "Housing Finance Company=1");
    assertThat(open.get("industryNotKnownCount").asInt()).isEqualTo(1);
    assertThat(open.at("/groups/sharesListed"))
        .extracting(chip -> chip.get("value").asString() + "=" + chip.get("count").asInt())
        .containsExactly("LISTED=1", "NOT_LISTED=1", "NOT_KNOWN=1");
  }

  private static JsonNode rowOf(JsonNode page, String isin) {
    for (JsonNode item : page.get("items")) {
      if (item.get("isin").asString().equals(isin)) {
        return item;
      }
    }
    throw new AssertionError("No row " + isin);
  }

  /** A traded security with the bond page fields of decision 0022 the copy and details read. */
  private void seed(
      String isin,
      @Nullable String bondName,
      @Nullable String taxFree,
      @Nullable String cin,
      @Nullable String industry) {
    security(isin, "ISSUER " + isin, "8.5", asOf().plusYears(3), null, null, null);
    jdbc.sql(
            """
            UPDATE securities_data.securities
            SET security_name = :name, tax_free = :taxFree, issuer_cin = :cin,
                industry_basic = :industry,
                former_issuer_name_1 = :former,
                issuer_nature = 'NBFC', industry_macro = 'Financial Services',
                issue_mode = 'Public Issue', subscription_actual_closing_date = DATE '2024-03-12',
                income_tax_section = '10(15)(iv)(h)', guarantee_status = 'Guaranteed',
                redemption_type = 'Full Redemption'
            WHERE isin = :isin
            """)
        .param("isin", isin)
        .param("name", bondName)
        .param("taxFree", taxFree)
        .param("cin", cin)
        .param("industry", industry)
        .param(
            "former",
            bondName != null && bondName.startsWith("HFC") ? "OLD HOUSING FINANCE LIMITED" : null)
        .update();
    traded(isin);
  }

  /** A call option dated a year after the as-of date, and a put option NSDL marks not set. */
  private void options(String isin) {
    LocalDate call = asOf().plusYears(1);
    jdbc.sql(
            """
            UPDATE securities_data.securities
            SET call_option_dates = :call, call_option_deadline = :call, call_option_notice = 'NA',
                call_option_price_basis = 'Par',
                put_option_dates = 'NA;NA;NA;As per Term Sheet', put_option_deadline = 'NA',
                put_option_notice = 'NA', put_option_price_basis = 'Premium'
            WHERE isin = :isin
            """)
        .param("isin", isin)
        .param("call", call.toString())
        .update();
  }

  private void shortName(String isin, String name) {
    jdbc.sql(
            """
            UPDATE securities_data.security_daily_market_summaries
            SET security_short_name = :name WHERE isin = :isin AND exchange_name = 'BSE'
            """)
        .param("isin", isin)
        .param("name", name)
        .update();
  }

  private void guarantee(
      String isin, String guaranteedBy, String nature, String details, String percent) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_guarantees
              (id, isin, guaranteed_by, guarantee_nature, other_details, guarantee_percent,
               source_request_id, source_file, source_location, first_recorded_at)
            VALUES (:id, :isin, :by, :nature, :details, CAST(:percent AS NUMERIC), :request,
                    'a.json', '$.g', clock_timestamp())
            """)
        .param("id", UUID.randomUUID())
        .param("isin", isin)
        .param("by", guaranteedBy)
        .param("nature", nature)
        .param("details", details)
        .param("percent", percent)
        .param("request", UUID.randomUUID())
        .update();
  }
}
