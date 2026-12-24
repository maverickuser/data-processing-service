# 0011 — Screener read endpoints for the bond screener webapp, served from an in-memory copy

Date: 2026-11-28 (revised twice at G2 review and once at G3 review, the same day; G2 and G3 of the [bond-screener-webapp plan](../plans/completed/bond-screener-webapp.md) approved 2026-11-28)
Status: accepted; its copy refresh by age alone is amended by [decision 0033](0033-reload-screener-copies-after-recompute.md)

## Context

The owner approved, at G1 on 2026-11-28, a public bond screener at `https://bonds.kagent.app` ([requirement](../plans/completed/bond-screener-webapp/requirement.md), [HLD](../specs/bond-screener-webapp-hld.md)). It must filter, sort, page and count bonds on the server, from the data this service holds, with no snapshot, rebuild job or derived table. The read API serves one ISIN at a time and cannot list, filter or count securities by their attributes.

The G2 review changed the design twice. Each change is recorded in the requirement as "Amended at G2 review".

- **First revision.** It made the path same-origin through CloudFront, added the origin secret and per-route throttles, deferred WAF, and changed the interest frequency, the income field, the migrations and the alarms.
- **Second revision.** It reversed the data access: one SQL statement per request becomes an in-memory copy. It also raised the route throttles, added a warm-up, and chose the lead rating by agency preference.
- **G3 review (task plan).** The owner replaced the production price check with an assumption. They chose a repair mode for failed concurrent index builds. They chose one bundled production deploy after the last DPS PR, which needs the new screener triggers to be created only after the aliases are promoted.

## Decision

**Endpoints.**

- `GET /v1/screener/bonds` and `GET /v1/screener/facets` are served by the existing read function. Parameters, responses and errors are in LLD sections 20.7 and 20.8.

**In-memory copy (second revision, replacing a live statement per request).**

- Each execution environment of the read function holds the whole screener universe: every derived row, its `ratings` list, and its traded-volume sums for all 14 periods.
- It is loaded by three read-only statements in one `REPEATABLE READ` transaction as `processing_reader`, each within the 10-second timeout.
- When a request finds no copy, or one older than 60 minutes, that invocation reloads it before answering. The warm-up reloads once the copy is older than 55 minutes. There is no background thread (AGENTS.md).
- Lifetime (G2 review, revision 3.1): one hour, chosen by the owner because prices change once a day (BSE bhavcopy, Monday to Friday around 20:00 IST) and NSDL details arrive gradually.
- Lambda runs one invocation at a time per environment, so no two requests refresh one copy. The reloading request pays the load time, which `I-SCR-15a` measures.
- A failed load answers `503` and never serves a copy beyond its 60 minutes.
- Bonds, groups, expansions, facets, histograms, issuers and totals are computed from the same copy, so responses from one copy always agree.
- The copy is never in the SnapStart snapshot. Nothing loads during initialization, and the copy's age is checked against the clock at each use.
- Memory stays at 1,024 MB: one copy is estimated at about 20 MB at 10⁴ rows, and `I-SCR-15a` measures it.

**Freshness (agreed reading of "use what is present").**

- A response may be up to 60 minutes old from the copy, plus up to 60 seconds in CloudFront's shared cache.

**Why the reversal.**

- A statement per request made database CPU proportional to request traffic. On a burstable `db.t4g.micro` that left no sustainable headroom at the throttle.
- With a copy, the database load depends on execution environments: about one load per environment per hour, whatever the request rate.
- The derivations become pure Java, unit-tested without a database.
- The G1 objection, that the probe and invalidation were complex, falls away. A fixed one-hour lifetime needs no change detection.

**Paging.**

- Keyset over the copy. The token holds the last row's sort values and ISIN, bound to the canonical parameters by `PageToken`.
- Consecutive pages may come from different environments' copies, or straddle a refresh. Unchanged rows neither repeat nor shift. A row whose values changed between copies can repeat or be skipped.
- A copy version plus an offset was rejected, because environments hold different copies.

**Lead rating (second revision, replacing "lowest across agencies").**

- Chosen by agency preference: CRISIL, then ICRA, then CARE, then India Ratings, then Others.
- The lead is the most-preferred group with a notched current rating. Within a group, ties go to the latest rating date, then recording time, then agency name.
- Ratings without a notch are skipped. No notched rating means `UNRATED`.
- Grade chips, the rating sort and the default order use it.

**Default on record (revision 3.1).**

