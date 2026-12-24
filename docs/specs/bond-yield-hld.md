# Bond yield (YTM) — high-level design

Status: approved at G2 (2026-12-21) · Requirement: [requirement.md](../plans/completed/bond-yield/requirement.md) (G1 approved 2026-12-20) · Plan: [bond-yield.md](../plans/completed/bond-yield.md) · Decisions: [0020](../decisions/0020-store-bond-yields-at-publication.md) and [0021](../decisions/0021-bond-yield-method.md) here, [bond-screener-web 0017](https://github.com/maverickuser/bond-screener-web/blob/main/docs/decisions/0017-render-bond-yield.md) · Revised in part by [decision 0032](../decisions/0032-too-close-to-maturity.md) (reason `TOO_CLOSE_TO_MATURITY`; LLD 24.5)

This document is authoritative for the cross-repository design of the feature. Each repository's LLD is authoritative for its internals: this repository's [LLD section 24](structured-file-processing-lld.md#24-bond-yield) (computation, storage, recompute) and the sections decision 0020 changes: 8.1 and 13.7 (publication), 20 (route table), 20.6, 20.7 and 20.9 to 20.12 (reads), 22.1 (schema), 23.1, 23.5 and 23.8 (functions, roles, metrics), and the [bond-screener-web LLD](https://github.com/maverickuser/bond-screener-web/blob/main/docs/specs/bond-screener-web-lld.md) sections 3.1, 4.2 and 5.

data-processing-service (DPS) is the lead repository: it owns the prices, the NSDL cash flows, the computation, the stored yields and the read OpenAPI. bond-screener-web (web) renders what the API sends. data-fetch-service is not changed.

## 1. Problem and goals

The screener shows a bond's price but not what that price returns, the figure a buyer compares bonds by. Both inputs are stored: BSE's daily close price and NSDL's scheduled cash flows. The goal is that DPS computes a yield for every BSE daily summary when it stores the summary, keeps it right when NSDL's data arrives or changes, and the API sends it for the site to render.

- G-1 (AC-1, AC-3): each accepted BSE summary has one stored yield record, written in the bhavcopy's publication transaction, deterministic for the same inputs.
- G-2 (AC-2): an NSDL publish that changes a yield input recomputes that bond's stored yields of the 12-month window in its own transaction.
- G-3 (AC-4, AC-5, AC-7): the headline XIRR and the street yield follow section 4.5's method and match independently generated golden values within 1e-6.
- G-4 (AC-6): when no figure can be given, a reason from a fixed list is stored and sent, never 0.
- G-5 (AC-8): the bond page shows YTM as a key figure with its price date, street and VWAP yields in the details, and the list a sortable YTM column, all rendered as sent.
- G-6 (AC-9): an internal, resumable and rerunnable recompute fills every stored summary.
- G-7 (AC-10, NFRs): one metric by outcome, logs without prices, the processing and read budgets of section 6.

## 2. Non-goals

- Yield to call, put or worst; the "callable on D" flag, which `bond-page-data` serves and shows under the YTM key figure (section 8).
- Estimating missing amounts; an exchange holiday calendar; any NSDL contract change.
- BSE's own `icdm` yields, except as the offline calibration of section 3.1.
- The yield slider, the "Yield 10% or more" preset and the median.
- Changing "You pay" (decision 0016 keeps the close price without accrued interest).
- The other bond-page fields (`bond-page-data`).

## 3. Context

- **Bhavcopy publication.** `PublishDailyMarketSummaries` runs one transaction per file: it creates missing securities, locks every traded security row `FOR UPDATE` in ISIN order, stores coupons, writes the outbox requests, upserts the summaries and finishes the job ([LLD 8.1](structured-file-processing-lld.md#81-transaction-boundary)).
- **NSDL publication.** `PublishSecurityDetails` runs one transaction per request: it locks the security row `FOR UPDATE`, applies changed scalars, appends new collection entries (cash flows are append-only) and finishes the job ([LLD 13.7](structured-file-processing-lld.md#137-execution-transaction-and-failure-handling)).
- **Ordering.** Jobs of one trade date run one at a time, and jobs of one ISIN run one at a time ([LLD 8.2](structured-file-processing-lld.md#82-reliable-delivery-through-the-outbox)). A bhavcopy job and an NSDL job are in different ordering groups, so they can run at the same moment for the same ISIN; both take that ISIN's row lock before reading or writing, which serialises them (section 4.4).
- **Screener.** The list and facets are served from an hourly in-memory copy loaded by an anchor read and three statements ([LLD 20.9](structured-file-processing-lld.md#209-screener-copy-loading-refresh-and-performance)); a bond's details add three statements per request ([LLD 20.12](structured-file-processing-lld.md#2012-screener-bond-details)). `CashFlowScheduler` already reads NSDL's `SCHEDULE` list (per-bond amounts) and keeps the last entry per event type and due date; the yield reuses that rule but not its principal and interest split, which follows `original_face_value` (NSDL's issue price) and would call a redemption premium interest. NSDL lists interest and redemption as separate entries (in all 60 calibrated bonds). `InterestSchedule.frequency` classifies the interest frequency (decision 0012).
- **Past decisions superseded.** DPS decision 0016 and LLD 20.6/20.7/20.12 keep yield out and compute only at read time; the U-SCR-07 guard bans the word in screener bodies. Web decision 0013 leaves YTM out; web guards U-WEB-12 and U-WEB-15 ban the words "yield" and "XIRR". Decisions 0020, 0021 and web 0017 supersede exactly those parts.

### 3.1 Regulatory and market basis (G2 item 1)

Superseded in part (2026-12-22): the conclusion that `fgroup` closes are clean holds for BSE's reported (`icdm`) prices only; about one `fgroup` close in ten includes accrued interest. Each bond's price basis is decided by [decision 0028](../decisions/0028-bond-price-basis.md) and applied by calculation version 2 ([decision 0029](../decisions/0029-yield-calculation-version-2.md)); see the [yield-price-basis HLD](yield-price-basis-hld.md).

Quoted verbatim; each source as retrieved on 2026-12-20.

- **Cash-flow dates are the scheduled due dates.** SEBI circular SEBI/HO/DDHS/DDHSPOD1/P/CIR/2025/72 of May 13, 2025, paragraph 1.3, inserted as clause 9 of Chapter XXII of the NCS Master Circular (read from the copy published by the Calcutta Stock Exchange, `cse-india.com/upload/cse_notice/May_132025_2.pdf`, and confirmed word for word in the master circular below): "In order to simplify the process of yield to price computation for non-convertible securities, cash flow dates regarding payment of interest/ dividend/ redemption for the securities traded on RFQ platform for the purpose for yield to price computation shall not be adjusted for day count convention and shall accordingly be based on the due date of payment as per the cash flow schedule and not as per the date of payment." Used: every cash flow is dated by NSDL's `due_date`, never `payment_date`.
- **Day count for interest is Actual/Actual.** SEBI Master Circular SEBI/HO/DDHS/DDHS-PoD/P/CIR/2025/0000000137, issued October 15, 2025 (sebi.gov.in, attachment `1760532257519.pdf`), Chapter III, clause 1: "The cash flows emanating from the non-convertible securities according to the day count convention (Actual/ Actual) shall be mentioned in the offer document, by way of an illustration." Clause 4: "If a leap year (i.e. February 29) falls during the tenor of a security, then the number of days shall be reckoned as 366 days (Actual/ Actual day count convention) for the entire year, irrespective of whether the interest/ dividend is payable annually, half yearly, quarterly or monthly." Used: accrued interest is an actual-day share of NSDL's own amount for the period, so the issuer's Actual/Actual is already inside the amount.
- **Chapter XXII is about the RFQ platform** ("Request for Quote (RFQ) platform for trade execution and settlement of trades in listed Non-convertible Securities…"); its only yield text is clause 9 above. Neither Chapter XXII nor any other part of the October 2025 master circular contains the word "XIRR".
- **Clean and dirty prices are both disclosed to retail buyers.** The same master circular, Annexure XXIB ("Minimum Disclosure Requirements (as applicable) for each security offered on the Online Bond Platform"), items 7 and 11: "Face Value, Clean price and Dirty price" and "Yield: Current yield and yield to maturity; calculation of such yields". It prescribes no yield formula.
- **Not found in any text retrieved:** a BSE or SEBI statement that BSE debt-segment (`fgroup`) close prices are clean, and the settlement cycle of `fgroup` trades. The owner settled both on 2026-12-20 after the calibration below: proceed on clean prices, and fix the settlement rule by calibration.
- **XIRR is this design's choice, not SEBI's.** No circular retrieved prescribes XIRR. The site says "YTM, worked out as XIRR" and cites SEBI only for unadjusted due dates, Actual/Actual for interest, and the disclosure of clean and dirty prices and yield to maturity (owner, 2026-12-20).
- **Calibration against BSE's own yields (decision 0021).** BSE's `icdm01102026.csv` (trade date Thursday 1 October 2026) gives a weighted average price per 100 and BSE's weighted average yield (two decimals) for 423 ISINs. For the 60 whose NSDL cash flows the worker had fetched, `src/test/resources/fixtures/yield/calibration/calibrate_icdm.py` applies section 4.5's cash-flow, reason and accrual rules (51 computable; 9 refused with this design's reasons) and computes the XIRR of the price plus accrued interest under three settlement dates, the XIRR of the price taken as dirty, and the street yield; its README holds the inputs, every bond's result and this table. "Core" is the 46 bonds within 5 bp of BSE under at least one settlement rule.

  | Method | Core n | Mean abs error (bp) | Median (bp) | Within 1 bp | Within 5 bp | All 51: median (bp) | All 51: within 5 bp |
  |---|---|---|---|---|---|---|---|
  | XIRR, clean + accrued, settle T+0 (1 Oct) | 46 | 0.63 | 0.34 | 80% | 98% | 0.41 | 88% |
  | XIRR, clean + accrued, next weekday (2 Oct, a holiday) | 46 | 0.67 | 0.29 | 76% | 100% | 0.35 | 90% |
  | XIRR, clean + accrued, next business day (5 Oct) | 46 | 0.89 | 0.35 | 76% | 98% | 0.38 | 88% |
  | XIRR, price taken as dirty, T+0 | 46 | 38.03 | 16.27 | 20% | 33% | 16.37 | 31% |
  | Street yield at the coupon frequency, T+0 | 46 | 38.77 | 43.14 | 9% | 15% | 43.28 | 14% |

  So BSE's yield is an XIRR of the clean price plus accrued interest: errors are inside BSE's 0.5 bp rounding, while a dirty price or a frequency-compounded yield misses by 16 to 43 bp. The settlement rule is not identifiable from this day: T+0 and next weekday are each closer for about half the core bonds (23 : 21) and differ by a median of 0.05 bp (at most 2.7 bp); next business day is worse (15 : 31 against next weekday). The design keeps **next weekday** (owner answer 7), the only rule with every core bond within 5 bp, and records that the data does not discriminate it from T+0.
- **Face value convention (decision 0021).** `face_value_check.py` in the same directory shows that BSE's `FACE VALUE` is the outstanding face value: for the 27 traded bonds with a partial redemption before their first trade in the files it is the reduced value (₹400 on a ₹1,000 issue after three partials), stepping down as further partials fall due, and over all 4,782 traded bond-days the redemption total still due for the buyer ÷ the bhavcopy face value has a median of 1.000 (85% within 1%, 97.6% within 0.5 to 5). The face-value check therefore compares the kept redemptions with the summary's face value.
- **The schedule rules hold on real data.** Instalments labelled "Full Redemption" (`INE03K307215`, `INE1VXE07023`) match BSE within 0.5 bp; NSDL's final due date one day off the redemption date (three bonds) matches BSE, so the date check allows 14 days. Refused: a unit mismatch (`INE549K07IV3`) and three issue-total schedules (face value); a perpetual whose schedule redeems at a call date (`INE062A08314`, yield to call, out of scope); `INE148I07YM4`, `INE08XP07530` and `INE939X07275` (full redemption). Remaining outliers (5 of 51): a zero-coupon bond whose NSDL redemption omits the premium BSE's yield implies (`INE918K07QV3`, a wrong yield inside the range) and four unexplained at 26 to 66 bp. Limits: one trading day of `icdm` (the 13 Oct–18 Dec archives hold `fgroup` files, no `icdm`), and `icdm` reports a different trade population from the `fgroup` bhavcopy; its prices are taken to follow the same convention.

## 4. Design

### 4.1 Components and responsibilities

| Repository | Package / module | Responsibility | New or changed |
|---|---|---|---|
| DPS | `bondyield.domain` | Pure computation: settlement date, cash-flow builder (ex-interest, near-duplicates, schedule and face-value checks), accrued interest, XIRR and street-yield solvers on `BigDecimal`, the range rule, the record | new |
| DPS | `bondyield.application` | `RecordBondYields` (a bhavcopy's summaries), `RecomputeBondYields` (one bond's window, or all of one bond's summaries) and `RecomputeStoredYields` (the one-off run), behind ports; `ContainedCalculation` turns a defect in one bond's calculation into `CALCULATION_ERROR`; the `BondYieldInputs` and `BondYieldStore` ports | new |
| DPS | `bondyield.adapter.persistence`, `bondyield.adapter.config` | JDBC reads of inputs and the batch upsert into `security_yields`; wiring | new |
| DPS | `publication.application`, `publication.domain` | Ports `SummaryYieldRecorder` and `SecurityYieldRecomputer` and the `YieldCounts` record, called inside the two publication transactions | changed |
| DPS | `screener.domain`, `screener.adapter.persistence`, `screener.adapter.web` | `StoredCashFlow` carries the record date, `CashFlowScheduler.latestPerEvent` becomes public and `InterestSchedule.of` builds from a full date list (reused by `bondyield`); `YieldReason` and `YieldFigure` (shared by both packages); copy statement 1 reads the latest yield; `sort=ytm`; details read the full yield row; response fields | changed |
| DPS | `lambda` | `YieldRecomputeHandler`: the recompute entry point | new |
| DPS | `infra/application`, `.github/workflows`, `scripts` | Function `yield-recompute` (manual invocation only); `recompute-yields.yml` and `scripts/recompute_yields.sh` for the owner | new |
| DPS | `db/migration` | V15: table `security_yields`, grants, and the login role `processing_yield_recompute` | new |
| web | `src/domain`, `src/components`, `src/api` | YTM key figure and details rows, YTM column and sort, reason texts, info topic and glossary term; resync to read OpenAPI 1.8.0 | changed |

Dependency edges: `bondyield` → `publication.application` (implements its two ports), `bondyield` → `screener.domain` (`CashFlowScheduler.latestPerEvent`, `StoredCashFlow`, `PaymentKind`, `InterestSchedule`, `InterestFrequency`, `YieldReason`, `YieldFigure`, `VolumePeriod`), `bondyield` → `shared`. `publication` does not depend on `bondyield`, and `screener` does not depend on `bondyield` (it reads `security_yields` with its own SQL), so no feature cycle forms (U-ARCH-02; `screener` → `review` → `mapping` → `publication` already exists).

### 4.2 Data flow

```mermaid
flowchart TD
  subgraph Worker["Worker function (processing_worker)"]
    B["Bhavcopy job (trade-date:D)"] --> PB["PublishDailyMarketSummaries<br/>lock rows FOR UPDATE, ISIN order<br/>upsert summaries"]
    PB --> RY["RecordBondYields<br/>read inputs of the file's ISINs<br/>compute 3 figures per summary"]
    N["NSDL job (isin:X)"] --> PS["PublishSecurityDetails<br/>lock row FOR UPDATE<br/>append cash flows, apply scalars"]
    PS -->|"an input changed"| RC["RecomputeBondYields(X)<br/>BSE summaries in the 12-month window"]
    PS -->|"no input changed"| J2["finish job"]
  end
  subgraph Manual["yield-recompute function (manual, reserved 1, processing_yield_recompute)"]
    O["Owner: Actions, Recompute yields"] --> H["YieldRecomputeHandler<br/>{afterIsin}"]
    H --> RA["per ISIN: lock row, recompute every BSE summary, commit"]
    RA -->|"time budget reached"| H2["return nextIsin; script invokes again"]
  end
  RY --> T[("security_yields<br/>PK isin, trade_date, exchange_name")]
  RC --> T
  RA --> T
  RY -->|"same transaction"| C1["commit; then metric YieldComputation"]
  RY -->|"ArithmeticException in one figure"| NC["that figure: NOT_CONVERGED"]
  RY -->|"other exception in one bond's calculation"| CE["that bond: CALCULATION_ERROR, alarm"]
  RY -->|"database failure"| RB["rollback whole file; job retries (LLD 8.3)"]
  T --> L["Screener copy load, statement 1<br/>latest summary's xirr and reason"]
  T --> D["Bond details read<br/>full row for the last trade date"]
  L --> API["GET /v1/screener/bonds (ytm, sort=ytm)"]
  D --> API2["GET /v1/screener/bonds/{isin} (yieldToMaturity)"]
  API --> W["bond-screener-web: YTM column"]
  API2 --> W2["bond-screener-web: key figure, details rows"]
```

### 4.3 Interfaces and contracts

| Interface | Producer | Consumers | Version and compatibility |
|---|---|---|---|
| Read OpenAPI: `ScreenerBond.ytm` (`ScreenerYieldFigure`), `ScreenerBondDetail.yieldToMaturity` (`ScreenerBondYield`), `sort=ytm` | DPS | web | 1.7.0 → 1.8.0, additive: new required response properties and one new enum value of the `sort` request parameter. Written whole by the PR that serves it (D-4b), not before; D-4a adds read plumbing without changing a response; the web resyncs after D-4b (section 8) |
| `security_yields` table | DPS worker and recompute | DPS read function | new; V15 additive |
| Recompute invocation `{"recomputeYields": {"afterIsin": null}}` → `{"done", "nextIsin", "isins", "summaries", "outcomes"}` | `scripts/recompute_yields.sh` | `YieldRecomputeHandler` | internal Lambda invocation, never an HTTP route |
| Processing contracts, NSDL and BSE source files, CloudEvents | unchanged | — | no job pinned to an old version, so no rerun |

Wire shapes, with illustrative numbers (full schemas in LLD 20.7 and 20.12):

```json
"ytm": { "value": 0.076917402113, "percent": 7.69, "reason": null }
```

```json
"yieldToMaturity": {
  "status": "AVAILABLE", "reason": null,
  "priceDate": "2026-12-18", "priceAgeDays": 2, "settlementDate": "2026-12-21",
  "cleanPrice": 97990.00, "accruedInterest": 5719.75, "dirtyPrice": 103709.75,
  "vwapPrice": 97990.00, "streetYieldCompounding": "YEARLY",
  "xirr": { "value": 0.076917402113, "percent": 7.69, "reason": null },
  "streetYield": { "value": 0.077014311020, "percent": 7.70, "reason": null },
  "vwapYield": { "value": 0.076917402113, "percent": 7.69, "reason": null },
  "calculationVersion": 1, "computedAt": "2026-12-18T15:02:11.104Z"
}
```

`value` is the decimal yield exactly as stored (12 decimal places); `percent` is `value × 100` rounded half up to 2 decimals for display. Both are `null` exactly when `reason` is set. `reason` is one of `NO_PRICE`, `MATURED`, `NO_CASH_FLOWS`, `MISSING_FUTURE_AMOUNTS`, `INCONSISTENT_SCHEDULE`, `NOT_CONVERGED`, `OUT_OF_RANGE`, `CALCULATION_ERROR` (owner, 2026-12-20), `NOT_YET_COMPUTED`, and for the street yield only `IRREGULAR_SCHEDULE` (owner, 2026-12-20). Prices carry their stored scale: the close price as the bhavcopy gives it, accrued interest and VWAP price rounded to paise, the dirty price their exact sum; the web prints them as sent. `streetYieldCompounding` (`MONTHLY`, `QUARTERLY`, `HALF_YEARLY`, `YEARLY` or `null`) is how often the street yield compounds, not the payout frequency.

### 4.4 Data and state

- **V15** creates `securities_data.security_yields`, one row per BSE summary, primary key `(isin, trade_date, exchange_name)` with a foreign key to `security_daily_market_summaries` (`ON DELETE RESTRICT`, as every child table). It holds the calculation version, settlement date, price used, accrued interest, dirty price, VWAP price, the street yield's compounding, the three figures each with its reason, and `computed_at`. Grants: `processing_worker` `SELECT, INSERT, UPDATE`; `processing_reader` `SELECT`. V15 also creates the login role `processing_yield_recompute` (`SELECT` on securities, summaries and cash flows, `UPDATE (updated_at)` on securities for the row lock only, `SELECT, INSERT, UPDATE` on `security_yields`). A plain transactional `CREATE TABLE` (no concurrent index: the table is new and empty). Retention: none, like the summaries (LLD 21.1).
- **Writes.** Inside the bhavcopy transaction after the summaries' upsert, and inside the NSDL transaction after the appends; `INSERT … ON CONFLICT (isin, trade_date, exchange_name) DO UPDATE`. A summary's row is replaced, never deleted.
- **Locking invariant.** Every yield write happens while the writer holds the security row's `FOR UPDATE` lock, taken before any input is read. Bhavcopy and NSDL jobs for one ISIN, of different ordering groups, therefore serialise on that row: under PostgreSQL's default `READ COMMITTED`, statements after the lock see the other transaction's committed cash flows or summaries. Whichever commits second computes from both. The recompute run takes the same lock per ISIN. Bhavcopy jobs lock in ISIN order and the others lock one ISIN each, so no lock cycle can form.
- **Idempotency.** A record depends only on the summary's own row, the bond's stored NSDL inputs and the calculation version, never on other days or the clock (except `computed_at`). Reprocessing a file rewrites identical values (AC-3). An older file processed late writes only its own trade date.
- **Recompute window.** An NSDL publish recomputes the bond's BSE summaries with `trade_date` in the screener window `(anchor − 12 months, anchor]` (anchor: the latest BSE trade date). Older records keep their last values until the next manual recompute (tech debt).

### 4.5 Method (decision 0021; LLD 24.2–24.6)

1. **Settlement date** `S`: the next weekday after the trade date (Friday → Monday). Holidays are ignored (owner answer 7, kept after the calibration of section 3.1; tech debt).
2. **Payments.** NSDL's `SCHEDULE` entries, the last recorded per event type and due date (`CashFlowScheduler.latestPerEvent`), each with its kind, amount and record date; only totals are used, never the principal and interest split. **Moved payments are resolved first, over all payments**: payments of one kind fewer than 15 days apart (not a short final period) keep only the one recorded last, before settlement or record dates are looked at, so a stale entry is never kept, never the accrual start and never the next coupon. Then a resolved payment due after `S` is **kept** unless its `record_date` is on or before `S`: then it is ex-interest and belongs to the seller (AC-7). Each kept amount is a cash flow on its `due_date`, unadjusted (circular 2025/72).
3. **Reasons, in order.** `NO_PRICE` (no close price, or 0); `NO_CASH_FLOWS` (no `SCHEDULE` entry); `MATURED` (`redemption_date` on or before `S`, or every payment due after `S` is ex-interest); `INCONSISTENT_SCHEDULE` by dates and kinds (near-duplicates recorded together; no payment due after `S` while the bond has not matured; no full redemption among the kept payments (since calculation version 3, decision 0031, a kept partial redemption that brings the summary's face value to zero within ₹0.01 per kept partial redemption is the final one; [schedule-partial-as-final HLD](schedule-partial-as-final-hld.md)); a kept payment after the last one; that one 15 days or more from `redemption_date`, which also refuses perpetuals redeemed at a call date; no accrual start); `MISSING_FUTURE_AMOUNTS` (a kept payment without an amount), before any amount check; `INCONSISTENT_SCHEDULE` by amounts (a negative amount; kept redemptions outside 0.5 to 5 times the summary's face value, which BSE keeps at the outstanding face value (since calculation version 3, decision 0031, below half is `MISSING_FUTURE_AMOUNTS`, and a schedule proven to hold issue-level amounts is first scaled to one bond); with several full redemptions, any but the last at or above face value, or their total above 1.25 times it); then the solver: `NOT_CONVERGED` or `OUT_OF_RANGE`. Several full redemptions are allowed, because NSDL labels instalments so, but a stale one cannot double the principal.
4. **Accrued interest** `A = I × (S − L) ÷ (N − L)` in days, rounded to paise, with `N` the first kept coupon date (coupon dates are the due dates of resolved `INTEREST` payments whose amount is above 0 or not stored, LLD 24.3: a past coupon without an amount still counts as a coupon date for `L`, and a kept one without an amount ends as `MISSING_FUTURE_AMOUNTS`), `I` that payment's amount, and `L` the latest coupon date before `N` (a past one, or the ex-interest one, then `A` is negative, AC-7), or `allotment_date`. `A = 0` for a zero-coupon bond (no coupon date, past or future), a bond paid at maturity (its only coupon date is the last redemption), and when no kept payment is a coupon date. A redemption premium is a cash flow, never accrual.
5. **XIRR** (headline; the price `close + A` is superseded in part by decisions 0028 and 0029: on a `DIRTY` or `ACCRETED` basis the price is the close itself, and "paid at maturity" is the cumulative rule of 0029): solve `Σ CFᵢ · (1 + r)^(−dᵢ/365) = close + A`, `dᵢ` = days from `S` to the due date (Actual/365 Fixed, annual compounding).
6. **Street yield** (ISMA; `close + A` superseded in part as in step 5): solve `Σ CFᵢ · (1 + y/m)^(−tᵢ) = close + A`. Compounding: yearly for zero-coupon bonds and bonds paid at maturity (by anniversaries); otherwise 12, 4, 2 or 1 by the frequency of the coupon dates; `OTHER`: no street yield, reason `IRREGULAR_SCHEDULE`. Periods `tᵢ` by ActualActual ISMA, counted along the coupon dates from the period that contains `S` (ex-interest coupons included), with notional periods for a long or short first period and stubs, aligned with QuantLib's schedule-based ISMA on a schedule that starts at that period (LLD 24.5, 24.11). The compounding used is stored and sent.
7. **VWAP yield**: XIRR on `turnover ÷ traded_volume` (rounded to paise) `+ A`; `NO_PRICE` without both or with a volume of 0.
8. **Solver.** `BigDecimal` at 20 digits (own `exp` and `ln` at 25); one root at most, since every cash flow is 0 or more; a root beyond −99% to +1,000% is `OUT_OF_RANGE` without a value; Newton from a cash-weighted guess, kept inside the bracket, bisection otherwise; stop when the bracket is narrower than 1e-14 or both the residual is below 1e-12 of the dirty price and the Newton step is below 1e-12; at most 200 iterations (else `NOT_CONVERGED`). Discount factors are built incrementally (one multiplication per cash flow). Result rounded half-even to 12 decimal places.
9. **Range rule.** A converged figure outside −5% to 50% inclusive is stored with reason `OUT_OF_RANGE` and sent as `null`.
10. **Containment.** Any other exception in one bond's calculation stores `CALCULATION_ERROR` for that summary and raises the alarm; the publication goes on. A database failure still fails the job.

## 5. Alternatives considered

**Compute at read time (decision 0016's rule).** The copy load would solve about 10⁴ yields an hour per execution environment, inside the 10-second load budget and against the database credit model, and every details request would solve three more. It also gives no stored history and no single place to count outcomes. Rejected: storing at publication costs under 2 seconds once per file.

**Compute in a separate job after publication.** A nightly or event-driven job would decouple the bhavcopy's success from the yield code. It breaks AC-1 (same transaction) and AC-2, leaves a window where the page shows "not yet computed", and needs a new trigger. Rejected; instead a defect in one bond's calculation is contained to that bond (section 6.2).

**`double` arithmetic or a library (Apache Commons Math, QuantLib JNI).** Faster and less code, but breaks the exact-numbers invariant and U-ARCH-03, and adds a native or heavyweight dependency to a Lambda package. Rejected for the `BigDecimal` solver; QuantLib and `pyxirr` are used offline only, to generate golden values.

**A view or the screener copy computing from a cached cash-flow table.** Moves the same cost to reads. Rejected as above.

**Reuse the worker function for the recompute** (an extra event type on `ProcessingQueueHandler`). The worker's handler is typed for SQS events and its concurrency is set by the event source mapping; a direct invocation could run several recomputes at once. Rejected for a separate function with reserved concurrency 1 and a database role of its own with only the privileges the recompute needs.

**Estimate missing amounts from the coupon rate.** Rejected by the owner (answer 5).

## 6. Non-functional design

### 6.1 Observability

- **Metric** `YieldComputation` (Count), dimensions `Trigger` (`bhavcopy`, `nsdl`, `recompute`) and `Outcome` (`AVAILABLE` or the headline reason), and `Outcome` alone; `YieldComputationDuration` (Milliseconds), dimension `Trigger`. Recorded after commit, as every job metric (LLD 23.8, 24.8). Dimensions are bounded enums.
- **Logs:** INFO `Yields recorded` (jobId, attemptNumber, summaries, one count per outcome, durationMs), `Yields recomputed` (jobId, isin, summaries, outcome counts, durationMs), `Yield recompute batch` (isins, summaries, outcome counts, nextIsin, done, durationMs); WARN `Yield calculation failed`, `Yield recompute lock timeout`, `Yield recompute failed`. Never a price, amount, yield, turnover or exception message (LLD 24.9).
- **Alarm** (owner, 2026-12-20, superseding the requirement's "none"): `yield-calculation-errors`, any `YieldComputation` with `Outcome` = `CALCULATION_ERROR` in 5 minutes, to the existing alarm topic (LLD 24.9). The topic has no subscriber until `alert_email` is set, a production input still `pending` (tech debt of 2026-10-11). Setting it is the owner's reminder R-ALERT, which blocks nothing (owner, 2026-12-21): it takes effect at the next deploy, and the SNS email subscription must then be confirmed; until then the alarm shows only in the CloudWatch console. The alarm's description says the publication itself succeeded and points to the runbook in LLD 24.9 (meaning, where to look, recovery by fix PR, calculation-version bump when a rule changes, then the recompute). The `Yield calculation failed` WARN line, once per bond per transaction, names the ISIN, the failed summaries' count and the exception class. A rising `NOT_CONVERGED` or `INCONSISTENT_SCHEDULE` count is a data condition seen on the metric, without an alarm.
- **Tracing:** the existing `jobId` and `attemptNumber` logging context covers the in-job work; the recompute logs its own invocation's request ID.

### 6.2 Reliability

- The yield work is inside the existing transactions, so a crash rolls back summaries and yields together; a retry recomputes the same values (idempotent).
- A data condition never throws: each is a reason. A defect in one bond's calculation is contained: that summary stores `CALCULATION_ERROR`, the alarm fires, and the file or NSDL request still publishes (owner, 2026-12-20). Only the pure calculation is inside the containment, so a database failure still rolls back the whole transaction and the job retries.
- Bounded work: at most one record per accepted summary (about 450 a day, at most the file's rows); one bond's recompute is bounded by its window (at most about 250 summaries); the solver by 200 iterations.
- Recompute: one short transaction per ISIN (`REQUIRED` from a caller holding none, so it never waits for a second connection), ISIN-ascending cursor, stop starting new ISINs after 12 minutes of the 15-minute timeout; a 30-second `lock_timeout` ends the batch with the last committed `nextIsin`; rerun from the start or resume from `nextIsin`; reserved concurrency 1, so two runs never overlap.

### 6.3 Performance and capacity

- Processing: the yield step of a 450-bond file adds under 2 seconds, and one bond's NSDL recompute under 1 second (requirement; the gated budgets were raised to 3 seconds and 1.5 seconds on 2026-12-21, LLD 24.6). Mechanism: inputs read in two set-based statements per file (`isin = ANY(?)` on the cash-flow unique index and the securities key), one batch upsert, present values at 20 digits with incremental discount factors (one `ln`, one `exp` and one multiplication per cash flow per evaluation), and Newton from a cash-weighted guess (about 8 evaluations a figure). Budget: 2 ms of CPU per summary at the worker's share of a vCPU (1,024 MB against Lambda's one vCPU at 1,769 MB), so under 1 second a file and 0.5 seconds a bond (LLD 24.6). Proved by the load-tagged I-YLD-07 (450 bonds × 120 monthly cash flows, and 250 summaries of one bond), which reports thread CPU time scaled to that share, and checked in production at R-GATE on `YieldComputationDuration` from any real run (section 8).
- Reads: list p95 ≤ 300 ms and p99 ≤ 800 ms hold, since rows are served from memory and the sort is one more comparator; copy statement 1 gains one primary-key probe per security, kept inside the 10-second statement timeout and checked by I-SCR-15a with a yield row per summary in its seed. Details add one primary-key read inside their 5-second timeout.
- Cost: one table of about 450 rows a day (well under 1 MB a month); one Lambda function invoked by hand; no new always-on resource.

### 6.4 Security and data

- No new route, secret or IAM action beyond the new function's role: its logs, network interfaces and `rds-db:connect` as `processing_yield_recompute`, a login role V15 creates with only the privileges the recompute runs (LLD 23.5). The service's connection budget grows by one (about 26). The deploy role's existing Lambda invoke permission is used by the owner's workflow (implementation context spec, "OIDC deployment role").
- The invocation payload is validated: only `afterIsin` (null or a 12-character ISIN) is accepted; anything else fails the invocation.
- Data: public market data and derived figures; nothing personal; stored in the existing encrypted database.

### 6.5 Compatibility and rollout

- Read OpenAPI 1.8.0 adds properties and an enum value; the web's shape checks ignore unknown properties, so 1.8.0 deploys before the web resyncs.
- V15 is additive; the previous release ignores the table.
- Before the recompute run, a bond without a record sends `null` with `NOT_YET_COMPUTED`.
- Rollback: reverting a DPS release leaves the table unused; the web without 1.8.0 shows no yield.

## 7. Test strategy

| AC / failure mode | Unit | Integration | Other |
|---|---|---|---|
| AC-1 record in the publication transaction | U-YLD-09 | I-YLD-01, I-YLD-02 (rollback with the file and with the NSDL request) | — |
| A defect in one bond's calculation (owner: isolate, alarm) | U-YLD-09, U-YLD-10 | I-YLD-06 | `terraform test` I-ADM-07d (alarm) |
| AC-2 NSDL recompute | U-YLD-10 | I-YLD-03, I-YLD-04 (concurrent bhavcopy and NSDL for one ISIN) | — |
| AC-3 idempotent, late older file | U-YLD-09 | I-YLD-05 | — |
| AC-4 XIRR golden values | U-YLD-04, U-YLD-06 (real bonds) | — | golden file generated offline (QuantLib and `pyxirr`) |
| AC-5 street yield | U-YLD-05, U-YLD-06 | — | golden file generated offline (QuantLib, hand values where the LLD and QuantLib differ) |
| AC-6 reasons, never 0 | U-YLD-02, U-YLD-07 | I-SCR-19 | — |
| AC-7 ex-interest | U-YLD-02, U-YLD-03 | — | — |
| AC-8 API fields and sort | U-SCR-29, U-SCR-30, U-SCR-31 | I-SCR-19, I-READ-06 | web U-WEB-36 to U-WEB-39, I-WEB-22, I-WEB-23, C-WEB-01/02 |
| AC-9 recompute, lock timeout, failure on one ISIN | U-YLD-11, U-YLD-12 | I-YLD-06 | — |
| AC-10 metric and logs | U-YLD-13 | I-OPS-05 extended | — |
| Numerics, no float | U-YLD-01, U-YLD-08 (round trip), U-ARCH-03 | — | — |
| Performance | U-YLD-15 (evaluations, operations) | I-YLD-07 (`load`, CPU scaled to the worker), I-SCR-15a extended | R-GATE: `YieldComputationDuration` |
| Migration, roles, function | — | I-DB-01 extended, I-YLD-08 | `terraform test` I-ADM-07d |

Golden values (LLD 24.11; owner, 2026-12-20: Excel is not required, established libraries are): `src/test/resources/fixtures/yield/generate_golden.py` with pinned QuantLib-Python and `pyxirr` computes, for every fixture, the XIRR twice (QuantLib `CashFlows.yieldRate` with `Actual365Fixed`, `Compounded`, `Annual`, settlement and npv date `S`, settlement-date flows excluded; and `pyxirr.xirr`) and the street yield (QuantLib `ActualActual(ISMA, schedule)` with the schedule LLD 24.11 specifies). Where section 24.5's period rules and QuantLib differ by design, and for long first, short final, zero-coupon and off-cycle fixtures, a hand value from Python `decimal` at 40 digits is the reference, and the README lists each case. The `ln` and `exp` references are Python `decimal` too. Everything is checked in with the tool versions; tests only read it. Real-bond fixtures are snapshots of the public read API for bonds of the 13 Oct–18 Dec 2026 bhavcopies covering each category, plus four NSDL schedules from the calibration. BSE's `icdm` yields are compared offline only (section 3.1, `fixtures/yield/calibration/`), never as a test oracle.

## 8. Rollout and merge order

**Merge mode** (owner, 2026-12-21): every merge to `main` deploys, in both repositories (`deploy.yml`: build, migrate, promote, smoke in DPS; build, apply, upload, S-WEB-01 in web). Pull requests merge one at a time; the next merges only after the previous one's Deploy and Smoke runs have passed. The task graph and its waves are in the [plan](../plans/completed/bond-yield.md); the order below is the design's constraint on it.

1. **D-0** design (this document, LLD, decisions, test IDs, plans). Deploys nothing new.
2. **D-1a, D-1b, D-1c, D-1d** `bondyield.domain` (numerics and solver; cash flows and accrual; street yield; `YieldFigure` in `screener.domain`, the record and the calculator) with the golden fixtures. Unused by any path; deploy unchanged behaviour.
3. **D-2a** V15 (table, grants, the `processing_yield_recompute` role) and the persistence adapters. Its deploy runs V15 before promotion; the previous release ignores the table. **D-2b** the application layer, not yet called. **D-2c** activates the write path: both publication transactions call the ports, with the metric, logs and the `yield-calculation-errors` alarm; from its deploy every new bhavcopy and NSDL publish stores yields. No contract changes, so no deploy needs an idle queue.
4. **D-3a** the recompute use case and entry point; **D-3b** the `yield-recompute` function (no trigger), its IAM, `recompute-yields.yml`, `scripts/recompute_yields.sh` and AGENTS.md's workflow and script lists.
5. **R-RUN** (owner): Actions → "Recompute yields" → Run workflow on `main`, after D-3b's deploy. The script invokes the function until `done`. Agents never run it. Rerunnable at any time.
6. **D-4a** read plumbing, not exposed: copy statement 1 joins `security_yields`, the details statement, records, comparator and page positions for `ytm`; the parser still refuses `sort=ytm` and the responses are unchanged (1.7.0). **D-4b** exposes it: the parser accepts `sort=ytm`, rows carry `ytm`, details carry `yieldToMaturity`, and D-4b writes the whole read OpenAPI 1.8.0 (YAML and JSON twin), so the document never describes a property the deployed service does not send. The read side may merge any time after D-2a (the table exists); until D-2c and R-RUN, its fields are `null` with `NOT_YET_COMPUTED`.
7. **R-ALERT** (owner, a reminder that blocks nothing; owner, 2026-12-21): set the production input `alert_email`. It takes effect at the next deploy, and the SNS email subscription must then be confirmed from the email it sends; until then `yield-calculation-errors` shows only in the CloudWatch console.
8. **R-GATE** (owner): D-4b deployed and smoke green, R-RUN `done`, a live `GET https://bonds.kagent.app/v1/screener/bonds/{isin}` shows `yieldToMaturity`, no `yield-calculation-errors` alarm since D-2c, and `YieldComputationDuration` from any real run since D-2c within budget: the recompute (`Trigger=recompute`) or an NSDL publish (`nsdl`, under 1.5 seconds), and a bhavcopy (`bhavcopy`, under 3 seconds) if one has arrived (owner, 2026-12-21: any real run counts; the daily BSE schedule is still off).
9. **W-0** web design docs. **W-1** (after R-GATE) resyncs to 1.8.0 (sync script, regenerated types, fixtures, view types) and deletes `scripts/no_yield_labels.test.mjs` with its AGENTS.md map line and the U-WEB-12 change: the guard scans `src/` recursively, generated types included, so with 1.8.0's types it would fail W-1's own CI. **W-2a** adds the yield texts, key figure, details rows, info topic and glossary term with their tests (U-WEB-36 to U-WEB-38, U-WEB-15, U-WEB-16, I-WEB-22); **W-2b** the YTM column, `sort=ytm` with its header, select labels and URL codec, and the card label (U-WEB-13, U-WEB-09, U-WEB-39, I-WEB-23).
10. **D-5** close the plan.

`bond-page-data` holds its read-API changes (1.9.0) until W-1 has merged, so W-1's resync picks up only this feature's checked properties (owner, 2026-12-21). Its V16 merges only after D-2a (V15) has merged and deployed, because Flyway's default treats a pending V15 below an applied V16 as out of order and stops the deploy at its migration step (section 9).

Flags: none. **"Callable on D"** is not in this feature. `bond-page-data` (owner, 2026-12-20) serves NSDL's call and put options on the bond details response as `redemption.callOption` and `redemption.putOption` (`firstDate` only when NSDL's text holds one unambiguous date, and `firstDatePassed`, among others), with no stored date columns. Its web task W-2 owns the flag, shown under this feature's YTM key figure: "callable on D", or "callable (see terms)" without a date. It ships second (DPS decisions 0022 onwards, read OpenAPI 1.9.0, web decision 0018); `security_yields` needs no change and the yield stays to maturity.

Rollback: revert the DPS PR (the table stays, unused); revert web W-2a or W-2b (no figure shown).

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| A programming error in the yield code | Contained per bond as `CALCULATION_ERROR` with an alarm (owner, 2026-12-20), so publications go on; data conditions are reasons; replay of every 13 Oct–18 Dec bhavcopy in I-YLD-05's fixture set; property tests over generated schedules |
| NSDL redemption amounts in another unit than the bhavcopy price (`INE549K07IV3`: ₹10,000 against a ₹1,000 face value), or issue totals instead of per-bond amounts (3 of 60 in the calibration) | The face-value check (kept redemptions within 0.5 to 5 times the summary's outstanding face value; measured on 4,782 bond-days) gives `INCONSISTENT_SCHEDULE`; a smaller mismatch lands on the range rule |
| A stale full redemption doubles the principal while staying inside the band | With several full redemptions, any but the last at or above face value, or a total above 1.25 times it, is `INCONSISTENT_SCHEDULE` |
| A zero-coupon bond whose NSDL redemption amount omits a premium gets a wrong yield inside the range (calibration: 0.17% against BSE's 10%) | Not detectable from the stored fields; recorded as tech debt; U-YLD-06 includes the bond so the behaviour is explicit; the owner can compare with BSE's `icdm` |
| Settlement ignores holidays | Owner answer 7; tech debt; the accrued difference is one or two days' interest |
| Stale moved payments (append-only cash flows) | Resolved over all payments before settlement is looked at: a near-duplicate under 15 days keeps the later-recorded entry, even across the settlement or record date; farther moves are not detectable (tech debt) |
| Missing record dates | A payment without `record_date` is treated as cum-interest (buyer's), the more common case; recorded in LLD 24.3 |
| Number clashes with parallel work | Agreed by the coordinator on 2026-12-20: the PSU quick fix (PR #131) takes DPS decision 0019; this feature takes DPS decisions 0020 and 0021, V15, read OpenAPI 1.8.0, web decision 0017, DPS LLD section 24, the test-ID prefixes `U-YLD` and `I-YLD`, U-SCR-29 to U-SCR-31, I-SCR-19, I-ADM-07d, and web U-WEB-36 to U-WEB-39 and I-WEB-22 to I-WEB-23; `bond-page-data` takes DPS 0022 onwards, V16, 1.9.0, web 0018, LLD section 25 and the IDs after these, and ships second. Its V16 merges only after D-2a (V15) has merged and deployed: Flyway's default refuses a pending V15 below an applied V16 as out of order, which would stop the deploy at its migration step. No other merge of `bond-page-data` waits on this feature except its read-API change (after W-1, section 8) |
| Golden values share a convention error with the implementation | Two independent XIRR oracles (QuantLib and `pyxirr`), QuantLib's ISMA for the street yield with hand values where conventions differ, plus BSE's `icdm` calibration |
| The cost budget does not hold on Lambda | Incremental discount factors, 20-digit arithmetic and a warm start (LLD 24.6); I-YLD-07 scales CPU to the worker's vCPU share; R-GATE checks the production duration from any real run |

Open questions: none. Answered by the owner on 2026-12-20:

- Clean prices: proceed on clean, accrued interest added (supported by the calibration of section 3.1). Superseded in part on 2026-12-22 by decisions 0028 and 0029 (price basis per bond).
- Settlement: calibrate on `icdm`, then fix; the calibration cannot tell T+0 from next weekday, so next weekday (owner answer 7) stays (section 3.1, decision 0021).
- XIRR: kept as the headline, with no claim that SEBI prescribes it; the site says "YTM, worked out as XIRR".
- `IRREGULAR_SCHEDULE`: added, for the street yield only.
