# 0045 — The volume series carries the price, yield and trading chart

Date: 2027-01-01
Status: accepted (extends [0015](0015-screener-volume-series.md))

## Context

The bond page's Trading section becomes one view: four tiles and three panes (close price, yield to maturity, bonds traded) on the same BSE market days. The site does no arithmetic, so positions, scales, ticks, caps, medians and changes must come from this service. Close price, number of trades, turnover and each trade date's XIRR are already stored.

## Decision

- `GET /v1/screener/bonds/{isin}/volumes` gains a property `chart` (read OpenAPI 1.18.0, additive). It is an object for `bucket=DAY` and `null` for `WEEK` and `MONTH`. No new route, parameter, table, grant, metric or alarm.
- For `scope=BOND` a third statement, in the route's existing snapshot transaction, reads the bond's BSE summaries of the window with each date's `security_yields` record. `scope=ISSUER` reads nothing more and has no price or yield.
- A day has a price or a yield only when it is traded (units above 0). The price is the stored close as traded. A yield is shown only when its stored `xirr_reason` is `null`, so every hiding rule of section 24 holds unchanged; a traded day without a record is `NOT_YET_COMPUTED`, and an unreadable stored schedule repair hides it as `CALCULATION_ERROR`, as on the details.
- Volume bars are capped at the 95th percentile of the traded days' units, and the typical day is their median, both by nearest rank.
- Positions are percentages of the plot with 2 decimal places, so one number serves an SVG `viewBox` of 100 by 100 and a CSS position.
- Which days carry a date, month or phone label is decided here, from the number of market days in the window. Date labels alternate between two rows, and phone and month labels keep a minimum gap. The three largest above-cap days get a rank, so the site can put their labels on separate lines.
- A size range (`minUnits`, `maxUnits`) marks traded days outside it. It removes nothing and changes no tile, cap or median.

## Consequences

- LLD sections 20.11 and 20.13; test cases U-SCR-80 to U-SCR-85, I-SCR-32 and I-READ-23.
- The existing `bars`, `band`, `range`, `statistics`, `period` and `bucket` are unchanged, so the deployed site keeps working, and it ignores the new property.
- The service deploys before the site uses `chart`. To roll back, the site goes first.
- A past day's yield changes when the owner reruns the recompute, within the 60-second edge cache.
- A `DAY` response grows to about 140 KB at most (about 250 days, estimate). The implementing PR measures the size and the latency of that worst case against the route's 300 ms p95 alarm.
