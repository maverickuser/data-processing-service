# Yield price basis — high-level design

Status: accepted (G2 approved 2026-12-22, G3 approved 2026-12-22; revised after design review rounds 1 to 4) · Requirement: [requirement.md](../plans/active/yield-price-basis/requirement.md) (G1 approved 2026-12-22) · Plan: [yield-price-basis.md](../plans/active/yield-price-basis.md)

This document is authoritative for the cross-repository design of the feature. Each repository's LLD is authoritative for its internals: this repository's [LLD section 26](structured-file-processing-lld.md#26-price-basis-and-bse-reported-trades) and the sections it changes (2.1, 5.1, 17, 20.3, 20.12, 22.1, 23.5, 23.8, 24 and 25.2), the [data-fetch-service LLD](https://github.com/maverickuser/data-fetch-service/blob/main/docs/specs/data-puller-service-lld.md) sections 1, 5, 6, 11 and 16, and the [bond-screener-web LLD](https://github.com/maverickuser/bond-screener-web/blob/main/docs/specs/bond-screener-web-lld.md) sections 3.1, 4.2 and 5. Decisions: this repository's [0027](../decisions/0027-bse-reported-trades-dataset.md), [0028](../decisions/0028-bond-price-basis.md) and [0029](../decisions/0029-yield-calculation-version-2.md), and the amendment of [0026](../decisions/0026-reprocess-stored-source-files.md)'s selection; data-fetch-service's 0006; bond-screener-web's 0019.

Data-processing-service is the lead repository: it owns the dataset, the decision, the calculation, the storage and the read API. The fetch service only delivers one more file; the webapp only renders two more fields.

## 1. Problem and goals

Every stored yield (XIRR, street yield and VWAP yield; decision 0021) takes BSE's `fgroup` close as clean and adds accrued interest. Most closes are clean, but about one in ten, mostly retail NCDs, already include accrued interest, so interest is counted twice; and a cumulative bond with a stale past interest entry in NSDL accrues years of interest on top of a price that already holds them.

- G-1 (AC-1): the fetch service delivers the `icdm` member of the daily archive; this service ingests it as its own dataset.
- G-2 (AC-2): each bond has one decided basis (`CLEAN`, `DIRTY`, `ACCRETED`) and source (`SOURCE`, `INFERRED`, `DEFAULT`), decided deterministically from stored inputs, in the order reported prices, price path, default.
- G-3 (AC-3, AC-5): every yield record stores the basis and source it used and solves all three figures on that basis, with dirty = clean + accrued.
- G-4 (AC-4): a cumulative bond accrues nothing, whatever stale past interest NSDL lists.
- G-5 (AC-6, AC-7): a changed decision recomputes every stored record of the bond; calculation version 2; after the owner's recompute no record keeps version 1.
- G-6 (AC-8): the version 2 yields are validated against BSE's yields before the thresholds are frozen (before D-2b merges, and so before the recompute), on a population that does not depend on the decision under test.
- G-7 (AC-9, AC-10): the read API sends the basis (1.10.0); the bond page shows one short line for a non-clean basis; the browser does no arithmetic.

## 2. Non-goals

- Estimated schedules from NSDL's published Excel; the NSDL data reasons `NO_CASH_FLOWS`, `INCONSISTENT_SCHEDULE` and `MISSING_FUTURE_AMOUNTS`.
- Part-repayment bonds trading far below face value (about 18 of the 64 `OUT_OF_RANGE` bonds): a separate data-quality item ([tech debt](../plans/tech-debt.md)).
- "You pay" (stays at the close price, decision 0016).
- Reported trades as a source of prices, volumes or new securities: `icdm` is evidence for the basis only and never creates a security.
- Reprocessing reported-trades jobs with the reprocess command of decision 0026.
- The `wdm` member; a holiday calendar; a basis for exchanges other than BSE.

## 3. Context

- Fetch: `daily-bhavcopy` downloads `DEBTBHAVCOPY{ddMMyyyy}.zip` at 20:00 IST on weekdays, extracts only `fgroup{ddMMyyyy}.csv` and stores the whole archive under `runs/{run}/downloads/` (fetch LLD sections 5 and 7; `internal/acquisition/fetch.go`). The manifest must hold exactly one file named `{exchange}_fgroup{date}.csv` (`internal/pull/manifest.go`). A `400` from this service is terminal for a delivery. Artifacts expire after 30 days. Releases are the owner's manual `release.yml`.
- This service: the bhavcopy publication writes the summaries and, in the same transaction under the bonds' row locks, one yield record per BSE summary (LLD 24.7). Cash flows, accrual and the "paid at maturity" rule are LLD 24.3 and 24.4; the three figures 24.5; calculation version 1; the owner's resumable "Recompute yields" 24.8. Jobs of one trade date share the ordering group `trade-date:{date}` (LLD 23.3); `bond-page-data`'s reprocess command (LLD 25, decision 0026, on `main` as design) walks those groups.
- Evidence (2026-12-22, the archives of 21 September and 1 October 2026, which hold all three members): 89 ISINs are in both `fgroup` and `icdm` each day; the gap between close and BSE's clean price is about −0.5 per ₹100 at the median; `INE532F07GZ4` +6.70, `INE733E07JI1` +6.39, `INE787H07420` +4.20 sit one accrued amount above. `icdm` ends with blank lines and a one-cell `NOTE:-` record. The 46 archives the fetch service re-downloaded on 2026-12-20 (13 October to 18 December) are stored whole, 25.5–33.4 KB each, the size range of the 21 September archive that holds all three members, so they very likely hold `icdm` too; the calibration README's "fgroup only" describes the extracted files. R-DATA (section 8) checks it read-only.
- Web: `yield.ts` builds the YTM key figure and the `ytm` explanation from `yieldToMaturity` (web LLD 3.1, 4.2); `api/shape.ts` requires every property of the view types and ignores others.

## 4. Design

### 4.1 Components and responsibilities

| Repository | Package or module | Responsibility | New or changed |
|---|---|---|---|
| data-fetch-service | `config/events.yaml` | Event `daily-icdm`: the same archive URL, member `icdm{ddMMyyyy}.csv`, file `{exchangeName}_icdm{ddMMyyyy}.csv`, dataset `urn:bond-platform:dataset:bse-icdm-trades`, schedule 20:05 IST weekdays | New |
| data-fetch-service | `internal/config`, `internal/pull`, `internal/delivery`, `internal/api/openapi.yaml`, `infra/service/schedules.tf`, `internal/smoke` | Accept the event's dataset URN, its one-file manifest and BSE inputs, the submission profile, the client API enum (1.1.0), two schedules, the smoke's schedule check | Changed |
| data-processing-service | `admission.domain.InputRules`; `admission.application.ReadmitStoredJobs` | Admit the new dataset with the bhavcopy's inputs, subject and ordering group; the reprocess selection reads only the selected dataset's jobs (LLD 25.2 amended) | Changed |
| data-processing-service | `contracts/bse-icdm-csv-v1.yaml`, `bse-icdm-mapping-v1.yaml`; `contract.domain` (`slashDateToDash`, footer rule `bseNote`) | Stage 1 and 2 of the new dataset (LLD 26.3, 5.1) | New |
| data-processing-service | `pipeline.application.ReportedTradesHandler`, `publication.application.PublishReportedTrades`, `ReportedTradeRepository`, `PriceBasisReviewer`; `review.domain.JobCounts` | Job handling, the publication transaction, the job's counts (LLD 26.1, 20.3) | New and changed |
| data-processing-service | `bondyield.domain` (`AccrualTimeline`, `PriceBasisDecider`, `PriceBasisDecision`, `BasisEvidenceDay`, `BondYieldCalculator` v2, `YieldCashFlows`) | The decision (LLD 26.4), the basis in the calculation and the cumulative rule (LLD 24.3, 24.4) | New and changed |
| data-processing-service | `bondyield.application` (`ReviewPriceBases`, `ReviewReportedTradeBases`, `RecordBondYields`, `RecomputeBondYields`), `bondyield.adapter.persistence` | Review under the row locks in every write path; history read; decisions store (LLD 26.6) | New and changed |
| data-processing-service | `screener` (`PriceBasis`, `PriceBasisSource`, details read and response) | `yieldToMaturity.priceBasis` and `priceBasisSource`, read OpenAPI 1.10.0 (LLD 26.7) | Changed |
| data-processing-service | `db/migration/V17` | Two tables, two columns, grants (LLD 26.2) | New |
| bond-screener-web | `src/domain/yield.ts`, `BondPage.tsx`, `api/shape.ts`, the OpenAPI copy and generated types | The basis line under the YTM key figure; the `ytm` explanation for every basis; resync to 1.10.0 | Changed |

### 4.2 Data flow

```mermaid
flowchart TD
  SCH1["EventBridge 20:00 IST<br/>daily-bhavcopy"] --> F1["fetch: download DEBTBHAVCOPY zip<br/>extract fgroup"]
  SCH2["EventBridge 20:05 IST<br/>daily-icdm"] --> F2["fetch: download the same zip<br/>extract icdm"]
  F1 -->|"manifest bse-debt-trades"| ADM["DPS admission<br/>group trade-date:{d}"]
  F2 -->|"manifest bse-icdm-trades"| ADM
  F2 -.->|"member missing: run fails,<br/>nothing submitted"| X1["no icdm for d"]
  ADM --> Q["FIFO queue<br/>one job at a time per trade date"]
  Q --> J1["bhavcopy job: lock traded ISINs,<br/>upsert summaries"]
  Q --> J2["icdm job: footer skipped, lock tracked ISINs,<br/>upsert reported trades"]
  J2 -.->|"malformed file or DB failure: job fails,<br/>trades and decisions roll back"| X2["bhavcopy unaffected"]
  J1 --> R["ReviewPriceBases: one history read,<br/>decide each bond from building days (26.4)"]
  J2 --> R
  N["NSDL publish / Recompute yields"] --> R
  R -->|"NEW"| S1["store decision"]
  R -->|"SOURCE_CHANGED"| S2["store, relabel records"]
  R -->|"BASIS_CHANGED"| S3["store, recompute every<br/>stored BSE summary of the bond"]
  S1 --> Y["compute records on the decision<br/>(v2, dirty = clean + accrued)"]
  S2 --> Y
  S3 --> Y
  Y --> C["commit; then metrics<br/>YieldPriceBasis, YieldComputation"]
  C --> API["read API 1.10.0<br/>yieldToMaturity.priceBasis, priceBasisSource"]
  API --> WEB["bond page: YTM, one basis line"]
```

Failure paths: a missing `icdm` member fails only the fetch run; a malformed `icdm` file fails only its job; either way the day's bonds are decided from the other evidence. A database failure in any step fails that job's transaction as today (summaries or reported trades, decisions and yields roll back together) and the job retries. A calculation defect is contained per summary (`CALCULATION_ERROR`, alarm), as today.

### 4.3 The decision in one paragraph

Per bond, over the 12 months to its own latest BSE trade, using only days whose cash flows build (LLD 26.4): no accrual question or no building day gives `CLEAN`/`DEFAULT`; a cumulative bond is `ACCRETED`/`INFERRED`; otherwise days with a reported clean price vote clean or dirty by where the close sits between that price and that price plus accrued interest, and at least two votes with a 2 : 1 majority decide (`SOURCE`); failing that, a fit of the close on accrued interest with a time trend, over at least 8 non-single-lot days crossing a coupon boundary, decides only when its slope's two-standard-error interval lies inside the dirty or the clean band and no vote opposes it (`INFERRED`); otherwise `CLEAN`/`DEFAULT`. On the 46 stored days, of 808 bonds, the cumulative step decided 149 and that fit 2, and the fit changed no decision back, where the first design's fit decided 15 and changed 21 decisions; inference is a narrow fallback and reported prices are the main evidence.

### 4.4 Interfaces and contracts

| Interface | Producer → consumers | Version and compatibility |
|---|---|---|
| Fetch event `daily-icdm` and its manifest (`dataschema` `urn:bond-platform:dataset:bse-icdm-trades`, one CSV `BSE_icdm{ddMMyyyy}.csv`, BSE inputs, subject `exchange/BSE/trade-date/{date}`) | fetch → DPS | New event and URN; `daily-bhavcopy` and its manifest are unchanged (fetch decision 0006) |
| Submission OpenAPI (`POST /v1/event-ingestions`) | DPS → fetch (copy) | 1.0.0 → 1.1.0, additive: one event type, one URN, its `if`/`then` (LLD 26.3) |
| Fetch client OpenAPI (`internal/api/openapi.yaml`) | fetch → owner's scripts | 1.0.0 → 1.1.0, additive: `daily-icdm` in the event enum |
| Contracts `bse-icdm-csv-v1` (with `file.footer: bseNote`), `bse-icdm-mapping-v1` | DPS | New (LLD 26.3) |
| Job status `counts` of the new dataset | DPS → public | The existing `CsvCounts` shape; read schema unchanged (LLD 20.3) |
| Read OpenAPI `ScreenerBondYield` | DPS → web (copy) | 1.9.0 (`bond-page-data`) → 1.10.0, additive: `priceBasis`, `priceBasisSource` (required, nullable), enums `ScreenerPriceBasis`, `ScreenerPriceBasisSource`; `cleanPrice` described as the stored clean price (LLD 26.7) |
| Reprocess command input `dataset` | owner → DPS | Unchanged values; `BSE` now names only the bhavcopy dataset (LLD 25.2) |
| Metric `YieldPriceBasis`; `Trigger=icdm` on `YieldComputation` | DPS → CloudWatch | New bounded dimensions (LLD 26.8) |

### 4.5 Data and state

- V17 (after `bond-page-data`'s V16): `security_reported_trade_summaries` (key `(isin, trade_date, exchange_name)`, foreign key to the security, about 100–200 rows a trade day), `security_price_bases` (one row per bond with a BSE summary, a few thousand, with its evidence: vote counts, points, slope and its standard error), and nullable `price_basis`, `price_basis_source` on `security_yields` with a pair check that does not involve `calculation_version`; grants to `processing_worker` and `processing_yield_recompute` only. Kept like every business table. No index beyond the keys.
- Canonical `icdm` output goes to the service's canonical bucket like every CSV (LLD 17.5), all rows, tracked or not.
- Fetch: one more run, archive and extracted file a weekday under the existing 30-day lifecycle.

## 5. Alternatives considered

**One fetch event with two jobs (the `fgroup` and `icdm` members in one manifest).** The fetch service never hands off a partial event, so a missing `icdm` member would stop the bhavcopy; the bhavcopy contract would need two CSVs (LLD 19 refuses more than one) and a new version; and the two files would share one transaction, so an `icdm` error would roll back the day's prices. A separate event downloads a 30 KB archive twice a day and keeps the bhavcopy exactly as it is.

**A column on `securities` for the decision.** It would widen a table that holds source facts (`bond-page-data` adds 27 columns), need `UPDATE` grants on it for the recompute role, and leave nowhere for the evidence. A table of its own keeps the decision, its evidence and its grants apart.

**Global window anchored on the latest trade date.** It is the screener's window, but it moves every day for every bond, so a bond not traded for a while would change its decision without any write reviewing it. Anchoring on the bond's own latest trade changes a decision only when the bond's own inputs change, and every such change already holds the bond's lock.

**On a basis change, recompute only the 12-month window, or recompute asynchronously.** A window anchored on the latest trade date depends on which job ran last, so the same inputs could leave different records (against AC-6 and order independence); and a window leaves older records on the old basis. An asynchronous job (an outbox job, or a schedule on `yield-recompute`) keeps the bhavcopy's cost flat but leaves records on two bases between the change and the job. Basis changes are rare and stored history is under a year, so the change recomputes every stored summary of the bond in its own transaction (tech debt tracks the growth).

**The first design's inference** (one fit of the close on accrued interest, a branch without a coupon boundary, a trimmed fit). On the 46 stored days it decided 15 bonds and changed 21 decisions, 8 bonds two or more times (`INE229U07186`, `INE964R07192`): it read market moves and single-trade noise as accrual. The adopted fit adds a time trend, requires a boundary, requires the whole two-standard-error interval inside a band and defers to any opposing vote; it decided 2 (149 others are cumulative, decided by step 2) and changed none back.

**No inference at all.** Simpler, and nearly equivalent on today's data; kept as a fallback because over 12 months more bonds cross a boundary with enough points, and the validation's holdout (LLD 26.10) measures it before the thresholds are frozen. If the holdout shows it wrong, step 4 is removed before D-2b at no version cost.

**Store reported trades without the foreign key** (so a bond new on the day keeps its same-day reported price when `icdm` runs first). It would store rows of hundreds of ISINs the service does not track and break the table's mirror of the daily summaries; the loss is one vote on one day, recoverable by a forced rerun (LLD 26.1).

**A range-based evidence step** (decide `DIRTY` when the clean-basis yield is out of range and the dirty-basis one is in range). It would decide `INE027E07AL1` (AC-5), but it is a requirement change and can call a bad price dirty; it is offered to the owner as plan question Q3, not adopted. **Adopted on 2026-12-24** (owner, R-VALIDATE, option Q3 (B), decision 0030): step 5 of LLD 26.4, after the reported prices and the price-path fit, blocked by any clean vote; on every stored day it decides 19 bonds `DIRTY`/`INFERRED`, `INE027E07AL1` among them.

**The owner's cumulative rule read literally** (future interest only at maturity means cumulative). A regular coupon bond in its final period also has its only future interest at maturity; reading it as cumulative drops its accrued interest and roughly doubles its yield in its last year. The design adds the final-period test of decision 0029 (plan Q2).

## 6. Non-functional design

### 6.1 Observability

- Logs: `Yields recorded`, `Yields recomputed`, `Yield recompute batch` gain counts per basis, per source and per change; new `Reported trades published` (rows, untracked, footer records, counts) and `Price basis changed` (`isin`, `from`, `to`, `source`); no price, reported price, yield, accrued amount or slope is logged (LLD 26.8, 24.9).
- Metrics: `YieldPriceBasis` (Count; `Trigger`, `Basis`, `Source`; `Change` alone), bounded enums only; `YieldComputation` and `YieldComputationDuration` gain `Trigger=icdm`; `JobOutcome` and `RunDuration` gain the dataset (LLD 26.8, 23.8). Fetch: its existing run and delivery metrics cover the new event (fetch LLD 16).
- Tracing: the job's `jobId` and `attemptNumber` logging context covers the new job; the fetch run ID is the idempotency key, as for every dataset.
- Alarms: none new (requirement). A failed `icdm` job raises the existing `JobOutcome{Outcome=FAILED}` alarm; a calculation defect the existing `yield-calculation-errors` alarm.
- Runbook: "A bond's basis looks wrong" (LLD 26.8); recompute runbook unchanged (LLD 24.8); fetch runbook gains "Backfill past days of a dataset" for `daily-icdm`.

### 6.2 Reliability

- Determinism: the decision reads only the bond's stored summaries, reported prices and schedule (LLD 26.4); the records follow from it (LLD 24.7); U-YLD-22 and I-YLD-11 prove order independence, with one stated exception (a bond new that day, LLD 26.1).
- Stability: the inference is built to resist market moves and single-trade noise (two-standard-error interval, boundary, trend, agreement with votes); on the stored days it changed no decision back, and U-YLD-21 replays the two bonds that changed back and forth under the first design.
- Idempotency: the new dataset uses the existing admission idempotency and upserts on its key; reprocessing gives `UNCHANGED` decisions and identical records (I-YLD-12).
- Partial failure: separate jobs per member; a missing `icdm` falls back to the other evidence without failing any job (LLD 26.1); a database failure rolls reported trades and decisions back together (I-CSV-11, failure injection).
- Ordering and locks: one ordering group per trade date; ISIN-ordered locks for both file jobs; no lock cycle (LLD 26.6, 24.7). The reprocess command ignores the other dataset of a group (LLD 25.2).
- Timeouts and retries: unchanged (worker 15 minutes, the queue's three attempts; fetch source retries and delivery budget).

### 6.3 Performance and capacity

- Targets (I-YLD-07, median of three warm passes): 4 s for a 450-bond file (raised from 3 s on 2026-12-23, LLD 24.6 and 26.6) and 1.5 s for one bond's 250 summaries. From task D-2a, I-YLD-07 includes the history read of 450 bonds × 250 days and the decisions; the plan records the measurement before D-2b wires them into any write. D-2a3 measured 9,250 ms with per-day decisions (about 1.6 to 1.7 s without them); the decider now computes the build check once per run of days with one build key (LLD 26.4). If that alone misses 3 s, the file gate becomes 4 s, decided before D-2a3 merges; above 4 s, D-2a3 stops for the owner. The 120-day fit cap is an unapplied fallback needing its own owner acceptance (LLD 26.6).
- A basis change recomputes every stored BSE summary of the bond: at most about 250 today (stored history began less than a year ago), the case I-YLD-07 gates; I-YLD-07 prints the cost of one change. Growth beyond a year is tech debt.
- Reported-trades job: about 450 rows, about 100–200 tracked, review of about 89 bonds with summaries; no gate of its own, its time is in `RunDuration`.
- Cost: one more fetch run and two S3 objects (about 80 KB) a weekday, one more worker job a weekday, about 200 rows a day in RDS. Negligible.

### 6.4 Security and data

- Public market data only; no personal data. The worker reads the new file from the fetch artifact bucket with its existing read grant on `runs/` (LLD 19); no new IAM statement in either repository (the fetch schedule uses the existing scheduler role, which may send to the ingress queue).
- Least privilege in the database: the new tables are granted to the worker and the recompute role only, for the statements their code runs; the reader role reads eight of the ten `securities_data` tables, not the two new ones (LLD 26.2, 23.5).
- Validation at the trust boundary: the contract's header, type, rule and footer checks; the 10 MB limit; admission's input and subject checks.
- The offline validation reads downloaded archives as untrusted data: the extraction script runs with `python3 -I` and takes the archive folders as arguments (LLD 26.10).

### 6.5 Compatibility and rollout

- Contracts additive or new: submission OpenAPI 1.1.0, read OpenAPI 1.10.0, new URN and contracts. The bhavcopy and NSDL contracts are untouched, so no queued job is pinned to a changed contract.
- Migration V17 additive; its pair check lets the previous release's version 1 upsert run against version 2 rows, so a rollback works (LLD 26.2, I-DB-09).
- Order: provider before consumer (section 8). D-2a deploys the version 2 cumulative rule before the validation: its records use `CLEAN`/`DEFAULT` (the old price convention with the corrected cumulative rule), and they stay live if R-VALIDATE ends in "stop". No feature flag: each merge is safe to deploy on its own. V17 merges under the owner-confirmed condition of V16 (section 8, step 2). Between D-2a and R-RECOMPUTE new records are version 2 on `CLEAN`/`DEFAULT` (the version 1 price convention with the version 2 cumulative rule); they are made right by R-RECOMPUTE after D-2b, which must follow closely.
- Configuration: thresholds are constants (LLD 26.9), free to change until D-2b stores the first decision; the fetch schedule is configuration; no `pending` production value is introduced except the earliest stored BSE trade date the owner reads for the backfill.

### 6.6 Quality gates

Unit coverage above 95% in each repository; ArchUnit (no new dependency edge but `bondyield` → `publication.application.PriceBasisReviewer` and → `screener.domain` enums, both of existing kinds) and the fetch `allowedImports` table (no new import); `make check-docs` and `make check-contracts` (six contracts, both OpenAPI documents) in DPS; the fetch service's contract and workflow checks (its AGENTS.md); the webapp's `make check-contracts` with `DPS_DIR` as PR evidence.

## 7. Test strategy

| Acceptance criterion or failure mode | Unit | Integration | Contract | Load | Release |
|---|---|---|---|---|---|
| AC-1 icdm delivered and ingested (footer, counts) | U-CSV-15, U-CON-07, U-ADM-10; fetch config, manifest, submission tests | I-CSV-11, I-ADM-09, I-DB-09; fetch criterion 14 | submission OpenAPI 1.1.0 in both repos | | the first `daily-icdm` run after the fetch release (R-FETCH) |
| AC-2 decision order and thresholds | U-YLD-20, U-YLD-21, U-YLD-22 | I-YLD-09 | | | |
| AC-3 basis on every record, all three yields | U-YLD-19 | I-YLD-09 | | | |
| AC-4 cumulative rule, `INE039A09OG1` | U-YLD-17, U-YLD-06 | | | | |
| AC-5 `INE027E07AL1` | U-YLD-19, U-YLD-06 | | | | |
| AC-6 recompute on change, rerun identical | U-YLD-23, U-YLD-24 | I-YLD-10, I-YLD-11, I-YLD-12 | | | |
| AC-7 version 2, recompute | U-YLD-19 | I-YLD-13 | | | R-RECOMPUTE answer |
| AC-8 validation | U-YLD-26 (offline inputs, outside CI; population (c), basis agreement, holdout, votes, population (a), range step) | | | | R-VALIDATE (owner, 10 bonds), before D-2b |
| AC-9 API | U-SCR-41 | I-READ-13 | read OpenAPI 1.10.0 | | R-GATE |
| AC-10 web | web U-WEB-47, U-WEB-48 | web I-WEB-27 | web C-WEB-01, C-WEB-02 | | web S-WEB-01 |
| Missing, malformed or footer-ended icdm; database failure | U-CSV-15 | I-CSV-11, I-YLD-12 | | | |
| Out-of-order jobs, concurrent dates, new bond | U-YLD-22 | I-YLD-11 | | | |
| Latest days not building (`MATURED`) | U-YLD-22 | | | | |
| Inference stability | U-YLD-21 | | | | |
| Reprocess with two datasets in a group | U-ADM-07 (extended) | I-ADM-08 (extended) | | | |
| Rollback: version 1 upsert over version 2 row | | I-DB-09 | | | |
| Write-path cost | U-YLD-15 | | | I-YLD-07 (from D-2a) | |
| Logs and metrics | U-YLD-25 | | | | |

New ID ranges: data-processing-service U-YLD-17 to U-YLD-26, U-CSV-15, U-CON-07, U-ADM-10, U-SCR-41, I-YLD-09 to I-YLD-13, I-CSV-11, I-ADM-09, I-DB-09, I-READ-13 (after `bond-page-data`'s reservations); bond-screener-web U-WEB-47, U-WEB-48, I-WEB-27; data-fetch-service behavioural criterion 14 of its LLD section 16 (that repository has no test-ID catalogue).

## 8. Rollout and merge order

Every merge to `main` deploys data-processing-service (`deploy.yml`, then `smoke.yml`) and bond-screener-web (`deploy.yml`); a fetch merge runs only `quality.yml`, and the fetch service deploys only when the owner runs `release.yml` (stages package, plan, apply). `load.yml` runs on DPS pull requests touching `bondyield/**`, `screener/**` or a migration.

The requirement lists the fetch service first. It cannot go first: until this service knows the URN, every `daily-icdm` submission is refused with `400`, which the fetch service treats as terminal, so the runs fail and the owner reruns them. The consumer of the submission therefore ships first (owner decision, accepted at G2 on 2026-12-22).

| Step | Repository | What | Triggers | Waits for |
|---|---|---|---|---|
| 1 | all | D-0, F-0, W-0: design documents (with the LLD 25.2 amendment) | DPS and web deploy (no behaviour change) | `bond-page-data`'s D-0 and W-0 (merged) |
| 2 | DPS | D-1a: V17; merged only under the owner-confirmed condition of V16 (no job queued or processing, not between 20:00 IST and that day's bhavcopy processing, no `recompute-yields` or `reprocess-sources` run), because it takes `security_yields`' exclusive lock and adds foreign keys to `securities` | deploy, migration | `bond-page-data`'s D-1a (V16) |
| 3 | DPS | D-1b: the dataset, contracts with the footer rule, admission, `JobCounts`, submission OpenAPI 1.1.0; the reprocess dataset filter if `bond-page-data`'s D-3a has merged without it | deploy | D-1a |
| 4 | fetch | F-1: event `daily-icdm`, manifest, submission profile, client OpenAPI 1.1.0, schedules, copies synced to DPS 1.1.0 | `quality.yml` | D-1b deployed |
| 5 | owner | R-FETCH: Release the fetch service; the first 20:05 IST run delivers `icdm` | `release.yml` | F-1; the reprocess dataset filter on `main` (in `bond-page-data`'s D-3a or this D-1b) |
| 6 | owner | R-ICDM-BACKFILL: `daily-icdm` runs for each weekday from the earliest stored BSE trade date (`pending`, the owner reads it) to the day before R-FETCH, one at a time (fetch runbook). Required before D-3: its stored `icdm` files give the validation reported prices for every stored day, settle Q3 (C), and, done before D-2b while the reviewer is a no-op, make D-2b's first decisions `NEW` with nothing recomputed | fetch runs, DPS jobs | R-FETCH |
| 7 | owner | R-DATA, two parts: (1) before 2027-01-18 (30-day expiry of the 2026-12-20 artifacts), read-only copies of the retained archives, the stored `fgroup` files under `runs/*/raw/debt-bhavcopy/` and the NSDL files of the overlapping ISINs, confirming `icdm` is in the archives; (2) after R-ICDM-BACKFILL and within 30 days of its runs, the backfill runs' stored `icdm` files under `runs/*/raw/icdm-trades/` | none | (1) none; (2) R-ICDM-BACKFILL |
| 8 | DPS | D-2a: calculation version 2 domain (decider, timeline, cumulative rule, basis in the calculator), the history read and its adapter (unused by writes), I-YLD-07 with history and decisions; records written as `CLEAN`/`DEFAULT` until D-2b | deploy, `load.yml` | D-1a |
| 9 | DPS | D-3: validation harness (outside CI, its own target) and its results, the range step's would-be decisions and the AC-5 bond's votes included | deploy (test resources only) | D-2a, R-DATA (both parts), R-ICDM-BACKFILL, Q1 answered |
| 10 | owner | R-VALIDATE: the population (c) target met on D-3's report, the holdout's pass mark (step 4 kept only with no disagreement; only with fewer than about 5 holdout decisions does the owner decide), the owner's spot check of 10 bonds on BSE's site (it may use the harness's version 2 yields), the Q3 decision (C settled by the backfilled votes, or A or B), all recorded in the plan. On a miss: change thresholds, remove step 4 or stop, before D-2b | none | D-3 |
| 11 | DPS | D-2b: review in every write path, reported-trades review, logs, metrics (the range step itself lands in D-2a4, before it); freezes the thresholds | deploy, `load.yml` | R-VALIDATE met, D-2a's I-YLD-07 result recorded, D-1b, R-ICDM-BACKFILL |
| 12 | owner | R-RECOMPUTE: Actions, "Recompute yields" on `main` | `recompute-yields.yml` | D-2b deployed, R-ICDM-BACKFILL |
| 13 | DPS | D-4: read OpenAPI 1.10.0 and the details fields | deploy, smoke | D-2b; `bond-page-data`'s D-4b3 (1.9.0) |
| 14 | owner | R-GATE: D-4 deployed and smoke green, R-RECOMPUTE done, a live details response carries `priceBasis` | none | D-4, R-RECOMPUTE |
| 15 | web | W-1: resync to 1.10.0 | deploy | R-GATE; `bond-page-data`'s W-1 (1.9.0) |
| 16 | web | W-2: the basis line and the `ytm` text; closes the web plan | deploy | W-1 |
| 17 | fetch, DPS | F-2, D-5: close the plans | fetch `quality.yml`; DPS deploy | R-FETCH; W-2 |

Rollback, in reverse order of dependency:

- Web: revert W-2, then W-1. Both must be reverted before DPS's D-4 is: W-1's shape check requires `priceBasis` and `priceBasisSource`, so a details response without them would fail it. Older web code ignores extra properties, so DPS may keep sending them after the web is reverted.
- DPS: revert the merge (D-4 after the web; D-2b and D-2a in any order after D-4). V17 stays and is unused; its pair check does not involve `calculation_version`, so the previous release's version 1 upsert still succeeds on rows version 2 wrote (I-DB-09); those rows keep a stale basis beside version 1 figures until the next recompute, and no released read sends it. The next "Recompute yields" of the reverted code rewrites them as version 1.
- Fetch: run Release from the earlier commit (the `daily-icdm` schedule disappears; nothing else changes).

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| AC-8's target may be out of reach on the whole overlap: `fgroup` closes and `icdm` weighted averages are different trades. A first estimate on the two local days (annual bullet approximation, not the harness) put the median gap at about 44–50 bp over the whole overlap | The target is asserted on population (c), defined by the prices alone (Q1); the harness reports (a) beside it; a missed target stops D-2b's merge and goes to the owner. Missed on 2026-12-23 (16.62 bp, 63.5% against 10 bp and 80%); the owner relaxed it on 2026-12-24 to median ≤ 20 bp and at least 60% within 25 bp (decision 0030), met at 16.66 bp and 63.7% |
| Inference is wrong in a way the stored days cannot show (no reported prices for them locally) | The D-3 holdout measures it against `SOURCE` decisions before D-2b; thresholds are free to change or step 4 to be removed until then |
| Inference decides few bonds (2 of 808 on the stored days, beside 149 cumulative bonds decided by the schedule); dirty-quoted bonds outside `icdm` keep double-counted interest | Tech debt; Q3 offers the owner a range-based step |
| Validation would come after the thresholds are frozen | R-VALIDATE precedes D-2b's merge; a miss changes thresholds, removes step 4 or stops, all before D-2b |
| The cumulative rule as worded in AC-4 would misprice regular bonds in their final coupon period | The final-period test of decision 0029; Q2 asks the owner to confirm |
| `INE027E07AL1` may stay `CLEAN`/`DEFAULT` and keep showing "Unusual price", against AC-5 as written ("on its decided basis") | Q3 (C): R-ICDM-BACKFILL precedes D-3, so D-3 reports the bond's backfilled votes and decision before D-2b; if it has fewer than 2 votes, amend AC-5 (A) or add the range step (B) at R-VALIDATE |
| A basis change costs up to one full recompute of the bond in a bhavcopy or `icdm` job, growing after a year | Rare; printed by I-YLD-07; visible on `YieldPriceBasis{Change=BASIS_CHANGED}`; tech debt |
| The write-path cost of the history read and the decisions exceeds the gate when computed per day | Measured at 9,250 ms by D-2a3 with per-day decisions; run reuse (LLD 26.4); a 4 s gate if the reuse misses 3 s, decided before D-2a3 merges; the 120-day fit cap an unapplied fallback (LLD 26.6) |
| Reported-trades jobs in `trade-date:` groups would have hidden bhavcopies from the reprocess command | LLD 25.2 amended; R-FETCH waits for the filter; U-ADM-07, I-ADM-08 extended |
| The retained archives expire about 2027-01-18; the backfill runs' files expire 30 days after those runs | R-DATA part 1 is an early owner step, independent of code, and part 2 follows the backfill within 30 days; BSE also serves past archives, which R-ICDM-BACKFILL uses |
| `bond-page-data` slips: V16, 1.9.0 and its tasks are prerequisites | Each dependent task waits for the named `bond-page-data` task (section 8) |
| Version 2 `CLEAN`/`DEFAULT` records (D-2a to R-RECOMPUTE) and records of versions 1 and 2 coexist | `calculationVersion` is sent per record; R-RECOMPUTE follows D-2b closely |

Open questions (answered by the owner at G2): see the plan's "Open questions" (Q1 to Q3 and the two recorded choices).
