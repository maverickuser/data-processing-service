package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * The price histogram of the facets (LLD section 20.8, decision 0013), over every filter except the
 * price range. Its bins follow a 1–2–5 log scale from ₹100 to ₹1 crore, so one histogram covers
 * bonds of ₹1,000, ₹1 lakh and ₹10 lakh face value; the bin edges are also the stops of the site's
 * price slider.
 *
 * @param bins 17 bins, the first from 0, the last open from ₹1 crore
 * @param unknownCount the rows without a close price
 */
public record PriceHistogram(List<Bin> bins, int unknownCount) {

  /** The lower edge of each bin, in rupees. */
  static final List<BigDecimal> EDGES =
      Stream.of(
              "0",
              "100",
              "200",
              "500",
              "1000",
              "2000",
              "5000",
              "10000",
              "20000",
              "50000",
              "100000",
              "200000",
              "500000",
              "1000000",
              "2000000",
              "5000000",
              "10000000")
          .map(BigDecimal::new)
          .toList();

  /** Keeps an unmodifiable copy of the bins. */
  public PriceHistogram {
    bins = List.copyOf(bins);
  }

  /**
   * Builds the histogram from counts per bin.
   *
   * @param counts the rows in each bin, one per edge of {@link #EDGES}
   * @param unknownCount the rows without a close price
   * @return the histogram
   * @throws IllegalArgumentException if there is not one count per bin
   */
  static PriceHistogram of(int[] counts, int unknownCount) {
    if (counts.length != EDGES.size()) {
      throw new IllegalArgumentException("A price histogram has one count per bin");
    }
    List<Bin> bins = new ArrayList<>(EDGES.size());
    for (int bin = 0; bin < EDGES.size(); bin++) {
      BigDecimal to = bin + 1 < EDGES.size() ? EDGES.get(bin + 1) : null;
      bins.add(new Bin(EDGES.get(bin), to, counts[bin]));
    }
    return new PriceHistogram(bins, unknownCount);
  }

  /**
   * A price bin holding close prices in {@code [from, to)}.
   *
   * @param from the inclusive lower edge, in rupees
   * @param to the exclusive upper edge, or {@code null} for the open last bin
   * @param count the rows in the bin
   */
  public record Bin(BigDecimal from, @Nullable BigDecimal to, int count) {}
}