- A bond is a recorded default when any agency's current rating has notch D, not only the lead rating.
- `hideDefaults` excludes such bonds. The bond item carries `defaultOnRecord`, and group rows `defaultOnRecordCount`.
- The webapp tags such bonds "Default on record" and names the D-rating agency in the detail. A bond with CRISIL AAA and ICRA D shows grade AAA, the tag, and is hidden by `hideDefaults`.

**Agency filter and facet.**

- `ratingAgency` means "rated by any selected agency", from any notched current rating.
- Its facet counts the bonds each group rates, so the counts can add up to more than the total.
- Grade and agency combine as "lead grade in X and rated by any of Y".

**Other derivations** (LLD 20.6):

- **Interest frequency:** `AT_MATURITY` only for a single interest date equal to the redemption date; otherwise up to 5 dates from the latest one on or before today, or the last 5 for a matured bond; fewer than 2 dates is `OTHER`.
- **Income:** `incomePerLakhFaceValuePerYear`, null for `PART_REPAYMENT`.
- **Price:** `close_price` is taken as the rupee price of one bond (owner decision at G3 review). There is no production scan and no guard. The basis is the bhavcopy contract and the BSE fixture (LLD 20.6).

**Same-origin edge.**

- Browsers reach the routes only through a `/v1/screener/*` behaviour of the webapp's CloudFront distribution.
- That behaviour caches for 60 seconds, keyed on the full canonical query string, and does not cache `403` or `5xx`.
- There is no CORS: no CORS filter, no `SCREENER_ALLOWED_ORIGIN`, and the webapp's CSP `connect-src` is `'self'`.
- This reverses the G1 rejection of the proxy. The shared cache and the origin secret close the second public path.

**Origin secret.**

- `infra/persistent` generates the secret: `random_password`, up to two generations.
- It stores the newest in the SSM `SecureString` parameter `/data-processing-service/screener-origin-secret`.
- It passes every accepted value to the read function as `SCREENER_ORIGIN_SECRETS`. CloudFront sends it as `X-Screener-Origin-Secret`.
- `ScreenerOriginFilter` checks it first, before parsing, the copy or the database, and answers `403` with `no-store` otherwise. `ScreenerRequest` gains `Outcome=FORBIDDEN`.
- Rotation is in LLD 20.10.

**Throttles (second revision).**

- Each screener route has its own API Gateway route throttle of 10 per second, burst 20. The stage stays 20, burst 40.
- Accepted risk: when the screener is saturated, the other read routes can see `429`s. The read function's reserved concurrency of 10 is the next limit.

**Warm-up (second revision).**

- An EventBridge rule every 5 minutes invokes the read function's live alias directly with `{"screenerWarmUp": true}`. There is no HTTP and no origin secret.
- It follows the existing `schedules.tf` pattern: a rule plus an `aws_lambda_permission` scoped to it. That pattern is used instead of EventBridge Scheduler with its own role, to match the repository's architecture.
- The current `ApiGatewayHandler` passes every event to the API Gateway proxy, so the read function gets `ReadApiHandler`. It sends the warm-up event to `ScreenerWarmUp`, which reloads a missing copy or one older than 55 minutes, and every other event to the proxy.
- Accepted limits: one environment only, and not guaranteed.

**No AWS WAF in v1.**

- The owner deferred it for the pilot. WAF cannot be attached to an HTTP API.
- It can be added later as one Terraform change on the existing distribution: a web ACL in us-east-1 with a per-IP rate rule.
- Estimated cost: about $6 a month plus about $0.60 per million requests, from AWS list prices as known at design time.

**Indexes (re-evaluated).**

- Only what the load statements need, as migrations V12 to V14:
  - V12: the covering BSE summaries index, for the 12-month index-only read;
  - V13: the partial interest-date index;
  - V14: the partial partial-redemption index.
- The current-ratings index is dropped: its sort runs once per load, not per request.
- Each script runs `CREATE INDEX CONCURRENTLY IF NOT EXISTS` outside a transaction (`executeInTransaction=false`), one index per script.
- Flyway's PostgreSQL transactional advisory lock is turned off (`spring.flyway.postgresql.transactional-lock: false`). A concurrent build waits for every older transaction, including the one holding that lock, so it would hang. `I-DB-05` proves the setting, with a hard timeout.
- After `migrate`, the migration function fails when any index is `INVALID`, so the deploy stops before the aliases move.
- Repair (G3 review, option c): the migration function gains a repair mode, `{"repair": true}`, invoked only through the deploy workflow's manual input, never from a workstation. It drops `INVALID` screener indexes concurrently (only the three V12–V14 names) and runs Flyway `repair`. The normal `migrate` that follows re-runs the scripts, and `IF NOT EXISTS` makes that safe for indexes already built (LLD 22.1, `I-DB-07`).

