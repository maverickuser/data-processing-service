# Screener derived values — high-level design

Status: approved at G2 (2026-12-19) · Requirement: [requirement.md](../plans/completed/screener-derived-values/requirement.md) (G1 approved 2026-12-18; AC-6 amended at G2, 2026-12-19) · Plan (completed 2026-12-19): [screener-derived-values.md](../plans/completed/screener-derived-values.md) · Decisions: [0016](../decisions/0016-screener-derived-values.md) here, [bond-screener-web 0012](https://github.com/maverickuser/bond-screener-web/blob/main/docs/decisions/0012-render-derived-values.md) (web 0010 is #38's compact notices, 0011 #40's dense filter rail)

This document is authoritative for the cross-repository design of the feature. Each repository's LLD is authoritative for its internals: this repository's [LLD sections 20.6–20.13](structured-file-processing-lld.md#206-screener-universe-and-derived-attributes), and the [bond-screener-web LLD](https://github.com/maverickuser/bond-screener-web/blob/main/docs/specs/bond-screener-web-lld.md) (sections 3.1, 3.4, 4.2 and 5).

data-processing-service (DPS) is the lead repository: it owns the data, every rule that derives a value, and the read OpenAPI. bond-screener-web (web) renders the values and holds the sentence templates.

## 1. Problem and goals

The site shows bonds from stored data, but five values a buyer needs are missing or worked out in the browser: how much face value is still outstanding, what a number of bonds costs and returns, whether the bond trades at all, how old its price is, and how often it traded. The data to derive them is already stored. The goal is that the API returns each value, so the site only renders.

- G-1 (AC-1): the details give one bond's outstanding face value on the as-of date and which rule gave it.
- G-2 (AC-2): the details' cash flows give "You pay", "Total you receive" and "You earn" for the requested number of bonds, with the values behind an "In plain words" summary.
- G-3 (AC-3): the details flag a bond with no trade in the 3 months up to the latest trade date.
- G-4 (AC-4, AC-5): the details give the price's age in days and whether it is stale; the list and facets give the data's age and stale flag, and the browser's own date arithmetic is removed.
- G-5 (AC-6 as amended at G2): the volume series gives the first traded day, days traded out of market days, the longest stretch without a trade (both counted from the first traded day) and the last traded day, for the chart's scope and period.
- G-6 (AC-7, AC-8): the read OpenAPI moves to 1.5.0 by adding properties only; no new web code computes a date difference, sum, product, ratio or comparison of API values.

## 2. Non-goals

- Yield to maturity (B1), accrued interest, clean or dirty prices.
- Any value on list rows; any change to the copy or its hourly load; any table, migration, job or write-path precompute (requirement: everything is computed at read time).
- Filling list income for `PART_REPAYMENT` rows from the outstanding face value.
- Showing a mismatch between NSDL's and the bhavcopy's face value (DPS tech debt).
- Moving the site's other arithmetic ("N months / Y.Y yrs left", "% rated A or better", the restricted-issue threshold). That is web tech debt for a follow-up.
- New routes, logs, metrics or alarms.

## 3. Context

- **Screener routes.** Four routes on the read function, behind the origin check, throttles (10 per second, burst 20) and `public, max-age=60` ([LLD 20.10](structured-file-processing-lld.md#2010-screener-access-caching-warm-up-and-observability)). The list and facets are served from the in-memory copy ([20.6–20.9](structured-file-processing-lld.md#209-screener-copy-loading-refresh-and-performance)); the details join the copy's row with three per-ISIN statements in one 5-second transaction ([20.12](structured-file-processing-lld.md#2012-screener-bond-details)); the volume series reads market days and units per day in one 5-second transaction ([20.13](structured-file-processing-lld.md#2013-screener-volume-series)).
- **What already exists in code.** `CashFlowScheduler` follows the face value from `original_face_value` through the `SCHEDULE` list's partial and full redemptions, past ones included, and lists only payments after `asOfDate`. The copy row holds the latest BSE summary (`lastTrade`: date, close price, face value) and the 14 period volumes. `DailyVolumes` holds the window's market days and the units per day (a day may be absent or present with 0 units).
- **The stale banner today.** web `src/domain/staleness.ts` counts calendar days in `Asia/Kolkata` from `latestTradeDate` to the browser clock and shows the banner above 7 days (web AC-14). Since web decision 0010 (#38) it is a dismissible notice reading "Prices as of D MMM YYYY, the latest trade on record (N days ago).", hidden for a dismissed date (`staleDismissedFor`); this feature keeps that text and dismissal and supplies N and the stale flag from the API.
- **The structure flag.** `PART_REPAYMENT` comes from the copy load's V14 index, which matches `Partial Redemption` in both NSDL lists and at any date ([20.6](structured-file-processing-lld.md#206-screener-universe-and-derived-attributes), "Structure").
- **Rollout.** Every merge to `main` deploys, in both repositories. DPS production runs the screener routes at read OpenAPI 1.4.0: #121's deploy and smoke succeeded on 2026-12-18 ([implementation-status.md](../plans/implementation-status.md)). The smoke tests send no origin secret, so they reach no screener body. The web's shape checks (`src/api/shape.ts`) accept properties they do not name; its OpenAPI copy is re-synced by `scripts/sync_dps_openapi.sh` from DPS `origin/main`, and its contract checks then require the generated types, view types and fixtures to follow.

## 4. Design

### 4.1 Components and responsibilities

| Repository | Package or module | Responsibility | New or changed |
|---|---|---|---|
| DPS | `screener.domain.DataAge` | Whole calendar days from a date to `asOfDate`, never negative; stale above 7 | new |
| DPS | `screener.domain.CashFlowScheduler`, `CashFlowTable` | Also records `FaceValueAtAsOf` for the redemptions due on or before `asOfDate`: `partialValue` (the face value followed through partial redemptions only), `lastPartialOn` and `fullRedemptionOn` (LLD 20.12 step 7) | changed |
| DPS | `screener.domain.OutstandingFaceValue`, `FaceValueBasis` | The rule chain of AC-1 and its basis | new |
| DPS | `screener.domain.PurchaseSums` | `youPay`, `youReceive`, `youEarn`, `youGetBack` | new |
| DPS | `screener.domain.LiquidityStatistics` | First traded day, then market days, days traded and longest gap from it, last traded day | new |
| DPS | `screener.domain.BondDetail`, `DatedVolumeSeries` | Carry the new values | changed |
| DPS | `screener.application.GetScreenerBondDetail`, `GetScreenerVolumes` | Build them from the reads they already make | changed |
| DPS | `screener.adapter.web` response records | Write the new properties | changed |
| DPS | read OpenAPI | 1.4.0 → 1.5.0, properties added | changed |
| web | `docs/specs` OpenAPI copy, `src/api/generated`, `src/domain/viewTypes.ts`, `src/api/shape.ts`, fixtures | Re-sync to 1.5.0 | changed |
| web | `src/domain` (`plainWords.ts`, `priceAge.ts`, `faceValue.ts`, `liquidity.ts`) | Sentence templates filled with API values; no arithmetic | new |
| web | `src/domain/staleness.ts`, `AppDeps.now` | Removed: the banner reads `stale` and `latestTradeAgeDays` | removed |
| web | `components` (`ResultStates`, `BondDetail`, `BondPage`, `RowCashFlow`, `LiquidityChart`) | Render the rows, lines and summary | changed |

Dependency edges are unchanged: DPS adapter → application → domain; web `components` → `domain`, `app` → everything.

### 4.2 Data flow

```mermaid
sequenceDiagram
    participant B as Browser (web)
    participant CF as CloudFront /v1/screener/*
    participant C as ScreenerController (DPS)
    participant U as Use case
    participant H as ScreenerCopyHolder
    participant DB as PostgreSQL
    B->>CF: GET /v1/screener/bonds/{isin}?quantity=4
    CF->>C: forwarded with origin secret (cache miss)
    C->>U: GetScreenerBondDetail.find(isin, 4)
    U->>H: current() (may reload the copy; failure gives 503)
    H-->>U: copy row (lastTrade, 3M volume) and asOfDate
    U->>DB: existing 3 statements, 5 s timeout (failure gives 503/500)
    DB-->>U: original face value, SCHEDULE cash flows
    U->>U: CashFlowScheduler (table and FaceValueAtAsOf)
    U->>U: OutstandingFaceValue, PurchaseSums, DataAge, thinlyTraded
    U-->>C: BondDetail
    C-->>CF: 200 public, max-age=60 (unknown inputs give null fields)
    CF-->>B: body
    B->>B: shape check, then fill sentence templates with values as sent
    Note over B,C: volumes: GetScreenerVolumes reads DailyVolumes once, builds bars and LiquidityStatistics
    Note over B,C: bonds and facets: DataAge of the copy's anchor date, no database read
```

Failure paths are those of today: a copy that cannot load is a `503` with `Retry-After`; a timed-out per-ISIN read is a `503`; a programming error a `500`; a bond outside the copy a `404`. An input that is not known never fails a request: its derived value is `null`.

### 4.3 Interfaces and contracts

Producer DPS, consumer web, read OpenAPI 1.4.0 → **1.5.0**. Every addition is a response property, required (always present) and, where stated, nullable. No parameter, path, status or existing property changes. Field list:

| Response | Property | Type | Null when |
|---|---|---|---|
| `ScreenerBondPage`, `ScreenerFacets` | `latestTradeAgeDays` | integer ≥ 0 | `latestTradeDate` is null |
| | `stale` | boolean | `latestTradeDate` is null |
| `ScreenerBondDetail` | `lastTradeAgeDays` | integer ≥ 0 | no last trade date (never in the universe) |
| | `priceStale` | boolean | as `lastTradeAgeDays` |
| | `thinlyTraded` | boolean | never |
| | `outstandingFaceValue` | object `{value: number ≥ 0, basis: PARTIAL_REDEMPTION \| FULL_REDEMPTION \| ORIGINAL_FACE_VALUE \| LAST_TRADE, changedOn: date \| null}`; `FULL_REDEMPTION` (value 0) only on a matured row (G2-R2) | no rule gives a value |
| `ScreenerBondDetail.cashFlows` | `youPay` | number | no close price |
| | `youReceive` | number | `totalForQuantity.total` is null, or no payment is listed |
| | `youEarn` | number (signed) | `youPay` or `youReceive` is null |
| | `youGetBack` | object `{comparedWithYouPay: MORE \| LESS \| SAME, by: number ≥ 0}` | `youEarn` is null |
| `ScreenerVolumes` | `statistics` | object `{firstTradedDay: date \| null, marketDays: integer ≥ 0, daysTraded: integer ≥ 0, longestNoTradeDays: integer ≥ 0, lastTradedDay: date \| null}`; `marketDays` and `longestNoTradeDays` count from `firstTradedDay`, or the whole window when nothing traded | never (its two days when nothing traded) |

The 1.5.0 schema text, proposed here and written into `data-processing-service-read-openapi.yaml` and its generated JSON by the DPS task that serves the values (so the deployed API and its published contract never disagree). Flow scalars holding a comma are quoted (`make check-contracts`); `null` appears only inside `type` lists and `oneOf`, as today:

```yaml
# ScreenerBondPage and ScreenerFacets: add to required and properties
latestTradeAgeDays: { type: [integer, 'null'], minimum: 0, description: "Whole calendar days from latestTradeDate to asOfDate, never negative; null without latestTradeDate (since 1.5.0)." }
stale: { type: [boolean, 'null'], description: "latestTradeAgeDays is more than 7; null without latestTradeDate (since 1.5.0)." }
# ScreenerBondDetail: add to required and properties
lastTradeAgeDays: { type: [integer, 'null'], minimum: 0, description: "Whole calendar days from bond.lastTrade.tradeDate to asOfDate, never negative (since 1.5.0)." }
priceStale: { type: [boolean, 'null'], description: lastTradeAgeDays is more than 7 (since 1.5.0). }
thinlyTraded: { type: boolean, description: "No unit of this bond traded in the 3 months up to latestTradeDate (since 1.5.0)." }
outstandingFaceValue:
  description: "One bond's face value on asOfDate and the rule that gave it; null when none does (since 1.5.0)."
  oneOf:
    - type: object
      required: [value, basis, changedOn]
      properties:
        value: { type: number, minimum: 0 }
        basis: { type: string, enum: [PARTIAL_REDEMPTION, FULL_REDEMPTION, ORIGINAL_FACE_VALUE, LAST_TRADE], description: The rule that gave the value. }
        changedOn: { type: [string, 'null'], format: date, description: The redemption's due date; null for the other bases. }
    - type: 'null'
# ScreenerBondDetail.cashFlows: add to required and properties
youPay: { type: [number, 'null'], description: "Last close price times quantity, no accrued interest; null without a price (since 1.5.0)." }
youReceive: { type: [number, 'null'], description: "totalForQuantity.total; null when unknown or when no payment is listed (since 1.5.0)." }
youEarn: { type: [number, 'null'], description: "youReceive minus youPay; negative when less comes back (since 1.5.0)." }
youGetBack:
  description: "How youReceive compares with youPay and by how much; null when youEarn is null (since 1.5.0)."
  oneOf:
    - type: object
      required: [comparedWithYouPay, by]
      properties:
        comparedWithYouPay: { type: string, enum: [MORE, LESS, SAME] }
        by: { type: number, minimum: 0 }
    - type: 'null'
# ScreenerVolumes: add to required and properties
statistics:
  type: object
  description: "The window's market days and trading, for the request's scope and period (since 1.5.0)."
  required: [firstTradedDay, marketDays, daysTraded, longestNoTradeDays, lastTradedDay]
  properties:
    firstTradedDay: { type: [string, 'null'], format: date, description: "The first market day of the window with units above 0; null when none." }
    marketDays: { type: integer, minimum: 0, description: "Market days from firstTradedDay on; every market day of the window when nothing traded." }
    daysTraded: { type: integer, minimum: 0, description: Market days with units above 0. }
    longestNoTradeDays: { type: integer, minimum: 0, description: "Most consecutive market days without a trade from firstTradedDay on, an open run at the end included; every market day of the window when nothing traded." }
    lastTradedDay: { type: [string, 'null'], format: date, description: The last market day with units above 0. }
```

`info.version` becomes `1.5.0`. Compatibility: adding response properties is backward compatible for the deployed web (its shape checks allow unknown properties, verified in `src/api/shape.ts`), so DPS deploys first. The web re-sync then makes them required on its side.

### 4.4 Data and state

None. No table, column, index, migration, bucket, queue or cache entry is added; the copy and its load are unchanged. Every value is computed per request from the copy's row and the reads the route already makes, and lives only in the response. The edge cache keeps a response 60 seconds, keyed on the full query string, as today.

## 5. Alternatives considered

**Precompute on the write path or in the copy.** Store the outstanding face value or the statistics when NSDL details or a bhavcopy are written, or hold them in each copy row. Rejected at G1: it adds a migration or a heavier hourly load (I-SCR-15a would need a rerun), and every value depends on `asOfDate` or on the request (quantity, scope, period), so it would still be finished at read time. The read-time cost is a few arithmetic steps over data already in memory.

**The browser computes from existing fields.** Rejected before G1: the browser calculates nothing (owner rule), and the site would have to repeat DPS's face-value and window rules.

**A separate "derived values" route.** Rejected: one more call per bond page, route, throttle and two alarms, for values that belong to responses the page already fetches.

**Sending only `youEarn` and letting the site pick "more" or "less".** Rejected: choosing by the sign is a comparison of an API value, and showing "less, by ₹X" needs a negation (AC-8). `youGetBack` carries both.

**Literal fallback to `original_face_value` after a partial redemption with no `new_face_value`.** Rejected by the owner at G2 (OQ-1, option (a) chosen: the bhavcopy face value, else `null`): the original face value is known to be out of date then, so showing it would overstate what is outstanding.

**Counting liquidity over the whole window.** AC-6 as first written counted every market day of the window. Rejected by the owner at G2 (Q2): a bond first listed inside the window would read as idle for the days before it existed. The counts start at the first traded day, which the response sends.

**Nulling the purchase sums of a matured bond.** Rejected by the owner at G2 (Q1): the values stay as derived, and the site adds a sentence chosen by `bond.matured`.

**A full redemption gives 0 whatever the bond's state.** Rejected by the owner at G2 (R2): a full redemption NSDL moved stays stored under its old date, so a live bond would read ₹0. Rule 1 applies only to a matured row; otherwise the full redemption is passed over.

## 6. Non-functional design

**Observability.** No new log event, field, metric, dimension or alarm (LLD 20.10). The routes already log `Screener request served` without ISINs or parameter values and record `ScreenerRequest` and `ScreenerLatency` per route; the `bond`, `volumes`, `bonds` and `facets` latency and 5xx alarms cover them. A defect in the new code surfaces as a `500` in those alarms and the exception handler's line with its `correlationId`. Tracing: not applicable, the service has no tracing and no boundary is added. Runbook: unchanged, no new failure mode.

**Reliability.** No new outbound call, retry or timeout: the details keep their 5-second statement timeout and the volumes theirs. Unknown inputs give `null`, never an error or a guess (requirement). All arithmetic is exact `BigDecimal`/`BigInteger`; day counts are whole numbers of days; nothing is rounded.

**Performance and capacity.** Targets unchanged (LLD 20.9: p95 300 ms, p99 800 ms from the copy). Added work per request: the details a constant number of decimal operations and one date difference; the volumes one pass over at most about 250 market days already in memory; the list and facets one date difference. No new statement, so the database load, I-SCR-15a and the credit model are unchanged. I-SCR-15b is not rerun (the in-memory list and facets work gains one constant step). Data volume unchanged (about 10⁴ securities, at most about 250 trade days per window). Cost: none added; response bodies grow by under 1 KB.

**Security and data.** No route, parameter, IAM statement, secret or personal data. The origin check, throttles and input limits are unchanged. Values are public market data derived from stored fields; `basis` names a rule, not the internal field-source map, which stays unexposed (LLD 20.1). The property is not called `source`, a word U-SCR-07's guard bans from every screener body; that guard allows `outstanding` in the details only as the name `outstandingFaceValue`.

**Compatibility and rollout.** Additive OpenAPI minor bump. DPS deploys first and is safe alone; web then re-syncs (required properties) once a live request through the site shows DPS production serving 1.5.0, then renders. No processing contract change, so no job rerun. No feature flag: the web renders a value only after its own PR, and rolling back the web never breaks it against a newer DPS.

**Caching.** Unchanged: `public, max-age=60`, keyed on the full query string. Ages change only when a copy loads, so the edge adds at most 60 seconds to the copy's hour, as for every other value.

**Quality gates.** DPS unit coverage above 95% (`make coverage-check`), ArchUnit unchanged edges, `make check-contracts` (YAML/JSON parity, no stray nulls) and `make check-docs`. Web coverage above 95%, the module rules (no new edge), `make check-contracts` (copy provenance, generated types, fixtures).

## 7. Test strategy

| Criterion or failure mode | DPS | web |
|---|---|---|
| AC-1 outstanding face value, each rule and the `PART_REPAYMENT` difference | unit U-SCR-18 (extended), U-SCR-22; integration I-SCR-18 | unit U-WEB-29; Playwright I-WEB-19 |
| AC-2 purchase sums, null inputs, empty table | unit U-SCR-23; I-SCR-18 | unit U-WEB-28; I-WEB-19, I-WEB-20 |
| AC-3 thin trading | unit U-SCR-19 (extended); I-SCR-18 | unit U-WEB-30; I-WEB-19 |
| AC-4 price age, 7/8-day and midnight edges | unit U-SCR-24; I-SCR-18 | unit U-WEB-30; I-WEB-19 |
| AC-5 banner from the API, `staleness.ts` removed | unit U-SCR-24, U-SCR-26; I-SCR-18 | unit U-WEB-10 (changed); I-WEB-08 (changed) |
| AC-6 liquidity statistics (as amended at G2), first traded day, open gap, issuer scope | unit U-SCR-25, U-SCR-21 (extended); I-SCR-18 | unit U-WEB-31; I-WEB-19 |
| AC-7 contract | contract I-READ-06 (extended), `make check-contracts`; unit U-SCR-07, U-SCR-26 | contract C-WEB-01, C-WEB-02 (fixtures at 1.5.0) |
| AC-8 thin client | — | unit U-WEB-32 (renders deliberately inconsistent API values as sent), U-WEB-16 (module rules unchanged) |
| Owner Q1: a matured bond keeps its values; R2: a full redemption gives 0 only when matured | unit U-SCR-22, U-SCR-23 | unit U-WEB-28, U-WEB-30; I-WEB-19 |
| Failure: negative or missing followed face value | unit U-SCR-22; I-SCR-18 | unit U-WEB-29 ("Not on record") |
| Failure: copy load fails, read times out | existing U-SCR-15, I-SCR-16, I-SCR-17 (unchanged behaviour) | existing I-WEB-16/17 states |

New ID ranges: DPS U-SCR-22 to U-SCR-26 and I-SCR-18; web U-WEB-28 to U-WEB-32 and I-WEB-19 to I-WEB-20. No load or smoke case is added: the smoke tests send no origin secret, and no latency target is tighter than today's.

## 8. Rollout and merge order

1. **DPS design PR** (D-0, this branch, `docs/screener-derived-values`): documents only, with its row and the corrected Deployment section in `implementation-status.md`. Its merge to `main` runs `deploy.yml` (push to `main`) and then `smoke.yml`, releasing unchanged code (owner, G3: every merge deploys, no `[skip ci]`).
2. **web design PR** (W-0, `docs/screener-derived-values-web` in bond-screener-web): documents only, with its status row. Its merge runs `ci.yml` and `deploy.yml` (push to `main`), which redeploys the unchanged site and runs S-WEB-01.
3. **DPS implementation PRs** (D-1a, D-1b, then D-2). Each PR runs `ci.yml`, and `load.yml` because it touches `screener/**` (outside `ci passed`); each merge runs `deploy.yml` on `main` (migrate, apply, promote) and `smoke.yml` (S-01, S-02, S-06, S-07). D-2 publishes read OpenAPI 1.5.0. Safe alone: the deployed site ignores the new properties.
4. **Gate.** DPS production runs today (#121's deploy and smoke on 2026-12-18). After D-2's deploy and smoke are green, a live `GET https://bonds.kagent.app/v1/screener/facets` must answer with `stale` and `latestTradeAgeDays`. That answer is W-1's PR evidence. The smoke tests cannot stand in for it: they send no origin secret, so they never see a screener body.
5. **web re-sync PR** (W-1): `scripts/sync_dps_openapi.sh` from DPS `origin/main` at D-2's merge commit, the generated types, view types, shape checks and fixtures. Its merge runs `deploy.yml` (CI rerun, Terraform apply, upload, S-WEB-01). From here the site requires the new properties.
6. **web rendering PRs**, a chain: W-2 (stale banner), then W-3 (bond page lines), then W-4 (purchase rows and "In plain words"), because W-4's tests assert the lines of W-2 and W-3. Each merge deploys the site. W-4 also closes the web plan.
7. **DPS close**: the DPS plan moves to `docs/plans/completed/` after W-4 merges.

Rollback: revert web PRs first (newest first); a reverted web keeps working against DPS 1.5.0. Revert DPS D-2 only after every web PR from W-1 on is reverted, because W-1's shape checks require the new properties. No data to roll back.

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| The web re-sync merges while DPS production still answers 1.4.0, so every shape check fails and the site shows errors | Gate 4 above: W-1's PR evidence is a live `GET https://bonds.kagent.app/v1/screener/facets` showing `stale` and `latestTradeAgeDays` |
| "You pay about" misleads: the last close can be old and has no accrued interest | The price-age line is always shown next to it and emphasised when `priceStale`; the wording says "about" and "at its last trade on D" (web LLD 4.2) |
| A stored partial redemption NSDL later moved lowers the outstanding face value too early; a moved full redemption would show ₹0 for a bond still trading | Partial: accepted at G1, DPS tech debt, `changedOn` shows the date used. Full: mitigated by the guard (owner answer G2-R2): `FULL_REDEMPTION` only for a matured row, otherwise the full redemption is passed over; U-SCR-22 pins both cases |
| Partial redemptions only in NSDL's `INTEREST` list are not followed, so `PART_REPAYMENT` and `ORIGINAL_FACE_VALUE` appear together | The `ORIGINAL_FACE_VALUE` line names its limit: "As issued; NSDL's payment schedule shows no part repayment due by {asOfDate}" (web LLD 4.2), true of the `SCHEDULE` list it reads; DPS tech debt; I-SCR-18 pins the behaviour |
| The bhavcopy face value may be the issue's original rather than the outstanding one | It is used only when NSDL gives no usable value (owner, G2 answer OQ-1), and labelled "From the exchange's record of the last trade on {date}"; mismatch reporting is tech debt |
| `original_face_value` is mapped from NSDL's `issuePrice`, so a discount or premium issue shows its issue price as `ORIGINAL_FACE_VALUE` | DPS tech debt (2026-12-19); the line says "As issued", which is what the stored value is; a later mapping change fixes rule 3 and the cash-flow table together |
| A negative `new_face_value` (the column has no sign check) would break the contract's `minimum: 0` | Treated as unknown, like a missing one (LLD 20.12); U-SCR-22 and I-SCR-18 pin it |
| Pluralisation and "today" in sentences could be read as comparisons of API values (AC-8) | The owner ruled at G2 (Q3) that choosing a word form is formatting; web LLD 1, web decision 0012 and the AGENTS.md Thin client invariant record it; no two API values are ever combined or compared |

**Settled at G2 (owner, 2026-12-19; G2 approved).** Q1: a matured bond keeps its values, and the site adds a sentence. R2: a full redemption gives 0 only for a matured row. Q2: liquidity statistics count from the first traded day (AC-6 amended). Q3: word forms are formatting. OQ-1: option (a), the bhavcopy face value, else `null`. OQ-2: option (a), `youReceive`, `youEarn` and `youGetBack` are `null` when no payment is listed.

OQ-3: the wording of web LLD 4.2, "Derived values: wording", is approved.

**Open questions.** None.
