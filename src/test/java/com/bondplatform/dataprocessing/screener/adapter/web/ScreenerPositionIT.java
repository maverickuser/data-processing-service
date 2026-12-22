package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * Test case I-SCR-21 (LLD section 20.14, decision 0025): through the origin filter and the
 * controller, over a seeded copy with a fixed clock, walking {@code next} from the first bond
 * visits the bonds in the order of the list's pages for the same query, for the {@code rating},
 * {@code issuer} and {@code volume} sorts; {@code total} equals the facets' {@code
 * totals.matching}; a matured bond with {@code includeMatured=false} has a {@code null} position;
 * an ISIN outside the copy is a {@code 404}.
 */
class ScreenerPositionIT extends ScreenerHttpTest {

  @Test
  void walkingNextFollowsTheListPagesAndTotalIsTheFacetsCount() throws Exception {
    List<String> seeded = new ArrayList<>();
    for (int i = 1; i <= 60; i++) {
      String isin = isin('W', i);
      seeded.add(isin);
      security(
          isin,
          "ISSUER " + (char) ('A' + i % 7),
          String.valueOf(5 + i % 4),
          null,
          null,
          null,
          null);
      summary(isin, asOf().minusDays(1), "BSE", (long) (i % 9));
      if (i % 3 == 0) {
        rating(isin, "CRISIL", i % 2 == 0 ? "CRISIL AA+" : "CRISIL A");
      }
    }
    String matured = isin('W', 99);
    security(matured, "MATURED ISSUER", "7", asOf().minusDays(10), null, null, null);
    traded(matured);

    for (String query : List.of("sort=rating", "sort=issuer&order=desc", "sort=volume&q=issuer")) {
      List<String> pages = listOrder(query);
      assertThat(pages).as(query).hasSize(60).containsExactlyInAnyOrderElementsOf(seeded);
      int total =
          facets(query.replaceAll("sort=[a-z]+(&order=[a-z]+)?&?", ""))
              .at("/totals/matching")
              .asInt();

      final List<String> walked = new ArrayList<>();
      String current = pages.getFirst();
      JsonNode first = position(current, query);
      assertThat(first.get("position").asInt()).as(query).isEqualTo(1);
      assertThat(first.get("previous").isNull()).isTrue();
      assertThat(first.get("total").asInt()).as(query).isEqualTo(total).isEqualTo(60);
      while (current != null) {
        walked.add(current);
        JsonNode at = position(current, query);
        assertThat(at.get("position").asInt()).as(query).isEqualTo(walked.size());
        JsonNode next = at.get("next");
        current = next.isNull() ? null : next.get("isin").asString();
      }
      assertThat(walked).as(query).containsExactlyElementsOf(pages);
    }

    JsonNode outside = position(matured, "sort=rating");
    assertThat(outside.get("position").isNull()).isTrue();
    assertThat(outside.get("previous").isNull()).isTrue();
    assertThat(outside.get("next").isNull()).isTrue();
    assertThat(outside.get("total").asInt()).isEqualTo(60);
    assertThat(position(matured, "includeMatured=true").get("total").asInt()).isEqualTo(61);

    MockHttpServletResponse missing =
        send(get(URI.create("/v1/screener/bonds/" + isin('X', 1) + "/position")));
    assertThat(problem(missing, 404).get("code").asString()).isEqualTo("NOT_FOUND");
  }

  private List<String> listOrder(String query) throws Exception {
    List<String> order = new ArrayList<>();
    String token = null;
    do {
      JsonNode page = bonds(query + (token == null ? "" : "&pageToken=" + token));
      order.addAll(isins(page));
      JsonNode next = page.get("nextToken");
      token = next.isNull() ? null : next.asString();
    } while (token != null);
    return order;
  }

  private JsonNode position(String isin, String query) throws Exception {
    MockHttpServletResponse response =
        send(get(URI.create("/v1/screener/bonds/" + isin + "/position?" + query)));
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("public, max-age=60");
    return JSON.readTree(response.getContentAsString());
  }
}