**Observability.**

- Log lines for requests (with `refreshed`), loads and warm-ups.
- EMF metrics:
  - `ScreenerRequest`;
  - `ScreenerLatency`, with a `Refreshed` dimension;
  - `ScreenerCopyLoad`.
- Five alarms in this repository: in-memory p95 latency per route, 5xx rate per route, and RDS `CPUCreditBalance`.
- None notifies anyone: `alert_email` stays unset for the pilot, an accepted risk.

**Access-log exception.**

- The existing API Gateway access log keeps `sourceIp` with 30-day retention for every route, the screener routes included. This is an explicit exception to "no IP addresses in screener logs".
- API Gateway records the immediate caller, so for requests through CloudFront this is an edge address.
- Without WAF it is the only per-client evidence. A future WAF log would also hold visitors' addresses, and the exception is revisited then.

**OpenAPI.**

- The read OpenAPI moves from 1.0.0 to 1.1.0, additively.
- Until the routes exist, the additions live in `docs/specs/screener-read-openapi-proposal.yaml`. Two reasons:
  - the read function serves the committed read OpenAPI at `/docs` as the description of the deployed API;
  - `ReadContractIT` requires every documented response to be exercised.
- The routes PR (D17) merged the proposal into the read OpenAPI YAML and its generated JSON as 1.1.0 and deleted the proposal file.

**Wording fix.**

- The "five read endpoints" wording in `docs/README.md` and LLD 23.1–23.2 is corrected to six; decision 0006 made six.

## Consequences

**LLD.**

- The section 20 table and new sections 20.6–20.11.
- The section 10 component table, and sections 22.1, 23.1, 23.2, 23.6 and 23.8.

**Code.**

- New feature package `screener`, with domain, application and adapter sub-packages.
- New `lambda.ReadApiHandler` for the read function.
- AGENTS.md's repository map gains `screener/` in the PR that creates it.
- `ProblemType` gains `FORBIDDEN`.

**`infra/persistent`.**

- The `random` provider (pinned), the generations variable, the passwords, the SSM parameter, and a sensitive output.
- The deploy role must be allowed to manage the parameter. Merging is safe; `main` cannot be deployed until the user has granted the permissions listed in the implementation context.

**`infra/application`.**

- The two routes, with throttles of 10 per second and burst 20.
- `ReadApiHandler` and `SCREENER_ORIGIN_SECRETS` on the read function.
- The warm-up rule, its target and its Lambda permission.
- The screener routes and the warm-up target and permission are created only after the live aliases are promoted (`enable_screener_triggers`, LLD 23.6). Otherwise, in the deploy that introduces them, they would first invoke the old version, which predates `ReadApiHandler`.
- Five alarms, all with Terraform tests.

**Merge order.**

- The routes, the throttles, the warm-up, the alarms and the OpenAPI 1.1.0 change land together. Earlier PRs ship unreachable code.
- The origin secret merges before the webapp infrastructure PR.
- Every PR merges with `[skip ci]`. The user runs one bundled production deploy after the routes PR (owner decision at G3 review), with a rollback order recorded in the plan.

**Accepted residual risks.**

- There is no per-IP limit, and a scraper that varies its query strings bypasses the cache. Its requests are served from memory, but they use the route throttles, which are the backstop.
- Direct callers get `403` without database work, but they use the route throttles.
- The secret is in both Terraform states and the Lambda environment.
- Saturated screener routes can make the other read routes see `429`s.
- The warm-up keeps one environment only.

**Untouched.** No change to processing contracts, the submission API, events, ingestion, or data-fetch-service.

**Tests.**

- New: U-SCR-01 to U-SCR-16, I-SCR-01 to I-SCR-14, I-SCR-15a, I-SCR-15b, I-DB-05 to I-DB-07, I-ADM-07a to I-ADM-07c, S-06, S-07.
- Extended: I-READ-06, I-OPS-05.

**Load-test outcomes.**

- If `I-SCR-15a` finds a load over 10 seconds, a sequential scan or an on-disk sort, a heap over 200 MB, or 10 loads an hour using more than half of the instance's hourly CPU baseline, implementation stops after the loader PR and a new decision is taken with the owner.
- If `I-SCR-15b` misses the in-memory targets, implementation stops before the routes PR in the same way.

**Latency targets (agreed at G2 review).** p95 ≤ 300 ms and p99 ≤ 800 ms apply to requests served from the copy. Requests that reload the copy are measured and reported separately.
