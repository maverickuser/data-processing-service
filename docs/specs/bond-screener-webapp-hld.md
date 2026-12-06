# Bond Screener webapp — high-level design

Status: approved at G2 and G3 (2026-11-28), revised twice at G2 review and once at G3 review · Requirement: [requirement.md](../plans/completed/bond-screener-webapp/requirement.md) (with its G2 amendments) · Plan: [bond-screener-webapp.md](../plans/completed/bond-screener-webapp.md) · Decision: [0011](../decisions/0011-live-screener-read-api.md)

This document is authoritative for the cross-repository design of the feature. Each repository's LLD is authoritative for its internals: this repository's [LLD sections 20.6–20.11](structured-file-processing-lld.md#206-screener-universe-and-derived-attributes), and the webapp's [bond-screener-web LLD](https://github.com/maverickuser/bond-screener-web/blob/main/docs/specs/bond-screener-web-lld.md).

data-processing-service is the lead repository. It owns the data, every screening rule, the in-memory screener copy, the origin secret and the public contract. The webapp renders that contract and owns the edge (CloudFront) through which browsers reach it.

## 1. Problem and goals

Retail investors need to find Indian corporate bonds and NCDs by rating, coupon, maturity, issuer and structure. The data is already in data-processing-service (DPS) but is only readable one ISIN at a time. The goal is a public, read-only screener at `https://bonds.kagent.app`, modelled on the reference design, that shows what DPS holds, at most about an hour old (prices change once a day).

- G-1: With no filters the first page holds the 50 best-rated bonds in the agreed order, and every filter, sort and page is answered by the server (AC-1, AC-3, AC-10).
- G-2: The universe is bonds with a BSE daily market summary in the 12 months before the dataset's latest trade date; matured bonds are hidden unless asked for (AC-2).
- G-3: Chip counts, histograms, totals, % rated A or better and issuer count come from one facets call. They are computed from the same copy as the list, so they agree with it (AC-4, AC-9).
- G-4: All v1 filters, presets, columns, grouping and row details work from existing fields only. Fields with no source show "needs data" or "Not on record", and yield is absent (AC-5 to AC-8, AC-11 to AC-13).
- G-5: The webapp is a static thin client that shows stale data, empty results and errors honestly, survives reloads and shared links, and is responsive and accessible (AC-14 to AC-20).

## 2. Non-goals

- Yield (YTM) and XIRR.
- NSDL contract v5 fields and NSE data.
- Backfill or refresh of security details.
- Authentication.
- Any change to ingestion jobs, processing contracts or data-fetch-service.
- Any table, view or job that stores screener rows. The in-memory copy is neither stored nor shared.
- A network change in cloud-platform-network.
- AWS WAF in v1 (deferred).
- Alarm notifications in the pilot.

## 3. Context

- **Read API today.** DPS serves six public, unauthenticated `GET` endpoints from one read Lambda function behind the API Gateway HTTP API at `processing.kagent.app` ([LLD 20](structured-file-processing-lld.md#20-read-apis), [23.1–23.2](structured-file-processing-lld.md#231-functions)).
- **Read function.** 1,024 MB, arm64, SnapStart, reserved concurrency 10, and one database connection per execution environment ([23.5](structured-file-processing-lld.md#235-database-connections)). It logs in as `processing_reader`, which is read-only with a 10-second `statement_timeout`.
- **Its IAM role and network.** No AWS permission beyond logs and network interfaces; no SSM endpoint in its subnets.
- **Lambda execution.** Each execution environment serves one invocation at a time, and there are no background threads (AGENTS.md).
- **Throttle.** Public read routes share the stage's default throttle of 20 requests per second, burst 40.
- **Data.** What the screener needs already exists: securities, daily market summaries, append-only ratings with the read-time current-rating rule ([13.6](structured-file-processing-lld.md#136-append-only-collections)), and cash flows from both NSDL lists.
- **Schedules.** Scheduled invocations use EventBridge rules with a Lambda permission each (`infra/application/schedules.tf`).
- **Logs and metrics.** Logs are JSON lines; metrics are CloudWatch EMF in `BondPlatform/DataProcessing` ([23.8](structured-file-processing-lld.md#238-logs-and-metrics)). Alarms notify one SNS topic that has no subscriber.
- **Terraform roots.** `infra/application` reads `infra/persistent`'s outputs, and `infra/persistent` survives application teardown.
- **Webapp repository.** `bond-screener-web` is new and holds only a README.

## 4. Design

### 4.1 Components and responsibilities

| Repository | Package / module | Responsibility | New or changed |
|---|---|---|---|
| DPS | `screener/domain` | Value types and allow-lists. Comparators. `Notch`, `ScreenerRowBuilder` (all derivations, pure), and `ScreenerCopy` (the in-memory rows). Paging and groups over those rows (`ScreenerPage`, `IssuerGroup`), and facets over those rows (`ScreenerFacets.of`). Group key, page position, accepted origin secrets | New feature package |
| DPS | `screener/application` | `ScreenerCopyHolder` (one-hour copy, reload inside an invocation; the warm-up reloads at 55 minutes). Use cases `ListScreenerBonds`, `GetScreenerFacets`, `ScreenerWarmUp`. Port `ScreenerSource` | New |
| DPS | `screener/adapter/persistence` | `JdbcScreenerSource`: three read-only load statements in one transaction | New |
| DPS | `screener/adapter/web` | `ScreenerOriginFilter` (first check), `ScreenerController`, strict parsing, `ScreenerRequestObserver` | New |
| DPS | `lambda` | `ReadApiHandler`: warm-up events to `ScreenerWarmUp`, everything else to the API Gateway proxy | New |
| DPS | `shared` | `Metric` gains three metrics; `ProblemType` gains `FORBIDDEN` | Changed |
| DPS | `db/migration` V12–V14 | Three concurrent indexes, one per script; the migration function fails on an invalid index | New migrations |
| DPS | `infra/persistent` | Origin secret generations, SSM `SecureString` parameter, sensitive output | Changed |
| DPS | `infra/application` | Two read routes with throttles of 10/20, `ReadApiHandler`, `SCREENER_ORIGIN_SECRETS`, warm-up rule, five alarms | Changed |
| DPS | Read OpenAPI | 1.0.0 → 1.1.0, two operations, additive | Proposal now, file at implementation |
| bond-screener-web | `src/*` | React + TypeScript + Vite single-page app: URL state, canonical query strings, a same-origin API client with debounce, abort and jittered retries, and the UI | New repository |
| bond-screener-web | `infra/application` | Private S3 with OAC. CloudFront with a site behaviour and a `/v1/screener/*` behaviour to `processing.kagent.app` that sends the origin header. ACM in us-east-1, Route 53 alias, CloudFront 5xx alarm | New |
| bond-screener-web | `.github/workflows` | `ci.yml` without credentials; `deploy.yml` with OIDC, inactive until the secrets exist | New |

### 4.2 Data flow

```mermaid
sequenceDiagram
  autonumber
  actor U as Browser
  participant CF as CloudFront bonds.kagent.app
  participant AG as API Gateway processing.kagent.app
  participant L as Read Lambda environment (holds the screener copy)
  participant DB as RDS as processing_reader
  participant EB as EventBridge rule (every 5 min)
  U->>CF: GET / and hashed assets (from S3 via OAC)
  Note over U: filter change: URL updated, canonical query, 250 ms debounce
  par
    U->>CF: GET /v1/screener/bonds?canonical
  and
    U->>CF: GET /v1/screener/facets?canonical
  end
  alt edge cache hit (60 s, full query string)
    CF-->>U: 200 from cache
  else miss
    CF->>AG: request + X-Screener-Origin-Secret
    alt route throttle exceeded (10 rps, burst 20 per route)
      AG-->>U: 429 (not cached); client retries 1/2/4 s full jitter
    else routed
      AG->>L: AWS_PROXY via ReadApiHandler
      L->>L: origin secret check first (403 + no-store), then allow-lists and caps (400)
      alt copy missing or older than 60 min (warm-up: 55 min)
        L->>DB: 3 read-only statements, one REPEATABLE READ transaction
        alt load fails or times out (10 s)
          L-->>U: 503 + Retry-After (not cached)
        else loaded
          DB-->>L: about 10^4 rows; build copy in memory
        end
      end
      L->>L: filter, sort, page, group or count in memory
      L-->>CF: 200, public, max-age=60
      CF-->>U: 200 (stored for other visitors)
      L->>L: log and EMF (Refreshed true or false)
    end
  end
  EB->>L: {"screenerWarmUp": true} (direct invoke, no HTTP)
  L->>DB: load only if copy missing or stale
```

Infinite scroll repeats the bonds call with `nextToken`; expanding an issuer group calls bonds with `group`; typing in the issuer search calls facets only. A direct caller without the header gets `403`, with no copy or database work.

### 4.3 Interfaces and contracts

| Interface | Producer | Consumer | Version | Compatibility |
|---|---|---|---|---|
| `GET /v1/screener/bonds` | DPS read function | Webapp, through its CloudFront | Read OpenAPI 1.1.0 | Additive; the existing six endpoints are unchanged |
| `GET /v1/screener/facets` | DPS read function | Webapp, through its CloudFront | Read OpenAPI 1.1.0 | Additive |
| Warm-up event `{"screenerWarmUp": true}` | DPS EventBridge rule | DPS read function (`ReadApiHandler`) | Internal | Any other event goes to the API Gateway proxy as today |
| Origin secret: SSM parameter `/data-processing-service/screener-origin-secret` | DPS `infra/persistent` | Webapp Terraform; CloudFront header `X-Screener-Origin-Secret` | Generations `["1"]`, then `["1","2"]` during rotation | Two accepted values during rotation |
| Copy of the read OpenAPI 1.1.0 | DPS `main` | Webapp types and fixtures | Byte-for-byte with provenance | Re-synced after any change |

Contract summary (full schemas: [LLD 20.7–20.8](structured-file-processing-lld.md#207-screener-bond-list), [read OpenAPI 1.1.0](data-processing-service-read-openapi.yaml)):

- **Filters** (both endpoints):
  - free text: `q` (≤ 64);
  - `issuer` (≤ 20 values, each ≤ 256);
  - allow-listed enums: `ratingGrade` (the lead grade), `ratingAgency` (rated by any selected agency), `issuerType`, `security`, `seniority`, `interestFrequency`, `structure`;
  - ranges: `couponMin`/`couponMax` (0–16, step 0.25), `maturityMinYears`/`maturityMaxYears` (0–10, step 0.25);
  - flags: `includeMatured`, `hideDefaults`.
- **Bonds** adds `sort`, `order`, `volumePeriod`, `groupBy=issuer`, `group` and `pageToken`. It returns 50 rows per page.
  - Each row carries `rating` (the lead rating, chosen by agency preference), `ratings[]` (every agency's current rating) and `defaultOnRecord` (any agency's current rating is D); group rows carry `defaultOnRecordCount`.
  - `hideDefaults` excludes recorded defaults, even when the lead rating is not D.
  - It also carries `incomePerLakhFaceValuePerYear`, which is null for part-repayment bonds.
- **Facets** adds `issuerSearch`. It returns totals, per-chip counts (agency counts may add up to more than the total), issuers, two histograms and `latestTradeDate`.
- **Problems.** `403` (origin check), `400`, `500` and `503` are RFC 9457 problems with `no-store`.

### 4.4 Data and state

- **Database.** No new table, column, view or job. Migrations V12–V14 add three indexes concurrently, one per script ([LLD 22.1](structured-file-processing-lld.md#221-securities_data)).
- **The copy** ([LLD 20.9](structured-file-processing-lld.md#209-screener-copy-loading-refresh-and-performance)). Each read-function execution environment holds at most one, in memory:
  - about 10⁴ rows, estimated at about 20 MB;
  - built after SnapStart restore, never in the snapshot;
  - replaced when older than 60 minutes (by the warm-up at 55 minutes);
  - lost with the environment.
- **Freshness.** Up to 60 minutes from the copy, plus up to 60 seconds at the edge. This is the agreed reading of "use what is present" (G2 review). The owner chose one hour because prices change once a day (BSE bhavcopy, Monday to Friday around 20:00 IST) and NSDL details arrive gradually. For up to an hour after midnight IST a copy may still apply the previous day's "today".
- **Origin secret.** Up to two generations in `infra/persistent` state. The newest is in SSM. All of them are in the read function's environment and in the webapp's Terraform state.
- **Webapp.** It stores only preferences in `localStorage`; filters live in the URL. The site bucket holds only rebuildable output.

## 5. Alternatives considered

**Static JSON snapshot on S3.** Needs a rebuild job and storage; both are excluded.

**Materialized view or derived table.** A stored derivation populated by a job; excluded.

**One live SQL statement per request (the first G2 design).** Reversed at the second G2 review.

- Database CPU grew with request traffic. On a burstable `db.t4g.micro` that left no sustainable headroom at the throttle.
- It needed four indexes and a keyset tuple in SQL.

The in-memory copy makes database load depend on execution environments: about one load per environment per hour (at most about 10 an hour plus one per new environment), however many requests arrive. It moves every derivation into unit-testable Java, and serves facets and the list from one moment.

The G1 objection to an in-memory cache was its change-detection probe across five tables. That objection disappears with a fixed one-hour lifetime.

**Per-environment copy refreshed by a background timer.** Not allowed: no background threads in this service. The refresh runs inside the invocation that finds the copy stale.

**A shared cache service (ElastiCache) or a copy in S3.** Would remove per-environment loads. But it adds infrastructure, network endpoints (a cloud-platform-network change) and a stored derivation, all out of scope.

**Client-side filtering over the full list.** Breaks AC-3.

**Cross-origin calls with CORS (the G1 design).** Rejected at G2 review in favour of the same-origin CloudFront behaviour.

- The shared edge cache keyed on the canonical query string serves popular views to everyone.
- The origin secret makes CloudFront the only caller the screener answers with data.
- The CSP shrinks to `connect-src 'self'`.

**AWS WAF per-IP rate limit.** WAF cannot be attached to an HTTP API. On the CloudFront distribution it is possible, but the owner deferred it for the pilot.

- It is one Terraform change on the existing distribution: a web ACL in us-east-1 with a rate-based rule scoped to `/v1/screener/*`.
- Estimated at about $6 a month plus about $0.60 per million requests, from AWS list prices as known at design time.

**Warm-up through EventBridge Scheduler with its own IAM role.** The owner's suggested option. This design uses an EventBridge rule plus a Lambda permission instead, the pattern `schedules.tf` already uses for both scheduled functions. The behaviour is the same: a direct invoke with a constant payload, without HTTP or the secret.

**Warm-up as a synthetic API Gateway event through the HTTP layer.** It would need the origin secret in the schedule and would run the web stack for no reason. A small dedicated handler branch is simpler.

**Reading the origin secret from SSM at runtime.** The read function has no SSM permission or endpoint. Encrypted environment variables keep the role and the network unchanged.

**A separate screener Lambda function.** It would add connections and loads against the database budget, plus a second role.

**An API key in the webapp.** A key in browser JavaScript is not a secret.

## 6. Non-functional design

### 6.1 Observability

**Logging:**
- `Screener request served` per request, with `route`, `status`, `outcome` (`SUCCESS`, `FORBIDDEN`, `CLIENT_ERROR`, `SERVER_ERROR`), `refreshed`, `durationMs`, `pageSize`, `activeFilterGroups`, `mode` and `sort`.
- `Screener copy loaded` and `Screener copy load failed`, with `trigger` (`request` or `warmUp`).
- `Screener warm-up`.
- Never logged: values, query text, issuer names, ISINs, tokens, the origin header, or IP addresses.
- Explicit exception: the existing API Gateway access log keeps `sourceIp` for 30 days on every route. Through CloudFront this is an edge address. Without WAF it is the only per-client evidence.
- Details: [LLD 20.10](structured-file-processing-lld.md#2010-screener-access-caching-warm-up-and-observability).

**Metrics:**
- `ScreenerRequest` (Count; `Route`, `Outcome`).
- `ScreenerLatency` (Milliseconds; `Route`, `Refreshed`).
- `ScreenerCopyLoad` (Milliseconds; `Trigger`).
- CloudFront's default metrics.

**Tracing:** none exists; correlation is through `correlationId` and the API Gateway `requestId`.

**Alarms:** no notifications for this pilot. `alert_email` stays unset in both repositories, an accepted risk and tech debt, and no rollout step depends on it. There are **5 alarms in DPS** and **1 in the webapp**:
- DPS: `screener-bonds-latency` and `screener-facets-latency` (p95 of `Refreshed=false` above 300 ms in 3 of 5 minutes).
- DPS: `screener-bonds-5xx` and `screener-facets-5xx` (5xx above 1% for 5 minutes).
- DPS: `database-cpu-credits` (`CPUCreditBalance` below 50 for 15 minutes).
- Webapp: CloudFront `5xxErrorRate` above 1% for 5 of 5 minutes.

**Runbooks:** LLD 20.10 and webapp LLD §9.4.

### 6.2 Reliability

**Timeouts:**
- 10 s per load statement; a failed or timed-out load returns `503` with `Retry-After`.
- Lambda and integration: 29 s.
- CloudFront origin read: 30 s.
- Client: 10 s per call.

**Retries:**
- The server never retries.
- The client retries only `429` and `503`, three times with full jitter on 1, 2 and 4 s, and a network error once.

**Error caching:** TTL 0 for `403` and every `5xx`, plus `no-store` on problems.

**Copy rules:**
- A stale copy is never served beyond its 60 minutes; the next request reloads.
- A copy is immutable, so a request reads one consistent moment.
- No two refreshes of one copy can race, because one environment runs one invocation at a time.

**Paging:** keyset over each serving copy. Across environments or refreshes, unchanged rows neither repeat nor shift; changed rows can.

### 6.3 Performance and capacity

**Target:**
- p95 ≤ 300 ms and p99 ≤ 800 ms per route for requests served from the copy.
- A request that reloads the copy is measured separately (`Refreshed=true`) and is expected to take seconds.
- Agreed at G2 review: the targets apply to copy-served requests only. With the warm-up reloading at 55 minutes, only the first request of an environment the warm-up does not keep pays a load.

**Proof, `I-SCR-15a` and `I-SCR-15b`** (10,000 securities, 2.5 million summaries, Postgres limited to 2 CPU / 1 GiB; JUnit tag `load`, run by the `test-load` Makefile target and a separate CI job, not by `make test-integration`):
- `I-SCR-15a`, one load: wall time, database CPU-seconds and retained heap. A load must stay under 10 s and scan nothing sequentially. It runs in the loader PR, as a gate before the code that serves from the copy.
- `I-SCR-15b`, in-memory p95/p99, reported separately for bonds and facets, with 10% facets-only traffic. It runs after the controller and request observer exist, as a gate before the routes PR.
- Each run records the CI runner's size with its numbers.
- The earlier `sort=volume` fallback is no longer needed: every sort costs the same in memory.

**Credit model:**
- About one load per environment per hour; reserved concurrency caps environments at 10, so about 10 loads an hour plus one per new environment.
- Hourly cost = loads × 2 × measured CPU-seconds per load, against a baseline of 0.2 × 3,600 = 720 CPU-seconds an hour (`db.t4g.micro`; factor 2 because CI is not Graviton).
- `I-SCR-15a` prints the share of the baseline; above half, implementation stops for the owner. The `CPUCreditBalance` alarm watches production.

**Throughput:**
- Each screener route: 10 per second, burst 20. The stage stays 20/40. Reserved concurrency 10 is the next limit.
- Accepted risk: a saturated screener can make the other read routes see `429`s.
- The shared edge cache absorbs repeated queries.
- Each filter change sends at most two calls.

**Warm-up:** every 5 minutes; it reloads its environment's copy once older than 55 minutes, so visitors to that environment never wait for a load. Not guaranteed, one environment only.

**Memory:** 1,024 MB unchanged. The copy is estimated at about 20 MB (40 MB during a refresh); `I-SCR-15a` measures it, and above 200 MB the setting is revisited.

**Cost:**
- DPS: five alarms, one SSM standard parameter, and one EventBridge rule firing every 5 minutes.
- Webapp: S3, CloudFront with two behaviours, ACM, Route 53 and SNS.
- Traffic-dependent charges are `pending`.
- Deferred WAF: about $6 a month plus about $0.60 per million requests.

**Page:** JS ≤ 200 KB gzipped; FCP checked in the lab only.

### 6.4 Security and data

**Protection, in order:**
1. CloudFront's shared cache.
2. The origin secret: only CloudFront gets data.
3. The per-route throttles, the backstop.
4. Input allow-lists and caps.
5. In-memory serving: request volume never reaches the database.

Caching in browsers is not a control by itself.

**Accepted residual risks (no per-IP limit in v1):**
- A scraper that varies its query strings bypasses the cache and is limited only by the route throttles.
- Direct callers get `403` but use up the route throttles.
- The secret sits in both Terraform states and the Lambda environment.

**IAM:**
- DPS read function: unchanged.
- DPS deploy role: must manage the SSM parameter (`pending` verification).
- Warm-up: an `aws_lambda_permission` for `events.amazonaws.com`, scoped to the rule.
- Webapp deploy role: `ssm:GetParameter` on that parameter.
- OAC bucket policy limited to the distribution.

**Webapp headers:** strict CSP with `connect-src 'self'`, HSTS, `nosniff`, `Referrer-Policy: no-referrer`.

**Data classification:**
- Public market and reference data; no PII.
- The origin secret is confidential: never logged, never in the repository, never sent to browsers.

### 6.5 Compatibility and rollout

- Read OpenAPI goes 1.0.0 → 1.1.0, additive. V12–V14 are additive. No ingestion, contract or event change.
- New settings: `SCREENER_ORIGIN_SECRETS` (generated), `screener_origin_secret_generations` (`["1"]`), the copy lifetime (60 minutes; 55 for the warm-up) and the warm-up schedule (5 minutes).
- Webapp settings: `hosted_zone_id`, the deploy role and the parameter name.

### 6.6 Quality gates

- DPS: `make coverage-check` (> 95%), `make lint` (ArchUnit with the new package), `make check-contracts`, `make check-docs`, `make check-infra`.
- Webapp: the same contract, specified in its LLD.

## 7. Test strategy

| Acceptance criterion / failure mode | DPS | Webapp |
|---|---|---|
| AC-1, AC-10: order and directions; unknowns last; a keyset walk under all 12 combinations, including across a refresh | Unit (`U-SCR-03`, `U-SCR-04`), integration | Unit, Playwright |
| AC-2: universe and matured | Integration | — |
| AC-3: server-side filters, pages, cursor; canonical query strings | Unit, integration | Unit, Playwright |
| AC-4, AC-9: facets and totals from the same copy; agency counts can exceed the total | Integration | Unit (UI copy), Playwright |
| AC-5: notch, lead rating by agency preference, rated-by filter, default on record from any agency, frequency, structure, types | Unit (`U-SCR-12`–`U-SCR-14`), integration | Unit (labels) |
| AC-6 to AC-8, AC-11 to AC-13: presets, needs data, no yield, groups, income, detail with all ratings | Integration, contract | Unit, Playwright |
| AC-14 to AC-20 | — | Unit, Playwright |
| Copy: 60-minute and 55-minute boundaries, reload in an invocation, failed load → 503, warm-up, SnapStart | Unit (`U-SCR-15`), integration (`I-SCR-14`) | — |
| Origin check first, 403 no-store, rotation | Unit, integration, smoke | Terraform test |
| 429, 503, network error, jittered retries | Integration | Unit, Playwright |
| Edge caching | — | Terraform test, smoke |
| Concurrent migrations, invalid index, repair mode | Integration (`I-DB-05`, `I-DB-06`, `I-DB-07`) | — |
| Logs, metrics, five alarms, throttles, warm-up rule, triggers created only after promotion | Unit, Terraform test (`I-ADM-07a`–`I-ADM-07c`) | Terraform test |
| Load time, credits, memory; in-memory latency | `I-SCR-15a`; `I-SCR-15b` | Bundle budget, lab FCP |
| Contract | `I-READ-06` | Fixtures against the copied OpenAPI |
| Deployed | S-06, S-07 | S-WEB-01, once deploys are active |

New test-case IDs:
- DPS ([testing strategy](../engineering/testing-strategy.md)): `U-SCR-01`…`U-SCR-16`, `I-SCR-01`…`I-SCR-14`, `I-SCR-15a`, `I-SCR-15b`, `I-DB-05`…`I-DB-07`, `I-ADM-07a`…`I-ADM-07c`, `S-06`, `S-07`; extended `I-READ-06`, `I-OPS-05`.
- Webapp ([its testing strategy](https://github.com/maverickuser/bond-screener-web/blob/main/docs/engineering/testing-strategy.md)): `U-WEB-01`…`U-WEB-20`, `C-WEB-01`…`C-WEB-02`, `I-WEB-01`…`I-WEB-14`, `I-INF-01`…`I-INF-06`, `S-WEB-01`.

## 8. Rollout and merge order

Every DPS merge commit carries `[skip ci]`, so no merge deploys (the owner's choice). Each DPS PR is still built to be safe to deploy on its own. The task DAG is in the lead plan's `tasks.json`.

| Order | Repository and change | What the merge triggers |
|---|---|---|
| 1 | DPS design (`docs/bond-screener-webapp`) and webapp design (`docs/bond-screener-web-design`) | DPS: nothing (`[skip ci]`). Webapp: nothing (no workflows yet) |
| 2 | DPS: V12–V14 (`IF NOT EXISTS`, no transactional advisory lock), the invalid-index check and the migration function's repair mode | Nothing (`[skip ci]`) |
| 2 | DPS: origin secret in `infra/persistent`, and `SCREENER_ORIGIN_SECRETS` on the read function (unused until the origin check exists) | Nothing. A later deploy needs the deploy role's SSM permissions |
| 3 | DPS, unreachable code in parallel stacks: <ul><li>domain derivations;</li><li>the loader with the `I-SCR-15a` gate, then the copy holder and `ReadApiHandler`;</li><li>filters, paging, facets and the query parser;</li><li>the origin check;</li><li>then the use cases, controller and request observer, and the `I-SCR-15b` gate</li></ul> | Nothing (`[skip ci]`) |
| 4 | DPS: routes with throttles, warm-up rule, five alarms, OpenAPI 1.1.0, triggers created only after promotion | Nothing (`[skip ci]`) |
| 5 | **User: one bundled DPS deploy** (`deploy.yml` by hand, after granting the SSM permissions) | In order: persistent apply (passwords, parameter); application apply with the screener triggers off; migrate (three concurrent indexes); alias promotion (the read function now runs `ReadApiHandler`); final apply that creates the screener routes and the warm-up target. The routes answer `403` without the CloudFront header. S-06 and S-07 run |
| 6 | Webapp: bootstrap, domain, state, UI and API client in parallel with DPS; the OpenAPI copy after row 4; Terraform after DPS's origin-secret PR; gated `deploy.yml` | CI only; the deploy gate does nothing while the secrets are absent |
| 7 | User, after row 5: webapp OIDC role (with `ssm:GetParameter`) and the secrets | The next push or a manual run deploys the site; S-WEB-01 runs end to end |

There are no feature flags, and alarm notifications are not a precondition. Rollback:
- **DPS, screener only.** A revert PR of the routes PR, deployed by the user, removes the routes, the warm-up and the alarms. The existing read routes are untouched.
- **DPS, read function misbehaving.** Then also revert the handler switch, which restores `ApiGatewayHandler`. The screener code stays unreachable.
- **Never rolled back.** The indexes and the parameter are additive and stay.
- **Webapp.** Redeploy an earlier ref. Without the DPS routes it shows its error state.

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| The first request of a new environment waits for a load (seconds) | Warm-up keeps one environment loaded (reload at 55 minutes); loads happen about once per environment per hour; `Refreshed` dimension and `ScreenerCopyLoad` metric; `I-SCR-15a` measures load time |
| Loads drain database CPU credits (about 10 an hour, plus new environments) | Credit model in `I-SCR-15a` against the worst case; `CPUCreditBalance` alarm; options at the gate: longer lifetime, lower reserved concurrency |
| The copy outgrows memory | Estimated at about 20 MB; `I-SCR-15a` measures it; revisit above 200 MB |
| Different environments hold copies up to 60 minutes apart, so consecutive pages or a list and its facets can come from different copies | Accepted and documented; within one copy they always agree; changed rows may repeat or be skipped across pages |
| A saturated screener (10 + 10 rps) makes the other read routes see `429`s | Accepted risk; reserved concurrency 10 is the next limit |
| No per-IP limit in v1 (WAF deferred) | Accepted residual risk: a scraper varying query strings bypasses the cache; the route throttles are the backstop; WAF is one later change |
| Direct callers bypass CloudFront | Accepted: `403` before any copy or database work, counted as `FORBIDDEN` |
| Origin secret exposure (two Terraform states, Lambda environment) | Accepted; private state buckets; rotation runbook |
| Warm-up keeps one environment only and is not guaranteed | Accepted limit |
| The deploy role may lack SSM permissions | The user grants them before the bundled deploy (row 5); merging is safe, deploying fails at the persistent apply without them |
| A concurrent index build fails or hangs | No transactional advisory lock (`I-DB-05`, with a hard timeout); the invalid-index check stops the deploy (`I-DB-06`); the migration function's repair mode, run through the deploy workflow (`I-DB-07`) |
| Close prices may mix conventions | Owner decision at G3 review: `close_price` is per bond (contract and fixture, DPS LLD 20.6); a normalisation rule comes first if production shows otherwise |
| Agency preference can hide a lower rating from another agency | The owner chose agency preference; the row detail lists every agency's rating; any agency's D makes the bond a recorded default (tag, `hideDefaults`), so a CRISIL AAA bond with ICRA D shows AAA with "Default on record" |
| A one-hour copy shows NSDL details and new ratings up to an hour late | Accepted by the owner: prices change once a day |
| No alarm notifications; lab FCP only | Accepted for the pilot |

Open questions: none. The G2 review settled the access-log question (`sourceIp` kept as an explicit exception) and the latency question (targets apply to copy-served requests; reloading requests are reported separately).
