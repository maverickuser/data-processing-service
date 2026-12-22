# Bond page data — high-level design

Status: approved at G2 on 2026-12-22 (revised 2026-12-21 after critic round 1 and the owner's answers of 2026-12-21; rebased on 2026-12-22 onto `main` at `a67a76d`, where `bond-yield` is merged and deployed) · Requirement: [requirement.md](../plans/active/bond-page-data/requirement.md) (G1 approved 2026-12-20) · Plan: [bond-page-data.md](../plans/active/bond-page-data.md) · Decisions: [0022](../decisions/0022-store-nsdl-bond-page-fields.md), [0023](../decisions/0023-store-bse-short-name.md), [0024](../decisions/0024-screener-bond-page-fields.md), [0025](../decisions/0025-screener-bond-position.md) and [0026](../decisions/0026-reprocess-stored-source-files.md) here, [bond-screener-web 0018](https://github.com/maverickuser/bond-screener-web/blob/main/docs/decisions/0018-bond-page-data-and-previous-next.md)

This document is authoritative for the cross-repository design of the feature. Each repository's LLD is authoritative for its internals: this repository's [LLD](structured-file-processing-lld.md) sections 2.2, 13.2, 15.3, 15.8, 16, 20.6 to 20.14, 22.1, 23 and 25, and the [bond-screener-web LLD](https://github.com/maverickuser/bond-screener-web/blob/main/docs/specs/bond-screener-web-lld.md) sections 1, 3 and 4.2.

data-processing-service (DPS) is the lead repository: it stores the fields, serves them and the position, and owns the reprocess command and the read OpenAPI. bond-screener-web (web) renders what the API sends, including the option flag beside the yield. data-fetch-service is not changed.

## 1. Problem and goals

The live bond page lacks data the prototype shows, although NSDL and BSE already send most of it in files the service receives. Readers also cannot step to the previous or next bond of the list they came from. The goal is to store the fields, send them, let the list filter by industry, tax treatment and listed shares and search bond names, answer a bond's place in a list, and fill existing bonds from the stored files before they expire.

- G-1 (AC-1, AC-2): NSDL contract v5 stores the scalars of fields C1 to C9 and the guarantees, trimmed, append-only and deduplicated; no-value inputs erase nothing.
- G-2 (AC-3): BSE contract v3 stores `sc_name` on each summary; the screener row carries and sends the latest.
- G-3 (AC-4, AC-5, AC-9): `q` matches the bond name, short name and former names; `industry` filters and is counted, with a "not known" choice; `taxTreatment` and `sharesListed` are chip-group filters (owner answer of 2026-12-21).
- G-4 (AC-6): the details carry every new field, the listed status from the CIN, option terms with a first date only when the text states exactly one and a flag saying whether it has passed, and never a person's name.
- G-5 (AC-7, AC-8): a position route answers position, total, previous and next by the list's own matcher and sort; the web's bond URL carries the list query.
- G-6 (AC-9): the web replaces its "needs data" and "Not on record" placeholders.
- G-7 (AC-10, AC-11): an internal, rerunnable and resumable reprocess command readmits the stored jobs under new event IDs before about 2027-01-19.

## 2. Non-goals

- Weighted average price (no such column), `creditEnhanceDetails[]`, `creditEnhancementAvailed`, `instrumentDesc`, the partial-redemption list `redemption[]`, BSE `Maturity Date`, the NSE symbol.
- Any date computed from an option phrase ("66 months from allotment"); yield to call or put. `bond-yield` keeps the yield to maturity; this feature adds only the option flag, on the site (W-2).
- A filter on subscription status: subscription dates are on the bond page only (owner answer of 2026-12-21).
- Erasing values NSDL stops sending (append-only; tech debt).
- Any change to data-fetch-service, its bucket policy or its API.

## 3. Context

- **Contracts.** NSDL JSON is processed by `nsdl-security-json-v4` and `nsdl-security-mapping-v4`, which select nothing from `{isin}_redemptions.json` ([LLD 13.2](structured-file-processing-lld.md#132-selected-source-paths), [19](structured-file-processing-lld.md#19-fetch-service-contract-alignment)); the bhavcopy by `bse-debt-bhavcopy-csv-v2`, which ignores `sc_name` ([LLD 2.2](structured-file-processing-lld.md#22-selected-columns-and-mapping)). Contract versions are pinned at admission, so a bump is deployed when no job of its dataset is queued.
- **Screener.** Rows come from an hourly in-memory copy loaded by an anchor read and three statements ([LLD 20.9](structured-file-processing-lld.md#209-screener-copy-loading-refresh-and-performance)); `q` matched issuer name, ISIN and scrip code (since D-4b1 also the bond name, BSE short name and former issuer names); details read three statements per request before `bond-yield` and this feature, five since D-4b1 (the yield record and the guarantees) ([LLD 20.12](structured-file-processing-lld.md#2012-screener-bond-details)). LLD 20.6 listed industry, listed status, tax, subscription and the BSE name as "Not derived".
- **Job errors.** `GET /v1/processing-jobs/{jobId}` and `GET /v1/processing-jobs/{jobId}/errors` are public and send each field error's source value as `rawValue` ([LLD 16](structured-file-processing-lld.md#16-combined-job-error-review)), so an invalid guarantor field would publish what NSDL sent.
- **Admission.** `AdmitSubmission` stores each job with its manifest reference and submission event under `UNIQUE (idempotency_key)` and `UNIQUE (event_source, event_id)`, under a per-group advisory lock with a 5-second `lock_timeout`; the worker reads manifests and files from the fetch service's bucket with its `ReadFetchedFiles` grant (same account; the bucket policy only refuses non-TLS requests). The fetch service expires artifacts after 30 days. On 2026-12-20 the bucket held 865 runs, all written that day: 819 NSDL runs for 808 ISINs (11 ISINs have two) and 46 bhavcopies of 13 Oct to 18 Dec 2026.
- **Outbox.** A send that fails after a commit waits for the daily 22:00 IST sweep, which fails stuck jobs (an hour without progress) before it delivers pending events ([LLD 23.3, 23.4](structured-file-processing-lld.md#233-queue-ordering-and-retries)).
- **Web.** The site may not filter, sort, count or compute (its AGENTS.md); web decision 0006 keeps list state out of the bond URL and 0013 leaves Previous and Next out. Grouping and the volume period are stored preferences, not URL state.
- **Parallel work.** `bond-yield` has merged and deployed (2026-12-22): migration V15 (`security_yields`), DPS decisions 0020 and 0021, read OpenAPI 1.8.0 (`ytm`, `sort=ytm`, `yieldToMaturity`) and, in the web, decision 0017 with W-1 (resync to 1.8.0), W-2a (yield on the bond page, shown first among the key figures) and W-2b (the YTM list column, sort and card label). PR #131 (DPS decision 0019, the PSU spelling) is merged too. This design was written against `74fb09b` and rebased onto `a67a76d`. Implementation tasks still touch the same places that `bond-yield` changed: `ScreenerSql` (statement 1's universe read), `ScreenerSecurityRow`, `ScreenerRowBuilder`, `ScreenerBondDetailResponse` and `JdbcBondDetailSource`, LLD 20.x and 23.x, and the read OpenAPI, whose version becomes 1.9.0 on top of 1.8.0; each task rebases onto what has merged.

## 4. Design

### 4.1 Components and responsibilities

| Repository | Package / module | Responsibility | New or changed |
|---|---|---|---|
| DPS | `contracts/` | `nsdl-security-json-v5`, `nsdl-security-mapping-v5` (scalars and `guarantees`, three guarantee fields marked `withholdRawValue`), `bse-debt-bhavcopy-csv-v3`, `bse-debt-bhavcopy-mapping-v3` (`sc_name`) | new versions |
| DPS | `contract` | Contract model reads the field key `withholdRawValue` | changed |
| DPS | `canonical`, `mapping`, `publication` | Field errors of a withheld field are stored without raw value; the guarantee collection uses the existing append-only writer with its target table | changed |
| DPS | `db/migration` | V16: columns on `securities`, `security_short_name` on summaries, `security_guarantees`, role `processing_reprocess` | new |
| DPS | `screener.domain` | Row fields (short name, names, industry, `TaxTreatment`, `SharesListed`), matcher (search, industry group, two chip groups), facets (`industries`, two groups), `OptionDates`, `OptionTerms` (with `firstDatePassed`), `Guarantor`, `BondPosition` | changed, new types |
| DPS | `screener.application` | `GetScreenerBondPosition`; `ListScreenerBonds` scope; `GetScreenerBondDetail` new fields | changed, new |
| DPS | `screener.adapter.persistence`, `.web` | Statement 1 and details reads; parser (`industry`, `taxTreatment`, `sharesListed`, position); controller route; responses | changed |
| DPS | `admission.application`, `.adapter.persistence` | `ReadmitStoredJobs` with its failure handling; repository reads of candidates; refetch list | new |
| DPS | `lambda` | `SourceReprocessHandler` | new |
| DPS | `infra/application`, `.github/workflows`, `scripts` | Route, throttle and two alarms; function `source-reprocess` and its role; `reprocess-sources.yml`, `scripts/reprocess_sources.sh` | changed, new |
| web | `src/domain`, `src/components`, `src/state`, `src/api`, `src/app` | Industry, tax treatment and listed-shares filters, search placeholder, row short name and industry, bond page fields, the option flag beside the yield, Previous and Next, list query in the bond URL; resync to 1.9.0 | changed |

Dependency edges stay inside existing rules: `admission` already uses `job` and `outbox` ports; `screener` reads its new columns with its own SQL; no new feature dependency (U-ARCH-01 to U-ARCH-04).

### 4.2 Data flow

```mermaid
flowchart TD
  subgraph Fetch["data-fetch-service (unchanged)"]
    FB[("artifact bucket<br/>runs/{run}/manifest.json, raw files<br/>expire after 30 days")]
    FM["manual run, force: true<br/>(owner, paced)"]
  end
  subgraph Reprocess["source-reprocess function (manual, reserved 1)"]
    O["Owner: Actions, Reprocess sources"] --> H["SourceReprocessHandler"]
    H --> R["ReadmitStoredJobs<br/>per ordering group: lock (5 s), pick latest completed job,<br/>skip if current version, older than 29 days or newer non-failed job"]
    R -->|"new job: key reprocess:label:jobId<br/>id urn:bond-platform:reprocess:label:jobId<br/>same manifest, v5 or v3"| IR[("ingestion_requests + outbox")]
    R -.->|"send failed, lock timeout,<br/>database error: stopReason, nextGroup"| O
    H --> LR["listRefetch: universe ISINs without a completed v5 NSDL job,<br/>or with no bond name and no industry"]
    LR -->|"artifact refetch-isins"| FM
  end
  FB -.-> W
  FM -->|"new run, ordinary submission"| IR
  IR -->|"FILE_PROCESSING, FIFO group"| W["Worker: read manifest and files (ReadFetchedFiles),<br/>stage 1 and 2 under v5 / v3, publish"]
  W -->|"expired object"| F["job FAILED SOURCE_NOT_FOUND, no data change"]
  W -->|"invalid guarantor field"| E[("validation_issues, raw value withheld")]
  W --> DB[("securities (+27 columns), security_guarantees,<br/>summaries.security_short_name")]
  DB --> C["Screener copy load, statement 1<br/>names, industry, tax treatment, listed shares, latest short name"]
  DB --> D["Details read: fields + guarantees"]
  C --> L["GET /v1/screener/bonds and /facets<br/>q over names; industry, taxTreatment, sharesListed filters and facets"]
  C --> P["GET /v1/screener/bonds/{isin}/position<br/>one pass, list matcher and comparator"]
  D --> B["GET /v1/screener/bonds/{isin}<br/>names, issuer, issue, tax, guarantee (no person's name),<br/>redemption options with firstDate and firstDatePassed"]
  L --> WEB["bond-screener-web list: three filters, row short name and industry, search"]
  P --> WEB2["bond page: 3 of 779, Previous, Next"]
  B --> WEB3["bond page fields; option flag beside the yield (W-2)"]
```

### 4.3 Interfaces and contracts

| Interface | Producer | Consumers | Version and compatibility |
|---|---|---|---|
| NSDL processing contracts | DPS | worker | v4 → v5: adds paths and the `withholdRawValue` key only; jobs admitted earlier stay on v4 and must finish first (deploy with no NSDL job queued) |
| BSE processing contracts | DPS | worker | v2 → v3: adds `sc_name`; deploy with no BSE job queued |
| Read OpenAPI: list rows `bseShortName`, `industry`, `taxTreatment`, `sharesListed`; filters `industry`, `industryNotKnown`, `taxTreatment`, `sharesListed`; facets `industries`, `industryNotKnownCount`, groups `taxTreatment` and `sharesListed`; details `names`, `issuer`, `issue`, `tax`, `guarantee`, `redemption` (options with `firstDate` and `firstDatePassed`); path `/v1/screener/bonds/{isin}/position`; `JobError.rawValue` described as also omitted when its contract withholds it | DPS | web | 1.8.0 → 1.9.0, additive. Old page tokens stay valid (new parameters enter the scope only when set). Written once, at 1.9.0, by D-4b3, which serves the screener additions; no earlier task edits the document, so it changes once. Two known gaps between deployed behaviour and the deployed 1.8.0 document, both additive: (1) the job-error behaviour starts at D-1b (NSDL v5 marks the three guarantee fields; D-1a only adds the key): from D-1b to D-4b3 the deployed routes omit `rawValue` for those fields while the document still says only "omitted when no source value exists"; the shape is the same (`rawValue` is optional), so no client breaks. (2) from D-4b1's deploy (the copy then reads the names, and D-4a1's matcher already searches them) until D-4b3's, `q` also matches bond names, BSE short names and former issuer names while the document still describes matching on issuer name, ISIN and scrip code; more rows can match a query, no response shape changes, and old page tokens stay valid. Gap (2) is recorded approved by the owner at G3, 2026-12-22 |
| Reprocess invocation `{"reprocessSources": {dataset, label, afterGroup}}` → `{done, nextGroup, stopReason (TIME_BUDGET, CATCH_UP_LIMIT, LOCK_TIMEOUT, DATABASE_ERROR, SEND_FAILED), admitted, alreadyAdmitted, previouslyFailed, skipped, unsent, delivered}` and `{"listRefetch": {afterIsin}}` → `{done, nextIsin, isins}` | `scripts/reprocess_sources.sh` | `SourceReprocessHandler` | internal Lambda invocation; never an HTTP route |
| Reprocess job identity: key `reprocess:{label}:{jobId}`, event `id` `urn:bond-platform:reprocess:{label}:{jobId}` | DPS | DPS worker, job status API | the event's `source`, `data` and `time` are the original's, so `ManifestVerifier` is unchanged |
| Submission API, CloudEvents, fetch manifests, fetch bucket policy | unchanged | — | — |

Option terms on the details (full schema in LLD 20.12):

```json
"redemption": {
  "type": "Full Redemption", "defaulted": "Not applicable",
  "callOption": { "firstDate": "2027-03-16", "firstDatePassed": false, "dates": "16.03.2027", "deadline": "16.03.2027", "notice": "NA", "priceBasis": "Par" },
  "putOption": null
}
```

An option is `null` unless its deadline or notice text is meaningful or one of the first three pieces of its dates text is, so `NA;NA;NA;As per Term Sheet` is not on record (owner answer of 2026-12-21). `firstDate` is `null` when the deadline text states no single date; `firstDatePassed` is whether it is before the response's `asOfDate`, `null` without a date (owner answer of 2026-12-21).

**The option flag beside the yield is owned by this feature's web task W-2.** `bond-yield` shows the yield to maturity and no flag; W-2 words the flag from the fields above, beside `bond-yield`'s yield figure on the bond page and in the redemption terms ("Callable on {date}", "First call date {date} has passed", "Callable (see terms)", and likewise "Puttable"; web decision 0018). `security_yields` is unchanged. `bond-yield`'s HLD section 8 (its "Flags" line) says this feature adds the flag "from its own table" with `first_call_date` and `first_put_date` columns; that line is to be corrected on `bond-yield`'s branch to name `redemption.callOption` and `putOption` of the details response and W-2 (not edited here).

### 4.4 Data and state

- **V16**, one transactional script: 27 nullable columns on `securities` (LLD 15.3), `security_short_name` on `security_daily_market_summaries` (no default, so no row is rewritten), `security_guarantees` (append-only, unique `NULLS NOT DISTINCT` over ISIN and its four values, grants to worker and reader), and the login role `processing_reprocess`. Additive; the previous release ignores all of it.
- **No option date column.** The first call and put dates and whether they have passed are derived when the response is written, from the stored text and the copy's as-of date (alternatives, section 5).
- **Retention.** As the existing tables (none for business data; LLD 21.1). Guarantor names of individuals are stored (public NSDL data) and never sent, shown in job errors, or logged.
- **Copy.** Rows gain names, industry, short name and two enum references: about 2.6 KB a row, 26 MB at 10⁴ rows, 52 MB during a refresh (LLD 20.9).
- **Reprocess jobs** are ordinary `ingestion_requests` rows with their own keys; nothing is deleted or updated in place.

## 5. Alternatives considered

**Store `first_call_date` and `first_put_date` columns.** The orchestration brief and `bond-yield`'s HLD expected these columns. Stage 2 may not parse, so the date would come from a stage-1 normalizer over free text. Its "no date" would erase nothing (section 13.5), so a later text without a single date would leave the old date stored beside the new text. Whether a date has passed changes with the as-of date and cannot be stored at all. Deriving both when the response is written costs microseconds per details request and keeps text, date and flag consistent. Rejected.

**Give the reprocess command read access to the fetch service's bucket (the requirement's assumption).** Unnecessary: DPS already stores every accepted manifest's bucket, key and version, and the worker already reads that bucket. A readmission reuses that path, so no new cross-service permission, no bucket listing and no change in data-fetch-service. Rejected.

**Ask the fetch service to deliver again** (`POST /v1/runs/{run_id}/delivery-retries`) or rerun its runs. Delivery retries reuse the idempotency key, so DPS would return the old receipt; reruns call NSDL again, which the owner ruled out for the stored sets and which NSDL's bot protection throttles. Rejected.

**Reprocess inside the worker or the migration function.** The worker's handler is typed for SQS and scaled by its event source mapping; the migration function holds the master user. A separate function with reserved concurrency 1 and a least-privilege role is cheaper to reason about. Rejected.

**Retry a failed reprocess job under the same label.** It would need the key to be released or reused, which breaks the one-acceptance rule of the idempotency key. A new label is the retry, and `previouslyFailed` tells the owner when one is needed. Rejected.

**Withhold guarantor raw values by matching JSONPaths in code.** A rule keyed on paths would sit outside the contract and drift from it. The contract marks the fields, as it declares every other property of a field. Rejected.

**Compute Previous and Next in the browser, or page through the list to find them.** The site may not filter, sort or count; paging from the browser costs many calls per page view. A one-pass server route is `O(n)` in memory. Rejected.

**A subscription-status filter.** "Open for subscription" would almost never match the screener's universe of bonds traded on BSE; the owner kept subscription on the bond page (2026-12-21). Rejected.

**Industry as an enum.** NSDL's level is free text (26 values seen); a fixed allow-list would refuse new values. It follows the `issuer` pattern instead. Tax treatment and listed shares are enums with `NOT_KNOWN`, like the other chip groups, because their values are derived.

## 6. Non-functional design

### 6.1 Observability

- **Request log** `Screener request served` gains route and mode `position`; `activeFilterGroups` 0–18; no field holds a value of the new fields, an ISIN or a neighbour (LLD 20.10).
- **Metrics** `ScreenerRequest` and `ScreenerLatency` gain `Route=position`; new `ReadmittedJobs` (Count, `Dataset` and `Outcome`: `ADMITTED`, `ALREADY_ADMITTED`, `PREVIOUSLY_FAILED`, `SKIPPED`) recorded after each group commits (LLD 23.8, 25.6). Reprocess jobs record `JobOutcome` and `RunDuration` like every job.
- **Logs** `Stored job readmitted` (jobId, originalJobId, dataset, outcome), WARN `Reprocess event not sent` (jobId) and `Reprocess batch` (mode, dataset, six counts, done, stopReason, durationMs); never a label value, ISIN outside the job ID, or source value (LLD 25.6). A withheld guarantor value is not logged (LLD 16).
- **Alarms** `screener-position-latency` (p95 > 300 ms, 3 of 5 one-minute periods, `Refreshed=false`) and `screener-position-5xx` (> 1% for 5 minutes), runbook in LLD 20.10. No alarm for the manual reprocess: the workflow fails on `SEND_FAILED`, a failed invocation or three temporary failures in a row; its jobs' failures raise the existing `JobOutcome` `FAILED` alarm, and an unsent event the existing `OldestPendingOutboxAge` alarm (LLD 25.5, 25.6).
- **Tracing**: the request's `correlationId` (screener) and `jobId` (jobs) as today; reprocess lines carry both job IDs.

### 6.2 Reliability

- Contracts: field-level JSON rules unchanged; the new paths cannot fail a whole NSDL file. A missing `sc_name` header fails a bhavcopy exactly as any missing header (the 46 profiled files all have it).
- Reprocess: catch-up delivery first sends every pending event of the label's ordering groups, live jobs queued behind them included (LLD 25.3); one transaction per ordering group under its admission lock; idempotent by key; resumable by `afterGroup`; stops starting groups after 4 of its 5 minutes; reserved concurrency 1; the CLI never retries an invocation (`AWS_MAX_ATTEMPTS=1`, read timeout 360 s). Skips groups with newer non-failed jobs, so it never re-applies older data after newer.
- Reruns with the same label retry nothing: completed and queued reprocess jobs are `SKIPPED`, failed ones reported `PREVIOUSLY_FAILED`; a new label retries them (LLD 25.2).
- Failure handling (LLD 25.3): a failed send stops the batch (`SEND_FAILED`); the job and any live job admitted behind it in its group stay queued until the next invocation with the label delivers them. If the 22:00 IST sweep comes first, it fails all of them as stuck before delivering their events; the runbook finds them in the sweeper's `Stuck job failed` lines and resubmits live jobs with a fetch-service rerun and reprocess jobs with a new label. A connection lost at commit is caught the same way: on resume the committed job is queued, so step 4 skips its group (`SKIPPED`), and the catch-up at the start of the invocation, which finds the ordering groups holding a pending `FILE_PROCESSING` event and any job whose key starts with `reprocess:{label}:`, sends its event (the label excludes `:`, so `l1` never matches `l10`'s keys). A lock wait past 5 seconds (`LOCK_TIMEOUT`) or another temporary database failure (`DATABASE_ERROR`) rolls back that group only and returns `nextGroup` for the script to resume after 30 seconds.
- Expired files fail a job with `SOURCE_NOT_FOUND` and change nothing; deadline about 2027-01-18 with the 29-day guard.
- Ordering with live jobs: reprocess jobs join the FIFO group's tail; jobs for one ISIN or trade date stay sequential.
- Details read: five statements in one transaction (the yield record and the guarantees; corrected at D-4b1), 5-second statement timeout. Position: no database, bounded by the copy.

### 6.3 Performance and capacity

- p95 ≤ 300 ms, p99 ≤ 800 ms on every route: list and facets add a few string fields to scan and two set checks; position is one `O(n)` pass at 10⁴ rows (no sort); details add one indexed read of a few rows. Proved by I-SCR-15b extended with position and name searches.
- Copy load ≤ 10 s: statement 1 adds about 10⁴ heap fetches for the short name and a few columns of `securities`; I-SCR-15a's seed carries every new field at worst-case length, gates unchanged (no seq scan, ≤ 10 s, ≤ 200 MiB, credit share).
- Memory: about 26 MB per copy at 10⁴ rows (LLD 20.9), well under 1,024 MB.
- Reprocess load: about 854 jobs (808 NSDL, 46 BSE), at most 10 at a time (worker concurrency), the same volume as the 2026-12-20 backfill; watched by `database-cpu-credits`. The BSE run may send up to `securitiesCountWithoutDetails` missing-detail requests, which the fetch service paces (at most two NSDL requests in flight, its decision 0005).
- Cost: one function invoked by hand, a few hundred kilobytes of new columns, about 850 extra canonical objects in the existing bucket; no always-on resource.

### 6.4 Security and data

- No person's name is sent: guarantor name, nature text and details only for `CORPORATE` and `GOVERNMENT` natures (allow-list, not deny-list); `GET /v1/securities/{isin}` does not expose guarantees (U-SCR-35, I-SCR-20).
- No person's name reaches the public job error routes `GET /v1/processing-jobs/{jobId}` and `GET /v1/processing-jobs/{jobId}/errors`: `nsdl-security-json-v5` marks `guaranteedBy`, `guaranteeNature` and `otherDetails` `withholdRawValue: true`, so their field errors are stored and sent without `rawValue` (`guaranteePercent` keeps it); the value stays only in the canonical file and `rejected_records`, which no public route reads (LLD 16; U-JSON-22, I-JSON-13).
- Logs never carry field values.
- New IAM: `source-reprocess` role with `sqs:SendMessage` on the processing queue, `rds-db:connect` as `processing_reprocess`, logs and network interfaces; no S3. New DB role with `SELECT, INSERT` on `ingestion_requests`, `SELECT, INSERT, UPDATE` on `outbox_events`, `SELECT` on summaries and `SELECT (isin, security_name, industry_basic)` on `securities`. The workflow uses the existing deploy role, which may already invoke the service's functions.
- Input validation: `industry` 20 × 256, `industryNotKnown` boolean, `taxTreatment` and `sharesListed` allow-lists, position parameters by the list's rules; reprocess payload strict, label `[a-z0-9-]{1,40}`.
- Data classification: public market and depository data; guarantor names of individuals are personal data held at rest in the encrypted database and in canonical S3 objects, as the raw NSDL files already are.
- No secret is added.

### 6.5 Compatibility and rollout

- Contract bumps deploy with no job of their dataset queued; earlier jobs are not rerun except through the reprocess.
- V16 additive; the previous release keeps working.
- Read OpenAPI 1.9.0 additive; the web's shape checks ignore unknown properties, so DPS deploys first; page tokens issued earlier stay valid.
- Rollback: revert a DPS PR (columns and table stay unused); revert the web PRs (placeholders return).

## 7. Test strategy

| AC / failure mode | Unit | Integration | Other |
|---|---|---|---|
| AC-1 NSDL fields, trimmed, no erasing | U-JSON-18, U-JSON-19, U-JSON-21, U-CON-06 | I-JSON-12 | golden real files |
| AC-2 guarantees, dedupe, all-null entry | U-JSON-20 | I-JSON-13, I-DB-08 | — |
| Privacy of job errors (guarantor raw values) | U-JSON-22 | I-JSON-13 | — |
| AC-3 `sc_name`, latest summary, on rows | U-CSV-14, U-SCR-32, U-SCR-40 | I-CSV-10, I-SCR-20 | real header fixture |
| AC-4 search | U-SCR-32 | I-SCR-15b (mix) | — |
| AC-5 industry filter, facet, row; old tokens | U-SCR-37 | I-SCR-20 | — |
| AC-9 tax treatment and listed-shares filters | U-SCR-36, U-SCR-40 | I-SCR-20 | web U-WEB-46 |
| AC-6 details fields, listed status, privacy, option rule and passed flag | U-SCR-33 to U-SCR-36 | I-SCR-20, I-READ-06 | web U-WEB-41, C-WEB-01/02 |
| AC-7 position | U-SCR-38, U-SCR-39 | I-SCR-21, I-OPS-05 | S-08 at release |
| AC-8 URL carries list query | — | — | web U-WEB-43, I-WEB-25 |
| AC-9 placeholders replaced | — | — | web U-WEB-40, U-WEB-42, I-WEB-24 |
| AC-10 reprocess identity, rerun, resume, internal | U-ADM-05 to U-ADM-09 | I-ADM-08, I-ADM-07e, I-OPS-07 | — |
| AC-11 after the owner's run | — | — | owner check at D-GATE (plan) |
| Expired files, newer job | U-ADM-05 | I-ADM-08 | — |
| Failed send after commit, lock timeout, database failure mid-batch | U-ADM-07 | I-ADM-08 | — |
| Migration, roles | — | I-DB-08 | — |
| Performance, memory | — | I-SCR-15a, I-SCR-15b (`load`) | — |

New IDs: DPS U-CON-06, U-CSV-14, U-JSON-18 to U-JSON-22, U-ADM-05 to U-ADM-09, U-SCR-32 to U-SCR-40, I-DB-08, I-ADM-07e, I-ADM-08, I-CSV-10, I-JSON-12, I-JSON-13, I-SCR-20, I-SCR-21, I-OPS-07, S-08; web U-WEB-40 to U-WEB-46, I-WEB-24 to I-WEB-26. Golden inputs are sanitised copies of real NSDL files and the real bhavcopy header.

## 8. Rollout and merge order

Task IDs below are the HLD's; the task DAG splits D-1, D-3, D-4a and D-4b into PR-sized tasks (plan, "Task DAG"). Every implementation task updates `docs/plans/implementation-status.md` in its own PR. Every merge to `main` deploys, in both repositories (DPS `deploy.yml`: build and package, then apply `infra/application`, then migrate the database and promote the live aliases, then activate the API, queue and schedules; smoke S-01, S-02, S-06 to S-08 follows; web `deploy.yml`: CI, Terraform, upload, S-WEB-01). `bond-yield` is merged and deployed, so no task of this feature waits for it:

1. **D-0** design documents (this PR), rebased onto `main` at `a67a76d` (`bond-yield` merged). Deploys nothing new.
2. **D-1** V16 and NSDL contract v5 (with real-file golden fixtures and the withheld raw values). V16 follows V15 (`bond-yield`'s migration, merged and deployed 2026-12-22; Flyway runs without `outOfOrder`, so V16 is the next free number). Merges when no NSDL job is queued. From its deploy, new NSDL jobs store the fields.
3. **D-2** BSE contract v3 and the real-header fixture. Merge when no BSE job is queued (not between 20:00 and the bhavcopy's processing).
4. **D-3** reprocess: `ReadmitStoredJobs`, refetch list, `SourceReprocessHandler`, function, role, workflow and script. Deploy adds the function without a trigger.
5. **D-RUN** (owner, before 2027-01-18): "Reprocess sources" for BSE then NSDL, then the list-refetch mode and the paced forced NSDL runs at the fetch service. Agents never run it.
6. **D-4a** screener domain: row fields, matcher and facets for search, industry, tax treatment and listed shares, `OptionDates`, `OptionTerms`, `Guarantor`, `BondPosition`. Rebases onto `bond-yield`'s merged D-4 (read OpenAPI 1.8.0, `ytm` on the row types it edits). Unused by any route; deploys unchanged behaviour.
7. **D-4b** screener wiring and read OpenAPI 1.9.0, on top of 1.8.0. The web's sync copies DPS `origin/main`; its W-1 for 1.8.0 has merged (2026-12-22), so the owner's hold on the page-data API (2026-12-21) is lifted and 1.9.0 is unblocked. Contents: copy and details reads, parser, controller, position route, responses, Terraform route, throttle and two alarms, S-08. One release serves every 1.9.0 addition, so the document changes once. May merge before D-RUN: until then the new fields are `null` (and the derived values `NOT_KNOWN`) for bonds not yet reprocessed.
8. **D-GATE** (manual): D-4b deployed, smoke green, D-RUN done, a live `GET https://bonds.kagent.app/v1/screener/bonds/{isin}` shows `names` and a live position call answers.
9. **W-1** resync to 1.9.0 (the web is at 1.8.0 since its yield W-1); **W-2** fields, the three filters, row short name and the option flag beside the yield, in the places the yield feature changed (the list's YTM column and the YTM key figure first on the bond page); **W-3** Previous and Next with the list query in the URL.
10. **D-5** close the plan.

**If D-1 slips.** D-1 to D-RUN must finish before about 2027-01-18. If D-1 has not merged and deployed by 2027-01-08, the owner chooses that day to take the full NSDL refetch:

- **Full NSDL refetch:** D-1 waits; the stored files expire, the reprocess is not run for NSDL, and every universe ISIN (about 1,700) is refetched with forced NSDL runs at the fetch service's pace after D-1 deploys (the refetch list then lists them all). Stored bhavcopies expire too, so a bond's short name arrives only with a bhavcopy processed after D-2. That assumes the fetch service's daily bhavcopy schedule is running. It was reported off on 2026-12-21, so the owner checks it on 2027-01-08. While it is off, no short name arrives unless the owner submits manual bhavcopy runs.

No feature flag. Rollback: revert the DPS PR (data stays, unused); revert the web PRs.

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| Files expire before the run (about 2027-01-19) | Deadline in the plan and runbook; 29-day guard; failing jobs change nothing; refetch list covers what is lost; V15 is merged and deployed, so D-1 takes V16 now; the full refetch is the fallback if D-1 slips past 2027-01-08 |
| Reprocess re-applies older data after newer | Skip any group with a later non-failed job; selection under the admission lock |
| A failed reprocess job is never retried | `PREVIOUSLY_FAILED` counted apart; runbook: rerun with a new label after the 22:00 IST sweep |
| A failed send leaves a job waiting, with every later job of its group (live ones included) behind it, and the sweep fails them all | The batch stops at once (`SEND_FAILED`); the next invocation with the label delivers the group's pending events first (catch-up); runbook: rerun before 22:00 IST, otherwise find the swept jobs in the sweeper's log and resubmit them; `OldestPendingOutboxAge` alarm; I-ADM-08 covers a live job queued behind the unsent event |
| Reprocess burst trips the stuck-job rule, exhausts CPU credits or bursts NSDL requests | Worker concurrency 10 as on 2026-12-20; run away from 20:00–22:00 IST; `database-cpu-credits` alarm; read `securitiesCountWithoutDetails` first; the fetch service paces NSDL |
| A person's name leaks through the details | Allow-list on nature; name, nature and details withheld otherwise; body-wide test (U-SCR-35); four guarantees without a nature lose their text (tech debt) |
| A person's name leaks through the job error routes | `withholdRawValue` on the three guarantee text fields; route test (I-JSON-13) |
| Option text has dates of other meaning | Only the deadline text is read, one distinct date or none; golden tests from every profiled text |
| NSDL keeps serving bot pages to the refetch | Owner paces runs (fetch decision 0005); the bonds keep their current data meanwhile |
| Stale values when NSDL removes a guarantee or former name | Tech debt (append-only, requirement default) |
| Merge conflicts with the merged `bond-yield` changes in the same files | Each task rebases onto `main`; numbers verified free after the 2026-12-22 rebase (V16, 0022+, 1.9.0, web 0018+) |
| Copy memory or load time grows | I-SCR-15a seed at worst-case lengths with unchanged gates |

Open questions: none. Readings recorded for G2:

- The requirement assumed a new cross-service permission for the reprocess; none is needed (section 5).
- C8's "first call or put date" is served as `redemption.callOption.firstDate` (and `putOption`) derived when the response is written rather than stored columns (section 5). The requirement's C8 and `bond-yield`'s HLD say `bond-yield` shows "callable on D"; this design gives that flag to this feature's W-2 (section 4.3), and `bond-yield`'s HLD line is to be corrected on its branch.
- The requirement counts 27 finest industry values; the profiled files have 26 distinct values plus 7 files without one, which is the "not known" bucket.
- AC-9 (owner answer of 2026-12-21): the "needs data" entries become the industry, tax treatment and listed-shares filters; subscription status is on the bond page only.
