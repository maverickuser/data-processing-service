# Bond trading chart redesign: requirement

## Requirement
The bond page's Trading and Liquidity section becomes one "Price, yield and trading" view: four tiles
and three panes (close price, YTM, bonds traded) on shared BSE market days, as in the approved mockup.
Lead repository: data-processing-service (it owns every value and position). Also: bond-screener-web.

## Acceptance criteria
- AC-1 Bond scope shows four tiles: last price with % change, YTM with bps change, bonds traded with typical day, days traded (of all market days in the window) with last trade date.
- AC-2 The three panes share one x position per market day. A day without a trade or a yield is a gap; an isolated value is drawn as a dot.
- AC-3 Each traded day is labelled (every other one over 6 months), with month and year below. On phones, about one label a week.
- AC-4 Volume bars are capped at the 95th percentile of traded days (nearest rank). Taller bars are highlighted, the top 3 labelled, and one median line shows the typical day.
- AC-5 Hover, tap or keyboard shows date, bonds traded, price, YTM and trades; the readout adds turnover. Missing trades or turnover are left out, never 0.
- AC-6 A hidden or missing yield is never shown as a number. If the latest traded day's yield is hidden, the tile says "Not applicable" with the existing reason.
- AC-7 Issuer scope shows the volume pane and the bonds-traded and days-traded tiles only.
- AC-8 A window with no trade shows a clear state.
- AC-9 Period buttons are 1W, 1M, 3M (default), 6M. Custom dates (within 12 months) and the size filter sit under "More filters".
- AC-10 The size filter only outlines volume bars outside the range and states the count; its style differs from the above-cap highlight.
- AC-11 "Show as a table" stays, with date, bonds traded, price, YTM, trades and turnover.
- AC-12 The list page's chart popup shows the same design.

## Decisions
- Price is the BSE close as traded, with a price-basis line under the chart.
- Changes run from the first to the last shown value in the window, labelled "since <date>"; none with a single value.
- Removed from the UI: the 12-month period, week and month bars, and the traded-by-period table. API parameters stay.

## Non-functional targets
- The browser does no arithmetic (web decision 0012): the API sends positions, ticks, flags and changes.
- Existing limits apply: same /volumes route (additive fields), route throttle, 60 s edge cache, 5 s read transaction, request log, request and latency metrics, latency and 5xx alarms. At most about 250 market days per response.
- No new dependencies; JS within 200 KB gzipped; unit line coverage above 95%.
- Public data only; no new permissions and no migration expected.
- Compatible rollout: data service first, then web; roll back web first. The web tolerates the new fields early.

## Out of scope
New routes, weekly or monthly price and yield, issuer-level price or yield.

## Assumptions
The mockup is the visual reference; its client-side maths is not the implementation. Past yields can change when the owner reruns the recompute.

## Answers at G2 (2027-01-02)
- AC-3 deviations accepted: custom windows of 71 to about 125 market days label every other traded day; longer ones every 3rd or 4th; phones at 6 months and beyond every 2nd to 4th week; phones may skip a crowded week at any length.
- The usual-range band and the statistics sentence are removed from the site.
- Correction: the price-basis line was described at G1 as existing, but it was designed in yield-price-basis and never built. T9 builds it.
- Every merge deploys, documents included (no [skip ci]), as decided on 2026-12-22.
