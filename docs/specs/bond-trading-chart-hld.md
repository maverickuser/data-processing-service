# Bond trading chart — high-level design

Status: approved at G2 on 2027-01-02 · Requirement: [requirement.md](../plans/completed/bond-trading-chart/requirement.md)

## 1. Problem and goals

The bond page shows trading as bars of units beside a table, without price or yield, so a reader cannot see how they moved with trading. One view, "Price, yield and trading", shows four tiles and three panes on shared BSE market days (AC-1 to AC-12).

- The data service computes every value, position, flag and change (AC-1 to AC-8, AC-10; web decision 0012).
- The site draws them, on the bond page and in the list popup (AC-2, AC-5, AC-9, AC-11, AC-12).

## 2. Non-goals

New routes, weekly or monthly price and yield, issuer-level price or yield, new stored data. The `/volumes` parameters `12M` and `bucket=WEEK|MONTH` stay in the API; the site stops offering them.

## 3. Context

`GET /v1/screener/bonds/{isin}/volumes` returns units only (LLD [section 20.13](structured-file-processing-lld.md#2013-screener-volume-series)). Close price, trades and turnover are in `security_daily_market_summaries` (all three nullable); each date's XIRR and reason are in `security_yields` (section 24). The site draws `LiquidityChart` on the bond page and in the list popup (`VolumeDialog`).

## 4. Design

### 4.1 Components and responsibilities

| Repository | Module | Responsibility | New or changed |
|---|---|---|---|
| data-processing-service | `screener.domain` `TradingChart`, `DailyTrade`, `VolumeRead` | All chart values and positions | New |
| data-processing-service | `screener.application` `VolumeSource`, `GetScreenerVolumes` | Also read the bond's trades for `BOND` daily | Changed |
| data-processing-service | `screener.adapter.persistence` `JdbcVolumeSource` | Third statement, same snapshot | Changed |
| data-processing-service | `screener.adapter.web` `ScreenerVolumesResponse` | Writes `chart` | Changed |
| bond-screener-web | `api`, `domain/tradingChart.ts` | Types, shape check, text | Changed, new |
| bond-screener-web | `components/TradingChart.tsx` and its panes | Draws tiles, panes, readout, table, filters | New; replaces `LiquidityChart` |
| bond-screener-web | `components/BondPage.tsx`, `app/VolumeDialog.tsx`, `app/useVolumeChart.ts` | Use the new chart; period table removed | Changed |

### 4.2 Data flow

```mermaid
sequenceDiagram
    participant R as Reader
    participant W as Site
    participant C as CloudFront (60 s)
    participant S as Read function
    participant D as PostgreSQL
    R->>W: open bond page or popup, pick a period
    W->>C: GET /v1/screener/bonds/{isin}/volumes
    C->>S: miss, with the origin secret
    S->>D: one read-only snapshot: market days, units, bond trades and yields
    alt read fails or exceeds 5 s
        D-->>S: error
        S-->>W: 500 or 503
        W-->>R: "The chart could not be loaded." and Try again
    else
        D-->>S: rows
        S->>S: TradingChart.of
        S-->>W: existing fields and chart
        W-->>R: tiles and panes, or "No trade in this window"
    end
```

### 4.3 Interfaces and contracts

Read OpenAPI 1.17.0 to **1.18.0**, additive: `ScreenerVolumes` gains the required property `chart`, `null` for `bucket=WEEK|MONTH`. Producer: data-processing-service. Consumer: bond-screener-web, which ignores unknown properties today. Semantics are in LLD section 20.13. The OpenAPI files change in the task that implements it (T5). Proposed schemas (all properties required):

```yaml
chart: { oneOf: [{ $ref: '#/components/schemas/ScreenerTradingChart' }, { type: 'null' }] }

ScreenerTradingChart:
  hasTrade: boolean
  slotPercent: number
  days: ScreenerChartDay[]
  tiles:
    bondsTraded: { total: integer, typical: integer|null }
    daysTraded: { traded: integer, marketDays: integer, lastTradedDay: date|null }
    lastPrice: { value: number, date: date, changePercent: number|null, since: date|null } | null
    ytm: { percent: number|null, reason: ScreenerYieldReason|null, date: date, changeBps: integer|null, since: date|null } | null
  volume: { cap: integer|null, typical: { units: integer, heightPercent: number } | null }
  price: ScreenerChartPane | null
  yield: ScreenerChartPane | null
  priceBasis: ScreenerPriceBasis | null
  priceBasisSource: ScreenerPriceBasisSource | null
  sizeFilter: { inRange: integer, tradedDays: integer } | null
ScreenerChartDay:
  date: date
  xPercent: number
  tooltipAlign: START | MIDDLE | END
  labelRow: TOP | BOTTOM | null
  phoneLabel: boolean
  monthLabel: START | END | null
  phoneMonthLabel: START | END | null
  traded: boolean
  units: integer
  barHeightPercent: number
  aboveCap: boolean
  topRank: 1 | 2 | 3 | null
  outsideRange: boolean|null
  closePrice: number|null
  ytm: { percent: number|null, reason: ScreenerYieldReason|null } | null
  numberOfTrades: integer|null
  turnover: number|null
ScreenerChartPane:
  ticks: [{ value: number, yPercent: number }]
  segments: [{ dot: boolean, points: [{ xPercent: number, yPercent: number }] }]
  end: { xPercent: number, yPercent: number }
```

### 4.4 Data and state

No table, column, migration, key or retention change. The site keeps only its chart choice and selected day, in memory.

## 5. Alternatives considered

**A new `/chart` route.** Out of scope by the requirement, and it would repeat the window rules, throttle, alarms and Terraform.

**Send values only and let the site place them.** Less response, but breaks web decision 0012 (no arithmetic).

**Send finished SVG path strings or an SVG image.** Ties the API to one drawing and loses hover and the table. Percent points need only text joining in the site.

**A charting library.** Adds a dependency, computes scales in the browser and risks the 200 KB budget.

**Serve the chart from the in-memory copy.** The copy holds only the latest summary per bond; a year of dates would outgrow its 200 MiB gate.

## 6. Non-functional design

### Observability

The existing request log (route `volumes`), `ScreenerRequest` and `ScreenerLatency`, and `screener-volumes-latency` and `screener-volumes-5xx` alarms cover the route (LLD 20.10). Unreadable stored repairs log one WARN per request with the number of affected dates and count once (LLD 20.13). No new log event, metric, alarm or runbook step. Tracing: `correlationId` as today. The site sends no telemetry (web LLD 9.4).

### Reliability

Same read-only `REPEATABLE READ` transaction and 5 s statement timeout; no write, retry or queue. At most about 250 market days per response (twelve months held). The site aborts a replaced call and offers Try again (web LLD 4.2).

### Performance

The added statement reads at most about 250 rows of one bond by primary-key range and probes; `ISSUER` reads nothing more. Existing targets and alarms apply (p95 300 ms). The response grows to about 140 KB at most (T5 measured 137,849 bytes for 261 traded days, 16 KB gzipped); the 60 s edge cache is unchanged. On a local database, T4 measures the latency of the read for a 12-month bond and T5 the response size and end-to-end latency, each recording it in its PR; a result that puts p95 300 ms in doubt is reported before merge. The owner checks the alarm after T5 deploys (T6). Cost: slightly more transfer; no new resource. JS stays within 200 KB gzipped (`make build`).

### Security and data

Public market data only. No new IAM, database grant (`processing_reader` already reads both tables), secret, parameter or input: the existing parser validates the request.

### Compatibility and rollout

Additive response property; data service first, web second, roll back web first. No new configuration and no `pending` value. No feature flag: the site switches when its PR deploys.

## 7. Test strategy

| Criterion or failure | Service (unit / integration) | Web (unit / Playwright) |
|---|---|---|
| AC-1 tiles | U-SCR-80, U-SCR-81, I-READ-23 | U-WEB-69 / I-WEB-38 |
| AC-2 panes, gaps, dots | U-SCR-80, U-SCR-81, U-SCR-85 | U-WEB-70 / I-WEB-38 |
| AC-3 labels | U-SCR-82 | U-WEB-70 / I-WEB-39 |
| AC-4 cap, top 3, median | U-SCR-80 | U-WEB-70 / I-WEB-38 |
| AC-5 readout | U-SCR-81, I-SCR-32 | U-WEB-71 / I-WEB-39 |
| AC-6 hidden yield | U-SCR-81, I-SCR-32, I-READ-23 | U-WEB-69, U-WEB-71 / I-WEB-40 |
| AC-7 issuer | U-SCR-83, U-SCR-84 | U-WEB-72 / I-WEB-38 |
| AC-8 no trade | U-SCR-80 | U-WEB-72 / I-WEB-40 |
| AC-9 periods, More filters | existing U-SCR-28 | U-WEB-73 / I-WEB-40 |
| AC-10 size filter | U-SCR-83 | U-WEB-73 / I-WEB-40 |
| AC-11 table | U-SCR-81 | U-WEB-74 / I-WEB-40 |
| AC-12 popup | not applicable (same route) | U-WEB-75 / I-WEB-39 |
| Read fails; unreadable repair | I-SCR-32, existing 5xx cases | U-WEB-75 / I-WEB-40 |

New ranges: service U-SCR-80 to U-SCR-85, I-SCR-32, I-READ-23; web U-WEB-68 to U-WEB-75, I-WEB-38 to I-WEB-40. No load or smoke case: the route's smoke tests send no origin secret.

## 8. Rollout and merge order

**Every merge to `main` deploys, in both repositories**, documentation included (`deploy.yml` runs on any push to `main`). No merge uses `[skip ci]`, following the owner's last decision on this (Q-B, 2026-12-22, [yield-price-basis plan](../plans/active/yield-price-basis.md)); a design PR's deploy releases unchanged code.

1. data-processing-service: T1 design; T2 and T3 `TradingChart` (unused code); T4 the read and use case (chart built, not sent); T5 response and OpenAPI 1.18.0. T2 to T5 each deploy. T6: after T5, the owner checks the volumes alarms; only T14 waits for it.
2. bond-screener-web: T7 design; T8, once a public GET to `https://bonds.kagent.app/v1/screener/bonds/{isin}/volumes` answers `chart`, re-sync to 1.18.0; T9 to T11 new components (unused); T12 switch both places; T13 remove the old chart. Each of T8 to T13 deploys the site.
3. data-processing-service: T14 closes the plan and status file.

The [plan](../plans/completed/bond-trading-chart.md) holds each task's scope and tests.

Rollback: revert T13 to T8, newest first, before reverting T5.

## 9. Risks and owner decisions

| Risk | Mitigation |
|---|---|
| The web copy is at 1.14.0, so T8 (W-1) also brings in 1.15.0 to 1.17.0 | T8 runs type, shape and fixture checks; anything beyond type and fixture updates is reported before T9 (W-2a) |
| A BSE close with accrued interest jumps on coupon dates | Accepted (requirement); the price-basis line, built in T9 (U-WEB-69, I-WEB-38), says how the price is quoted |
| Past yields change after a recompute | Accepted (requirement); 60 s edge cache only |
| 250 daily slots are about 1 px wide on a phone | Reachable only by custom dates; the table gives every value |
| A large `ISSUER` window is slow | Unchanged statement; existing alarm |

Decided by the owner at G2 (2027-01-02):

1. The four ways date labels differ from AC-3 are accepted:
   - Custom windows of 71 to 125 market days, shorter than 6 months, label every other traded day, not every one.
   - Windows over about 6 months (over 140 market days) label every third or fourth traded day, not every other one.
   - Phones at 6 months and beyond label every second to fourth week, not about one a week.
   - Phones of any window length, 3 months included, leave out a week's label that would fall too close to the one before, such as a Monday after a labelled Friday.

   The mockup was a visual guide with sample data and is not published; this document and the web LLD replace it. Also unlike the mockup: wider screens set day labels in two alternating rows, and price and yield tick labels sit inside the plot, so that long prices and every day of 3 months fit.
2. Today's usual-range band and statistics sentence (longest stretch without a trade) are removed from the site. The API still sends both.
3. Every merge deploys, documentation included, with no `[skip ci]`, as decided on 2026-12-22 (Q-B).
