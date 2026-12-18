# 0013 — The screener filters by price and by credit enhancement

Date: 2026-12-18
Status: accepted

## Context

The bond screener prototype filters by the price of one bond on a log-scale slider and marks bonds whose rating rests on credit enhancement ("Has credit enhancement (CE)"). The live screener had neither (gap analysis items A3 and A6). Both come from data already in the screener copy: the latest BSE close price (`lastTrade.closePrice`) and the text of each agency's current rating, where Indian agencies add `(CE)` for a credit-enhanced rating and `(SO)` for a structured obligation. The owner asked for bucket A of the gap analysis on 2026-12-18, and for every calculation to be done by the API, with the browser only rendering.

## Decision

- A row is **credit enhanced** when any of its current ratings, notched or not, contains `(CE)` or `(SO)`, in any letter case and with any whitespace inside the brackets. Rows and group bonds carry `creditEnhanced`.
- `priceMin` and `priceMax` filter on the latest close price, in rupees, both ends inclusive. Either may be sent alone. Each is plain digits with at most 10 integer digits and 2 decimals, and `priceMin ≤ priceMax`. An active range drops rows without a close price, as an active coupon range drops rows without a coupon.
- `creditEnhanced=true` keeps only credit-enhanced rows; `false` does not restrict, like `hideDefaults`.
- The facets add `priceHistogram` and `creditEnhancedCount`. The histogram has 17 bins on a 1–2–5 scale, from 0, 100 and 200 up to an open bin from ₹1 crore, so one scale covers ₹1,000, ₹1 lakh and ₹10 lakh face values. It leaves out only the price range. The bin edges are the stops of the site's log-scale slider, so the browser maps no scale itself. `creditEnhancedCount` counts credit-enhanced rows over every filter except `creditEnhanced`.
- Both new filters are facet groups (`FacetGroup.PRICE`, `FacetGroup.CREDIT_ENHANCEMENT`) and part of the page-token scope, written only when set: a request without them keeps the scope it had under 1.1.0, so page tokens issued before the release stay valid after it. `activeFilterGroups` now runs from 0 to 15.
- The read OpenAPI moves to 1.2.0. Every change only adds: a new optional parameter, a new response property, and a new facets property.

## Consequences

- LLD sections 20.6 (credit enhanced), 20.7 (parameters and the item field), 20.8 (`priceHistogram`, `creditEnhancedCount`), 20.10 (`activeFilterGroups`) and 20.11 (`ScreenerBondMatcher`) are updated.
- No SQL, migration or processing-contract change: the copy already holds the close price and the rating texts. No job needs a rerun, and the release can be deployed at any time.
- The web client generated from OpenAPI 1.1.0 keeps working: it does not send the new parameters, and new response properties are extra.
- The guarantor itself is not stored. It is gap analysis C6, which needs NSDL contract v5.
- Tests: U-SCR-01, U-SCR-02, U-SCR-04, U-SCR-07 and U-SCR-16 are extended; U-SCR-17 is new.
