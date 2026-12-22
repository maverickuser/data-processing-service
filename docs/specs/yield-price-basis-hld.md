# Yield price basis — high-level design

Status: proposed (G2 pending) · Requirement: [requirement.md](../plans/active/yield-price-basis/requirement.md) (G1 approved 2026-12-22) · Plan: [yield-price-basis.md](../plans/active/yield-price-basis.md)

This document is authoritative for the cross-repository design of the feature. Each repository's LLD is authoritative for its internals: this repository's [LLD section 26](structured-file-processing-lld.md#26-price-basis-and-bse-reported-trades) and the sections it changes (2.1, 17, 20.12, 22.1, 23.5, 23.8, 24), the [data-fetch-service LLD](https://github.com/maverickuser/data-fetch-service/blob/main/docs/specs/data-puller-service-lld.md) sections 5, 6, 11 and 16, and the [bond-screener-web LLD](https://github.com/maverickuser/bond-screener-web/blob/main/docs/specs/bond-screener-web-lld.md) sections 3.1, 4.2 and 5. Decisions: this repository's [0027](../decisions/0027-bse-reported-trades-dataset.md), [0028](../decisions/0028-bond-price-basis.md) and [0029](../decisions/0029-yield-calculation-version-2.md); data-fetch-service's 0006; bond-screener-web's 0019.

Data-processing-service is the lead repository: it owns the dataset, the decision, the calculation, the storage and the read API. The fetch service only delivers one more file; the webapp only renders two more fields.

## 1. Problem and goals

Every stored yield (XIRR, street yield and VWAP yield; decision 0021) takes BSE's `fgroup` close as clean and adds accrued interest. Most closes are clean, but about one in ten, mostly retail NCDs, already include accrued interest, so interest is counted twice; and a cumulative bond with a stale past interest entry in NSDL accrues years of interest on top of a price that already holds them.

- G-1 (AC-1): the fetch service delivers the `icdm` member of the daily archive; this service ingests it as its own dataset.
- G-2 (AC-2): each bond has one decided basis (`CLEAN`, `DIRTY`, `ACCRETED`) and source (`SOURCE`, `INFERRED`, `DEFAULT`), decided deterministically from stored inputs, in the order reported prices, price path, default.
- G-3 (AC-3, AC-5): every yield record stores the basis and source it used and solves all three figures on that basis, with dirty = clean + accrued.
- G-4 (AC-4): a cumulative bond accrues nothing, whatever stale past interest NSDL lists.
- G-5 (AC-6, AC-7): a changed decision recomputes the bond; calculation version 2; after the owner's recompute no record keeps version 1.
- G-6 (AC-8): the version 2 yields are validated against BSE's yields before the recompute.
- G-7 (AC-9, AC-10): the read API sends the basis (1.10.0); the bond page shows one short line for a non-clean basis; the browser does no arithmetic.

## 2. Non-goals

- Estimated schedules from NSDL's published Excel; the NSDL data reasons `NO_CASH_FLOWS`, `INCONSISTENT_SCHEDULE` and `MISSING_FUTURE_AMOUNTS`.
- Part-repayment bonds trading far below face value (about 18 of the 64 `OUT_OF_RANGE` bonds): a separate data-quality item ([tech debt](../plans/tech-debt.md)).
- "You pay" (stays at the close price, decision 0016).
- Reported trades as a source of prices, volumes or new securities: `icdm` is evidence for the basis only and never creates a security.
- The `wdm` member; a holiday calendar; a basis for exchanges other than BSE.

## 3. Context

- Fetch: `daily-bhavcopy` downloads `DEBTBHAVCOPY{ddMMyyyy}.zip` at 20:00 IST on weekdays, extracts only `fgroup{ddMMyyyy}.csv` and stores the whole archive under `runs/{run}/downloads/` (fetch LLD sections 5 and 7; `internal/acquisition/fetch.go`). The manifest must hold exactly one file named `{exchange}_fgroup{date}.csv` (`internal/pull/manifest.go`). Artifacts expire after 30 days. Releases are the owner's manual `release.yml`.
- This service: the bhavcopy publication writes the summaries and, in the same transaction under the bonds' row locks, one yield record per BSE summary (LLD 24.7). Cash flows, accrual and the "paid at maturity" rule are LLD 24.3 and 24.4; the three figures 24.5; calculation version 1; the owner's resumable "Recompute yields" 24.8. The two jobs of a trade date share the ordering group `trade-date:{date}` (LLD 23.3).
- Evidence (2026-12-22, the archives of 21 September and 1 October 2026, which hold all three members): 89 ISINs are in both `fgroup` and `icdm` each day; the gap between close and BSE's clean price is about −0.5 per ₹100 at the median; `INE532F07GZ4` +6.70, `INE733E07JI1` +6.39, `INE787H07420` +4.20 sit one accrued amount above. The 46 archives the fetch service re-downloaded on 2026-12-20 (13 October to 18 December) are stored whole, 27–32 KB each like the 21 September archive that holds all three members, so they very likely hold `icdm` too; the calibration README's "fgroup only" describes the extracted files. R-DATA (section 8) checks it read-only.
- Web: `yield.ts` builds the YTM key figure and the `ytm` explanation from `yieldToMaturity` (web LLD 3.1, 4.2).

## 4. Design

### 4.1 Components and responsibilities

| Repository | Package or module | Responsibility | New or changed |
|---|---|---|---|
| data-fetch-service | `config/events.yaml` | Event `daily-icdm`: the same archive URL, member `icdm{ddMMyyyy}.csv`, file `{exchangeName}_icdm{ddMMyyyy}.csv`, dataset `urn:bond-platform:dataset:bse-icdm-trades`, schedule 20:05 IST weekdays | New |
| data-fetch-service | `internal/config`, `internal/pull`, `internal/delivery`, `internal/api/openapi.yaml`, `infra/service/schedules.tf`, `internal/smoke` | Accept the event's dataset URN, its one-file manifest and BSE inputs, the submission profile, the client API enum (1.1.0), two schedules, the smoke's schedule check | Changed |
| data-processing-service | `admission.domain.InputRules` | Admit the new dataset with the bhavcopy's inputs, subject and ordering group | Changed |
| data-processing-service | `contracts/bse-icdm-csv-v1.yaml`, `bse-icdm-mapping-v1.yaml`; `contract.domain` (`slashDateToDash`) | Stage 1 and 2 of the new dataset (LLD 26.3) | New |
| data-processing-service | `pipeline.application.ReportedTradesHandler`, `publication.application.PublishReportedTrades`, `ReportedTradeRepository`, `PriceBasisReviewer` | Job handling and the publication transaction (LLD 26.1) | New |
| data-processing-service | `bondyield.domain` (`AccrualTimeline`, `PriceBasisDecider`, `PriceBasisDecision`, `BasisEvidenceDay`, `BondYieldCalculator` v2, `YieldCashFlows`) | The decision (LLD 26.4), the basis in the calculation and the cumulative rule (LLD 24.3, 24.4) | New and changed |
| data-processing-service | `bondyield.application` (`ReviewPriceBases`, `ReviewReportedTradeBases`, `RecordBondYields`, `RecomputeBondYields`), `bondyield.adapter.persistence` | Review under the row locks in every write path; history read; decisions store (LLD 26.6) | New and changed |
| data-processing-service | `screener` (`PriceBasis`, `PriceBasisSource`, details read and response) | `yieldToMaturity.priceBasis` and `priceBasisSource`, read OpenAPI 1.10.0 (LLD 26.7) | Changed |
| data-processing-service | `db/migration/V17` | Two tables, two columns, grants (LLD 26.2) | New |
| bond-screener-web | `src/domain/yield.ts`, `BondPage.tsx`, the OpenAPI copy and generated types | The basis line under the YTM key figure; the `ytm` explanation for every basis; resync to 1.10.0 | Changed |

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
  Q --> J2["icdm job: lock tracked ISINs,<br/>upsert reported trades"]
  J2 -.->|"malformed file: job FAILED,<br/>no business change"| X2["bhavcopy unaffected"]
  J1 --> R["ReviewPriceBases: one history read,<br/>decide each bond (26.4)"]
  J2 --> R
  N["NSDL publish / Recompute yields"] --> R
  R -->|"NEW"| S1["store decision"]
  R -->|"SOURCE_CHANGED"| S2["store, relabel records"]
  R -->|"BASIS_CHANGED"| S3["store, recompute 12-month window"]
  S1 --> Y["compute records on the decision<br/>(v2, dirty = clean + accrued)"]
  S2 --> Y
  S3 --> Y
  Y --> C["commit; then metrics<br/>YieldPriceBasis, YieldComputation"]
  C --> API["read API 1.10.0<br/>yieldToMaturity.priceBasis, priceBasisSource"]
  API --> WEB["bond page: YTM, one basis line"]
```

Failure paths: a missing `icdm` member fails only the fetch run; a malformed `icdm` file fails only its job; either way the day's bonds are decided from the other evidence. A database failure in any step fails that job's transaction as today (summaries, decisions and yields roll back together) and the job retries. A calculation defect is contained per summary (`CALCULATION_ERROR`, alarm), as today.

### 4.3 Interfaces and contracts

| Interface | Producer → consumers | Version and compatibility |
|---|---|---|
| Fetch event `daily-icdm` and its manifest (`dataschema` `urn:bond-platform:dataset:bse-icdm-trades`, one CSV `BSE_icdm{ddMMyyyy}.csv`, BSE inputs, subject `exchange/BSE/trade-date/{date}`) | fetch → DPS | New event and URN; `daily-bhavcopy` and its manifest are unchanged (fetch decision 0006) |
| Submission OpenAPI (`POST /v1/event-ingestions`) | DPS → fetch (copy) | 1.0.0 → 1.1.0, additive: one event type, one URN, its `if`/`then` (LLD 26.3) |
| Fetch client OpenAPI (`internal/api/openapi.yaml`) | fetch → owner's scripts | 1.0.0 → 1.1.0, additive: `daily-icdm` in the event enum |
| Contracts `bse-icdm-csv-v1`, `bse-icdm-mapping-v1` | DPS | New (LLD 26.3) |
| Read OpenAPI `ScreenerBondYield` | DPS → web (copy) | 1.9.0 (`bond-page-data`) → 1.10.0, additive: `priceBasis`, `priceBasisSource` (required, nullable), enums `ScreenerPriceBasis`, `ScreenerPriceBasisSource`; `cleanPrice` described as the stored clean price (LLD 26.7) |
| Metric `YieldPriceBasis`; `Trigger=icdm` on `YieldComputation` | DPS → CloudWatch | New bounded dimensions (LLD 26.8) |

### 4.4 Data and state

- V17 (after `bond-page-data`'s V16): `security_reported_trade_summaries` (key `(isin, trade_date, exchange_name)`, foreign key to the security, about 100–200 rows a trade day), `security_price_bases` (one row per bond with a BSE summary, a few thousand), and nullable `price_basis`, `price_basis_source` on `security_yields` with a pair check; grants to `processing_worker` and `processing_yield_recompute` only. Kept like every business table. No index beyond the keys.
- Canonical `icdm` output goes to the service's canonical bucket like every CSV (LLD 17.5), all rows, tracked or not.
- Fetch: one more run, archive and extracted file a weekday under the existing 30-day lifecycle.

## 5. Alternatives considered

**One fetch event with two jobs (the `fgroup` and `icdm` members in one manifest).** The fetch service never hands off a partial event, so a missing `icdm` member would stop the bhavcopy; the bhavcopy contract would need two CSVs (LLD 19 refuses more than one) and a new version; and the two files would share one transaction, so an `icdm` error would roll back the day's prices. A separate event downloads a 30 KB archive twice a day and keeps the bhavcopy exactly as it is.

**A column on `securities` for the decision.** It would widen a table that holds source facts (`bond-page-data` adds 27 columns), need `UPDATE` grants on it for the recompute role, and leave nowhere for the evidence counts. A table of its own keeps the decision, its evidence and its grants apart.

**Global window anchored on the latest trade date.** It is the screener's window, but it moves every day for every bond, so a bond not traded for a while would change its decision without any write reviewing it, and "deterministic over stored inputs" would need a daily re-decision of every bond. Anchoring on the bond's own latest trade changes a decision only when the bond's own inputs change, and every such change already holds the bond's lock.

**Recompute a changed bond's history asynchronously (an outbox job, or a schedule on `yield-recompute`).** It keeps the bhavcopy's cost flat, but needs a new internal job type or a trigger on a function the owner runs by hand, and leaves records on two bases between the change and the job. Basis changes are rare once a bond has evidence, and each costs at most one 12-month window, which I-YLD-07 already gates at 1.5 s; so the change recomputes in its own transaction, like the NSDL path.

**Slope-only inference without a boundary, or no inference at all.** A slope inside one accrual period is confounded with a market trend (closes of the same bond move ±2% day to day, `INE423A07534`), so inference without an ex-date step uses stricter bands and more points; dropping inference would leave the many bonds that never appear in `icdm` (about 89 of about 400 a day overlap) with no evidence at all. A prior by security-code family was checked and shows no pattern (codes 93xxxx, 94xxxx and 97xxxx all have median gaps near 0).

**The owner's cumulative rule read literally** (future interest only at maturity means cumulative). A regular coupon bond in its final period also has its only future interest at maturity; reading it as cumulative drops its accrued interest and roughly doubles its yield in its last year. The design adds the final-period test of decision 0029 and asks the owner to confirm it (plan, Q2).

## 6. Non-functional design

### 6.1 Observability

- Logs: `Yields recorded`, `Yields recomputed`, `Yield recompute batch` gain counts per basis, per source and per change; new `Reported trades published` (rows, untracked, counts) and `Price basis changed` (`isin`, `from`, `to`, `source`); no price, reported price, yield, accrued amount or slope is logged (LLD 26.8, 24.9).
- Metrics: `YieldPriceBasis` (Count; `Trigger`, `Basis`, `Source`; `Change` alone), bounded enums only; `YieldComputation` and `YieldComputationDuration` gain `Trigger=icdm`; `JobOutcome` and `RunDuration` gain the dataset (LLD 26.8, 23.8). Fetch: its existing run and delivery metrics cover the new event (fetch LLD 16).
- Tracing: the job's `jobId` and `attemptNumber` logging context covers the new job; the fetch run ID is the idempotency key, as for every dataset.
- Alarms: none new (requirement). A failed `icdm` job raises the existing `JobOutcome{Outcome=FAILED}` alarm; a calculation defect the existing `yield-calculation-errors` alarm.
- Runbook: "A bond's basis looks wrong" (LLD 26.8); recompute runbook unchanged (LLD 24.8); fetch runbook gains "Backfill past days of a dataset" for `daily-icdm`.

### 6.2 Reliability

- Determinism: the decision reads only the bond's stored summaries, reported prices and schedule (LLD 26.4); the records follow from it (LLD 24.7); U-YLD-22 and I-YLD-11 prove order independence.
- Idempotency: the new dataset uses the existing admission idempotency and upserts on its key; reprocessing gives `UNCHANGED` decisions and identical records (I-YLD-12).
- Partial failure: separate jobs per member; a missing `icdm` falls back to inference without failing any job (LLD 26.1).
- Ordering and locks: one ordering group per trade date; ISIN-ordered locks for both file jobs; no lock cycle (LLD 26.6, 24.7).
- Bounded work: one history read per transaction bounded by 12 months per bond; a basis change recomputes at most one window.
- Timeouts and retries: unchanged (worker 15 minutes, the queue's three attempts; fetch source retries and delivery budget).

### 6.3 Performance and capacity

- Targets (I-YLD-07, median of three warm passes): 3 s for a 450-bond file, now including the history read of 450 bonds × 250 days and the decisions; 1.5 s for one bond's 250 summaries, now including its review. A basis change adds at most one 250-summary recompute to its job; I-YLD-07 prints that cost (LLD 26.6, 26.10).
- Reported-trades job: about 450 rows, about 100–200 tracked, review of about 89 bonds with summaries; no gate of its own, its time is in `RunDuration`.
- Cost: one more fetch run and two S3 objects (about 80 KB) a weekday, one more worker job a weekday, about 200 rows a day in RDS. Negligible.

### 6.4 Security and data

- Public market data only; no personal data. The worker reads the new file from the fetch artifact bucket with its existing read grant on `runs/` (LLD 19); no new IAM statement in either repository (the fetch schedule uses the existing scheduler role, which may send to the ingress queue).
- Least privilege in the database: the new tables are granted to the worker and the recompute role only, for the statements their code runs; the reader role gains nothing (LLD 26.2, 23.5).
- Validation at the trust boundary: the contract's header, type and rule checks; the 10 MB limit; admission's input and subject checks.
- The offline validation reads downloaded archives as untrusted data: the extraction script runs with `python3 -I` and takes the archive folders as arguments (LLD 26.10).

### 6.5 Compatibility and rollout

- Contracts additive or new: submission OpenAPI 1.1.0, read OpenAPI 1.10.0, new URN and contracts. The bhavcopy and NSDL contracts are untouched, so no queued job is pinned to a changed contract.
- Migration V17 additive; a rollback leaves the new tables and columns unused (LLD 26.2).
- Order: provider before consumer (section 8). No feature flag: each merge is safe to deploy on its own.
- Configuration: thresholds are constants (LLD 26.9); the fetch schedule is configuration; no `pending` production value is introduced.

### 6.6 Quality gates

Unit coverage above 95% in each repository; ArchUnit (no new dependency edge but `bondyield` → `publication.application.PriceBasisReviewer` and → `screener.domain` enums, both of existing kinds) and the fetch `allowedImports` table (no new import); `make check-docs`, `make check-contracts` (six contracts, both OpenAPI documents) in DPS; the fetch service's contract and workflow checks (its AGENTS.md); the webapp's `make check-contracts` with `DPS_DIR` as PR evidence.

## 7. Test strategy

| Acceptance criterion or failure mode | Unit | Integration | Contract | Load | Release |
|---|---|---|---|---|---|
| AC-1 icdm delivered and ingested | U-CSV-15, U-CON-07, U-ADM-10; fetch config, manifest, submission tests | I-CSV-11, I-ADM-09, I-DB-09; fetch criterion 14 | submission OpenAPI 1.1.0 in both repos | | the first `daily-icdm` run after the fetch release (R-FETCH) |
| AC-2 decision order and thresholds | U-YLD-20, U-YLD-21, U-YLD-22 | I-YLD-09 | | | |
| AC-3 basis on every record, all three yields | U-YLD-19 | I-YLD-09 | | | |
| AC-4 cumulative rule, `INE039A09OG1` | U-YLD-17, U-YLD-06 | | | | |
| AC-5 `INE027E07AL1` | U-YLD-19, U-YLD-06 | | | | |
| AC-6 recompute on change, rerun identical | U-YLD-23, U-YLD-24 | I-YLD-10, I-YLD-11, I-YLD-12 | | | |
| AC-7 version 2, recompute | U-YLD-19 | I-YLD-13 | | | R-RECOMPUTE answer |
| AC-8 validation | U-YLD-26 (offline inputs) | | | | R-VALIDATE (owner, 10 bonds) |
| AC-9 API | U-SCR-41 | I-READ-13 | read OpenAPI 1.10.0 | | R-GATE |
| AC-10 web | web U-WEB-47, U-WEB-48 | web I-WEB-27 | web C-WEB-01, C-WEB-02 | | web S-WEB-01 |
| Missing or malformed icdm | | I-CSV-11, I-YLD-12 | | | |
| Out-of-order jobs, concurrent dates | U-YLD-22 | I-YLD-11 | | | |
| Write-path cost | U-YLD-15 | | | I-YLD-07 | |
| Logs and metrics | U-YLD-25 | | | | |

New ID ranges: data-processing-service U-YLD-17 to U-YLD-26, U-CSV-15, U-CON-07, U-ADM-10, U-SCR-41, I-YLD-09 to I-YLD-13, I-CSV-11, I-ADM-09, I-DB-09, I-READ-13 (after `bond-page-data`'s reservations); bond-screener-web U-WEB-47, U-WEB-48, I-WEB-27; data-fetch-service behavioural criterion 14 of its LLD section 16 (that repository has no test-ID catalogue).

## 8. Rollout and merge order

Every merge to `main` deploys data-processing-service (`deploy.yml`, then `smoke.yml`) and bond-screener-web (`deploy.yml`); a fetch merge runs only `quality.yml`, and the fetch service deploys only when the owner runs `release.yml` (stages package, plan, apply). `load.yml` runs on DPS pull requests touching `bondyield/**`, `screener/**` or a migration.

The requirement lists the fetch service first. It cannot go first: until this service knows the URN, every `daily-icdm` submission is refused with `400`, which the fetch service treats as terminal, so the runs fail and the owner reruns them. The consumer of the submission therefore ships first.

| Step | Repository | What | Triggers | Waits for |
|---|---|---|---|---|
| 1 | all | D-0, W-0, F-0: design documents | DPS and web deploy (no behaviour change) | `bond-page-data`'s D-0 and W-0 merged (decision and section numbers) |
| 2 | DPS | D-1a: V17 | deploy, migration | `bond-page-data`'s D-1a (V16) merged |
| 3 | DPS | D-1b: the dataset, contracts, admission, submission OpenAPI 1.1.0 | deploy | D-1a |
| 4 | fetch | F-1: event `daily-icdm`, manifest, submission profile, client OpenAPI 1.1.0, schedules, copies synced to DPS 1.1.0 | `quality.yml` | D-1b deployed |
| 5 | owner | R-FETCH: Release the fetch service; the first 20:05 IST run delivers `icdm` | `release.yml` | F-1 |
| 6 | owner | R-ICDM-BACKFILL: `daily-icdm` runs for each weekday from 2026-10-13 to the day before R-FETCH, one at a time (fetch runbook) | fetch runs, DPS jobs | R-FETCH |
| 7 | owner | R-DATA: read-only copy of the retained archives and the NSDL files of the overlapping ISINs; confirm `icdm` is in them | none | before 2027-01-18 (30-day expiry of the 2026-12-20 artifacts) |
| 8 | DPS | D-2a: calculation version 2 domain (decider, timeline, cumulative rule, basis in the calculator); records written as `CLEAN`/`DEFAULT` until D-2b | deploy, `load.yml` | D-1a |
| 9 | DPS | D-3: validation harness and its results | deploy (test resources only) | D-2a, R-DATA |
| 10 | DPS | D-2b: review in every write path, reported-trades review, history read, logs, metrics, I-YLD-07 | deploy, `load.yml` | D-2a, D-1b |
| 11 | owner | R-VALIDATE: read D-3's results, spot-check 10 bonds on BSE's site, record both in the plan | none | D-3, D-2b |
| 12 | owner | R-RECOMPUTE: Actions, "Recompute yields" on `main` | `recompute-yields.yml` | R-VALIDATE, R-ICDM-BACKFILL |
| 13 | DPS | D-4: read OpenAPI 1.10.0 and the details fields | deploy, smoke | D-2b; `bond-page-data`'s D-4b3 (1.9.0) |
| 14 | owner | R-GATE: D-4 deployed and smoke green, R-RECOMPUTE done, a live details response carries `priceBasis` | none | D-4, R-RECOMPUTE |
| 15 | web | W-1: resync to 1.10.0 | deploy | R-GATE; `bond-page-data`'s W-1 (1.9.0) |
| 16 | web | W-2: the basis line and the `ytm` text; closes the web plan | deploy | W-1 |
| 17 | fetch, DPS | F-2, D-5: close the plans | fetch `quality.yml`; DPS deploy | R-FETCH; W-2 |

Rollback: fetch, run Release from the earlier commit (the `daily-icdm` schedule disappears; nothing else changes). DPS, revert the merge: V17 stays and is unused; version 2 records stay readable (the previous release ignores the basis columns) and the next recompute of the reverted code rewrites them as version 1. Web, revert; 1.10.0's extra fields are ignored by older code only after a resync, so revert W-2 before W-1.

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| AC-8's target may be out of reach for reasons unrelated to the basis: `fgroup` closes and `icdm` weighted averages are different trades. A first estimate on the two local days (annual bullet approximation, the basis applied) puts the median gap at about 44–50 bp, about a third within 25 bp; on the 17 bonds per day whose close is within 0.25 per ₹100 of BSE's price on the decided basis, 6–12 bp | Q1 asks the owner to fix the validation population before D-3; the harness reports both populations either way |
| The cumulative rule as worded in AC-4 would misprice regular bonds in their final coupon period | The final-period test of decision 0029; Q2 asks the owner to confirm |
| `INE027E07AL1` may not be decided `DIRTY` by the evidence (it is in neither local `icdm` file, and its stored history may not span an ex-date), so AC-5's figure holds on the `DIRTY` basis but the bond may show `CLEAN`/`DEFAULT` | U-YLD-19 proves the figure on `DIRTY`; U-YLD-06 records the decided basis; Q3 asks how AC-5 is read |
| Inference thresholds are design values on two days of evidence | D-3 reports how each step decides on all retained days before the recompute; a change is a calculation version (LLD 26.4) |
| A basis change costs up to one 250-summary recompute in a bhavcopy or `icdm` job | Rare once a bond has evidence; printed by I-YLD-07; visible on `YieldPriceBasis{Change=BASIS_CHANGED}` |
| The retained archives expire about 2027-01-18 | R-DATA is an early owner step, independent of code; BSE also serves past archives, which R-ICDM-BACKFILL uses |
| `bond-page-data` slips: V16, 1.9.0, decisions 0022–0026 and LLD section 25 are prerequisites of numbering | Each dependent task waits for the named `bond-page-data` task (section 8); if that feature is abandoned, this plan renumbers before its D-0 merges |
| Records of versions 1 and 2 coexist until R-RECOMPUTE | `calculationVersion` is sent per record; the recompute follows D-2b closely |

Open questions (must be answered before G2): see the plan's "Open questions" (Q1 to Q3).
