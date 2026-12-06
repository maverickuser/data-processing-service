# Bond Screener webapp

Goal: public, read-only bond screener at `https://bonds.kagent.app`, reading new screener endpoints of this service. Decision record: [0011](../../decisions/0011-live-screener-read-api.md). Lead repository: data-processing-service.

- Requirement (authoritative for scope): [requirement.md](bond-screener-webapp/requirement.md)
- High-level design (authoritative across repositories): [bond-screener-webapp-hld.md](../../specs/bond-screener-webapp-hld.md), on GitHub at <https://github.com/maverickuser/data-processing-service/blob/main/docs/specs/bond-screener-webapp-hld.md>
- This service's design: [LLD sections 20.6–20.11](../../specs/structured-file-processing-lld.md#206-screener-universe-and-derived-attributes), 22.1 and 23.6; the screener operations in the read OpenAPI 1.1.0: [data-processing-service-read-openapi.yaml](../../specs/data-processing-service-read-openapi.yaml) (the proposal file was merged and deleted in D17)
- Webapp plan (completed in W19): <https://github.com/maverickuser/bond-screener-web/blob/main/docs/plans/completed/bond-screener-webapp.md>

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-11-28 |
| G2 | HLD, LLD sections, decision records, test IDs, plan | approved 2026-11-28 |
| G3 | Task DAG and stack layout (after it, merges proceed without per-merge approval) | approved 2026-11-28 |

## Outcome

Closed on 2026-12-06 by D18. Every task of both repositories is merged except D16:

- **data-processing-service.** D1 to D17 merged as #95 to #113, each with `[skip ci]`, followed by D17b (#114), a follow-up outside the DAG that the user approved: W12b found two read OpenAPI descriptions cut short at a comma. D18 (this close) is the last PR.
- **bond-screener-web.** W1 to W19 merged as webapp #1 to #25 (W7, W9 and W16 were split during the work into W7a/W7b, W9a/W9 and W16/W16b/W16c). When W19 merged, its `deploy.yml` ran on `main`: the gate found `AWS_ROLE_TO_ASSUME` and `HOSTED_ZONE_ID` absent, and every other job was skipped.
- **D16 deferred.** The serving load gate I-SCR-15b was deferred by the user on 2026-12-05, who chose to work on functionality first; D17 merged without it. D16 is not merged, its local commit is not pushed, and its row in `tech-debt.md` stays.
- **Not deployed yet.** The bundled DPS deploy has not run: every merge of this feature (#95 to #114) is on `main` but not in production; `deploy.yml` last ran on 2026-10-18, before the feature started. The user actions still open are under 'User actions outside the DAG': the deploy role's SSM permissions and the bundled deploy, then the webapp's OIDC role and its two repository secrets.

## Scope in this repository

In merge order (HLD section 8). Every merge commit carries `[skip ci]`, so no merge deploys. Each PR is still built to be safe to deploy on its own. The user runs one bundled production deploy after D17 (owner decision at G3 review).

1. **Design documents** (D1, `docs/bond-screener-webapp`, this branch).
2. **Migrations** (D3): V12–V14 with `CREATE INDEX CONCURRENTLY IF NOT EXISTS`, one per script, outside a transaction, without Flyway's transactional advisory lock; the invalid-index check; the migration function's repair mode, invoked only through `deploy.yml`. Tests: I-DB-05 (hard timeout), I-DB-06, I-DB-07.
3. **Origin secret** (D4): in `infra/persistent` (passwords, SSM parameter, sensitive output), plus `SCREENER_ORIGIN_SECRETS` on the read function, unused until the origin check. Merging is safe; `main` cannot be deployed until the deploy role has the SSM permissions (implementation context). It must merge before the webapp's screener Terraform (W15). Test: I-ADM-07a.
4. **Domain** (D5–D7):
   - `Notch`, grades and agency groups;
   - lead rating, rated-by set, default on record and the `ScreenerRowBuilder` skeleton;
   - the other derivations.

   The AGENTS.md map gains `screener/` in D5. Tests: U-SCR-12, U-SCR-13, U-SCR-14.
5. **Loader and holder** (D8, D8a, D11):
   - `ScreenerSource`, `JdbcScreenerSource` and `ScreenerCopy` (U-SCR-06, U-SCR-10, I-SCR-06, I-SCR-08, I-SCR-13);
   - the load gate I-SCR-15a, with the `test-load` target and its CI job;
   - `ScreenerCopyHolder`, `ScreenerWarmUp` and `ReadApiHandler` with the handler switch (U-SCR-15, I-ADM-07b).
6. **Filters, paging, facets and parser** (D9, D10, D12a, D13b), in parallel with item 5. Tests: U-SCR-02, U-SCR-03, U-SCR-05, U-SCR-16, U-SCR-01.
7. **Origin check** (D13a): `OriginSecrets`, `ScreenerOriginFilter`, `FORBIDDEN`, and the startup check, with a test secret in every read-routes test context. Test: U-SCR-11.
8. **HTTP** (D12b, D14, D15, D16):
   - use cases (U-SCR-04);
   - the controller (U-SCR-07, I-SCR-01 to I-SCR-05, I-SCR-07, I-SCR-09 to I-SCR-12);
   - request log and metrics (U-SCR-08, U-SCR-09, I-OPS-05, I-SCR-14);
   - the serving gate I-SCR-15b.

   All of it is reachable through no route.
9. **Routes** (D17): routes with throttles of 10 per second, burst 20; the warm-up rule; triggers created only after the aliases are promoted (`enable_screener_triggers`); five alarms; read OpenAPI 1.1.0 (YAML and generated JSON, proposal deleted); the AGENTS.md text. Tests: I-ADM-07c, I-READ-06; smoke S-06 and S-07 run at the bundled deploy.
10. **Close** (D18): this plan moves to `docs/plans/completed/` after the webapp's last PR. Done.

Alarm notifications are not a precondition of any step: `alert_email` stays unset for the pilot.

### Price convention

This is an owner decision at G3 review (LLD 20.6): `close_price` is the price of one bond as stored. There is no production scan and no guard; the basis is the bhavcopy contract and the BSE fixture.

### Load gates (I-SCR-15a in D8a, I-SCR-15b in D16)

- **Where they run.** Both carry the JUnit tag `load` and run by the `test-load` Makefile target (added in D8a), locally and in a separate CI job on PRs that touch `screener/**` or `db/migration/**`. That job is not part of `ci passed`. The reviewer requires it green on D8a and D16; afterwards it is informational. They never run against production.
- **Seed.** The design's worst case: 10,000 securities and 2.5 million BSE summaries, in PostgreSQL 16 limited to 2 CPU and 1 GiB.
- **I-SCR-15a (D8a) is a gate before D11.** It records the load wall time, database CPU-seconds, retained heap, the credit model and the CI runner's size. A load over 10 s, a sequential scan, an on-disk sort, a heap over 200 MB, or a credit share above half the baseline stops implementation for the user.
- **I-SCR-15b (D16) is a gate before D17.** It records p50, p95 and p99 for bonds and facets, and the runner's size. Missing p95 300 ms or p99 800 ms stops implementation for the user.

Results: I-SCR-15b _deferred by the user's decision (2026-12-05): "leave the load test and work on functionality"; D17 proceeds without it (tech debt)_. I-SCR-15a (D8a, 2026-11-30, local run; the CI runner's figures come from the `load` job on the PR):

- **Machine.** Apple arm64 (aarch64), 10 vCPUs, 32 GiB. Docker VM: 10 vCPUs, 3.8 GiB. Database container: `cpu.max 200000 100000` (2 CPUs), 1 GiB, `shared_buffers` 256 MB, PostgreSQL 16.16.
- **Seed.** 10,000 securities, 2,500,000 BSE summaries, 20,000 current ratings, 249,901 interest cash flows (54 s).
- **First run, with the grouped universe statement.** It failed: the volume aggregate read summaries with a parallel `Seq Scan`. The owner chose V3 from the investigation recorded in LLD 20.9, 'Statement 1's shape'. V3 reads each security's summaries through a lateral range read on V12. V1 (filtering on volume) and V2 (an extra covering index) were rejected.
- **Wall time with V3, ms.** 2266, 1962, 1953, 1907, 1932, 1924, 1922, 1842, 1773, 2201. Min 1773, median 1928, mean 1968, max 2266: all under 10 s.
- **Database CPU-s per load.** Min 1.589, median 1.677, mean 1.703, max 1.998. With the grouped statement the median was 2.703 and the max 2.926.
- **Credit model, from the max.** 10 × 2 × 1.998 = 40.0 CPU-s/h, 5.55% of the 720 CPU-s/h baseline (the gate is half). The baseline sustains 180 loads an hour.
- **Retained heap of one copy.** 22.3–23.1 MiB (the gate is 200 MiB).
- **Plans.** Every summaries and cash-flows read is an index scan; no sort goes to disk and no temp blocks are written. The universe statement uses index-only scans on V12 plus `securities_pkey`.
- **Verdict.** The gate passes with normal planner settings and unchanged thresholds. D11 may proceed.

## Tasks

The DAG was set after G2 and approved at G3. Its source of truth is [tasks.json](bond-screener-webapp/tasks.json), which the orchestrator kept current outside the PRs and committed when the plan closed (D18, with D18 at `pr_open`); `dag.py validate` passes. The warnings are the stacks whose bottom is not a design task, which is intended: such a stack starts from `main` once the tasks it depends on have merged. A dependency on a task in another stack means that task is merged first.

| Task | Repository | Stack | Type | Title | Prod lines | Depends on | Test IDs | NFR | Branch | PR | State |
|---|---|---|---|---|---|---|---|---|---|---|---|
| D1 | data-processing-service | SD1 | design | Design: HLD, LLD 20.6-20.11/22.1/23, decision 0011, OpenAPI 1.1.0 proposal, test IDs, plan | 0 | - | - | - | `docs/bond-screener-webapp` | [#95](https://github.com/maverickuser/data-processing-service/pull/95) | merged (0bab506) |
| D3 | data-processing-service | SD2 | code | Migrations V12-V14 (CREATE INDEX CONCURRENTLY IF NOT EXISTS), no transactional advisory lock, invalid-index check, migration repair mode | 170 | D1 | I-DB-05, I-DB-06, I-DB-07 | reliability, compatibility, runbook, config | `feat/bond-screener-webapp-index-migrations` | [#100](https://github.com/maverickuser/data-processing-service/pull/100) | merged (8be846d) |
| D4 | data-processing-service | SD3 | infra | Origin secret: generations, SSM SecureString parameter and sensitive output in infra/persistent; SCREENER_ORIGIN_SECRETS passed to the read function | 60 | D1 | I-ADM-07a | security, config, runbook | `feat/bond-screener-webapp-origin-secret` | [#96](https://github.com/maverickuser/data-processing-service/pull/96) | merged (ea84bca) |
| D5 | data-processing-service | SD4 | code | Screener package and rating values: Notch, RatingGrade, RatingAgencyGroup, ScreenerRating; AGENTS.md map gains screener/ | 180 | D1 | U-SCR-12 | - | `feat/bond-screener-webapp-rating-values` | [#97](https://github.com/maverickuser/data-processing-service/pull/97) | merged (d0bc6b2) |
| D6 | data-processing-service | SD4 | code | Lead rating, rated-by set, default on record and the ScreenerRowBuilder skeleton (ScreenerBond, raw load rows, volume periods) | 300 | D5 | U-SCR-13 | - | `feat/bond-screener-webapp-lead-rating` | [#98](https://github.com/maverickuser/data-processing-service/pull/98) | merged (4d75737) |
| D7 | data-processing-service | SD4 | code | Derivations: interest frequency, structure, income per ₹1 lakh face value, issuer type, backing, repayment priority | 260 | D6 | U-SCR-14 | - | `feat/bond-screener-webapp-derivations` | [#101](https://github.com/maverickuser/data-processing-service/pull/101) | merged (afda4d9) |
| D8 | data-processing-service | SD5 | code | Copy loader: ScreenerSource port, JdbcScreenerSource and ScreenerSql (an anchor read and three read-only statements), ScreenerCopy container and as-of date | 340 | D7, D3 | U-SCR-10, U-SCR-06, I-SCR-06, I-SCR-08, I-SCR-13 | reliability, security | `feat/bond-screener-webapp-copy-loader` | [#103](https://github.com/maverickuser/data-processing-service/pull/103) | merged (de29b62) |
| D8a | data-processing-service | SD5 | test | Load gate I-SCR-15a: copy load time, database CPU, retained heap, credit model; test-load target and CI job | 40 | D8 | I-SCR-15a | performance | `feat/bond-screener-webapp-load-gate-refresh` | [#105](https://github.com/maverickuser/data-processing-service/pull/105) | merged (14d2719); gate passed after the V3 statement change |
| D11 | data-processing-service | SD5 | code | ScreenerCopyHolder (60/55-minute lifetime), ScreenerWarmUp, and ReadApiHandler as the read function's entry point | 225 | D8a | U-SCR-15, I-ADM-07b | reliability, config | `feat/bond-screener-webapp-copy-holder-handler` | [#107](https://github.com/maverickuser/data-processing-service/pull/107) | merged (bcd804c) |
| D9 | data-processing-service | SD6 | code | In-memory filters and sort: ScreenerFilters, CouponRange, MaturityRange, filter evaluation, ScreenerSort comparators | 320 | D7 | U-SCR-02, U-SCR-03 | performance | `feat/bond-screener-webapp-filters-sort` | [#104](https://github.com/maverickuser/data-processing-service/pull/104) | merged (572c2d0) |
| D10 | data-processing-service | SD6 | code | Paging and groups over the copy: ScreenerPosition keyset, IssuerGroupKey, IssuerGroup aggregates, ScreenerPage | 360 | D9 | U-SCR-05, U-SCR-03 (group comparators) | reliability | `feat/bond-screener-webapp-paging-groups` | [#106](https://github.com/maverickuser/data-processing-service/pull/106) | merged (57b1686) |
| D12a | data-processing-service | SD6 | code | Facets over the copy's rows (ScreenerCopy holds rows only): totals, leave-one-out chip groups, issuers, coupon and maturity histograms | 230 | D10 | U-SCR-16 | performance | `feat/bond-screener-webapp-facets` | [#108](https://github.com/maverickuser/data-processing-service/pull/108) | merged (693590a) |
| D13b | data-processing-service | SD6 | code | Strict query parsing: ScreenerQueryParser for both routes | 210 | D12a | U-SCR-01 | security | `feat/bond-screener-webapp-query-parser` | [#109](https://github.com/maverickuser/data-processing-service/pull/109) | merged (af89e6b) |
| D13a | data-processing-service | SD7 | code | Origin check: OriginSecrets, ScreenerOriginFilter, ProblemType FORBIDDEN, startup check of SCREENER_ORIGIN_SECRETS | 160 | D5, D4 | U-SCR-11 | security, config | `feat/bond-screener-webapp-origin-check` | [#102](https://github.com/maverickuser/data-processing-service/pull/102) | merged (c4fdd4a) |
| D12b | data-processing-service | SD8 | code | Use cases ListScreenerBonds and GetScreenerFacets over the holder (page-token scope, copy stamp, nextToken); the list calls ScreenerPage.ofRows/ofGroups with the order and the mode's position (AfterBond or AfterGroup), and keeps tokens within the 1,024-character cap | 140 | D11, D12a | U-SCR-04 | reliability | `feat/bond-screener-webapp-use-cases` | [#110](https://github.com/maverickuser/data-processing-service/pull/110) | merged (d7f7759) |
| D14 | data-processing-service | SD8 | code | ScreenerController for /v1/screener/bonds and /v1/screener/facets with response mapping and Cache-Control | 240 | D12b, D13a, D13b | U-SCR-07, I-SCR-01, I-SCR-02, I-SCR-03, I-SCR-04, I-SCR-05, I-SCR-07, I-SCR-09, I-SCR-10, I-SCR-11, I-SCR-12 | performance, compatibility | `feat/bond-screener-webapp-controller` | [#111](https://github.com/maverickuser/data-processing-service/pull/111) | merged (5d3c5e4) |
| D15 | data-processing-service | SD8 | observability | ScreenerRequestObserver request log, ScreenerRequest/ScreenerLatency/ScreenerCopyLoad metrics, copy-load and warm-up log lines | 185 | D14 | U-SCR-08, U-SCR-09, I-OPS-05, I-SCR-14 | logging, metrics, tracing, reliability | `feat/bond-screener-webapp-request-observability` | [#112](https://github.com/maverickuser/data-processing-service/pull/112) | merged (eb62e83) |
| D16 | data-processing-service | SD8 | test | Load gate I-SCR-15b: in-memory p50/p95/p99 for bonds and facets - gate before the routes PR | 0 | D15 | I-SCR-15b | performance | `feat/bond-screener-webapp-load-gate-serving` | - | deferred by the user (2026-12-05: functionality first); not merged, its local commit not pushed; tech-debt row kept |
| D17 | data-processing-service | SD8 | code | Screener routes with 10/20 throttles, warm-up rule, five alarms, triggers created only after promotion, read OpenAPI 1.1.0, smoke S-06/S-07 | 255 | D15 | I-ADM-07c, I-READ-06, S-06, S-07 | alarms, runbook, compatibility, config, security | `feat/bond-screener-webapp-routes` | [#113](https://github.com/maverickuser/data-processing-service/pull/113) | merged (0621982) |
| D17b | data-processing-service | SD8 | contract | Follow-up to D17, outside the DAG, approved by the user (found by W12b): quote two read OpenAPI descriptions cut at a comma; `make check-contracts` checks schema keywords and nulls | - | D17 | - | compatibility | `fix/bond-screener-webapp-openapi-descriptions` | [#114](https://github.com/maverickuser/data-processing-service/pull/114) | merged (952e73b) |
| D18 | data-processing-service | SD8 | docs | Close the lead plan: move docs/plans/active/bond-screener-webapp* to docs/plans/completed/, update the status file | 0 | D17, W19 | - | - | `docs/bond-screener-webapp-close` | - | in review (this PR) |
| W1 | bond-screener-web | SW1 | design | Design: webapp LLD, decisions 0001-0002, testing strategy (U-WEB-18 to U-WEB-20 added), tech debt, plan | 0 | - | - | - | `docs/bond-screener-web-design` | [webapp #1](https://github.com/maverickuser/bond-screener-web/pull/1) | merged (672aadb) |
| W2 | bond-screener-web | SW1 | code | Bootstrap: toolchain pins, Makefile with failing stubs for later targets, ESLint module rules, coverage gate, ci.yml, PR template, AGENTS.md, status file, app shell | 385 | W1 | U-WEB-16 | security, config | `feat/bond-screener-webapp-bootstrap` | [webapp #2](https://github.com/maverickuser/bond-screener-web/pull/2) | merged (4a28a86) |
| W3 | bond-screener-web | SW1 | code | Documentation check: scripts/check_docs.py with tests, make check-docs, CI stage | 170 | W2 | U-WEB-19 | - | `feat/bond-screener-webapp-docs-check` | [webapp #3](https://github.com/maverickuser/bond-screener-web/pull/3) | merged (2cec02d) |
| W4 | bond-screener-web | SW1 | code | Domain core: ScreenerFilters, canonicalQuery, ScreenerSort/toggleOrder, VolumePeriod, format, view types for rows, groups and facets | 330 | W3 | U-WEB-17, U-WEB-12 | compatibility | `feat/bond-screener-webapp-domain-core` | [webapp #5](https://github.com/maverickuser/bond-screener-web/pull/5) | merged (a7753b7) |
| W5 | bond-screener-web | SW1 | code | Domain: presets, active tags and Clear all, column definitions and sets | 200 | W4 | U-WEB-07, U-WEB-08, U-WEB-13 | - | `feat/bond-screener-webapp-domain-presets-tags` | [webapp #7](https://github.com/maverickuser/bond-screener-web/pull/7) | merged (b7f55e5) |
| W6 | bond-screener-web | SW2 | code | Info buttons, popovers and the explanations content | 230 | W5 | U-WEB-15 | - | `feat/bond-screener-webapp-info-popovers` | [webapp #9](https://github.com/maverickuser/bond-screener-web/pull/9) | merged (8e9469e) |
| W7a | bond-screener-web | SW2 | code | Filter rail building blocks: domain limits, chip labels, toggleValue, histogramBars, ChipGroup/Chip, RangeFilter | 345 | W6 | U-WEB-18 | - | `feat/bond-screener-webapp-filter-rail` | [webapp #11](https://github.com/maverickuser/bond-screener-web/pull/11) | merged (9feba18) |
| W7b | bond-screener-web | SW2 | code | Filter rail assembly: IssuerFilter, SearchBox, FilterRail with all groups, needs-data entries | 380 | W7a | U-WEB-18 | - | `feat/bond-screener-webapp-filter-rail-assembly` | [webapp #12](https://github.com/maverickuser/bond-screener-web/pull/12) | merged (625decb) |
| W8 | bond-screener-web | SW2 | code | Results header, presets bar, active tags, toolbar (sort, group, compact, hide filters) and the columns menu | 330 | W7b | U-WEB-09 | - | `feat/bond-screener-webapp-header-toolbar` | [webapp #14](https://github.com/maverickuser/bond-screener-web/pull/14) | merged (c268f37) |
| W9a | bond-screener-web | SW2 | code | Cell formatting and the row detail | 230 | W8 | U-WEB-14 | - | `feat/bond-screener-webapp-cells-detail` | [webapp #15](https://github.com/maverickuser/bond-screener-web/pull/15) | merged (b70ec7c) |
| W9 | bond-screener-web | SW2 | code | Table, sortable headers, group rows, mobile cards and row detail | 380 | W9a | U-WEB-14 | - | `feat/bond-screener-webapp-table-detail` | [webapp #16](https://github.com/maverickuser/bond-screener-web/pull/16) | merged (59724ed) |
| W10a | bond-screener-web | SW2 | code | States: stale banner, empty state with suggestions, error and retry states | 230 | W9 | U-WEB-10, U-WEB-11 | - | `feat/bond-screener-webapp-states` | [webapp #17](https://github.com/maverickuser/bond-screener-web/pull/17) | merged (b6756d2) |
| W10b | bond-screener-web | SW2 | code | Layout and themes: filter drawer, responsive layout, footer, light/dark palettes, reduced motion, self-hosted Inter | 250 | W10a | U-WEB-20 | - | `feat/bond-screener-webapp-layout-themes` | [webapp #18](https://github.com/maverickuser/bond-screener-web/pull/18) | merged (9c422a5) |
| W11 | bond-screener-web | SW3 | code | State: URL codec (replaceState/pushState), preferences storage, injected random source | 170 | W4 | U-WEB-01, U-WEB-06 | reliability | `feat/bond-screener-webapp-url-preferences` | [webapp #8](https://github.com/maverickuser/bond-screener-web/pull/8) | merged (b341b4b) |
| W12a | bond-screener-web | SW3 | code | API client: HttpScreenerClient and withRetries against the domain view types | 200 | W11 | U-WEB-02 | reliability | `feat/bond-screener-webapp-api-client` | [webapp #10](https://github.com/maverickuser/bond-screener-web/pull/10) | merged (1780872) |
| W13 | bond-screener-web | SW3 | code | Query lifecycle: 250 ms debounce, abort and discard, parallel bonds+facets, paging, retry states | 240 | W12a | U-WEB-03, U-WEB-04, U-WEB-05 | reliability | `feat/bond-screener-webapp-query-lifecycle` | [webapp #13](https://github.com/maverickuser/bond-screener-web/pull/13) | merged (6a01b8a) |
| W14 | bond-screener-web | SW4 | infra | Terraform part 1: providers, site bucket with OAC and policy, ACM (us-east-1), distribution with the site behaviour and headers policy, Route 53 alias; make check-infra | 260 | W2 | I-INF-01, I-INF-04, I-INF-02, I-INF-03 | security, config | `feat/bond-screener-webapp-infra-site` | [webapp #4](https://github.com/maverickuser/bond-screener-web/pull/4) | merged (0464c0b) |
| W15 | bond-screener-web | SW4 | infra | Terraform part 2: /v1/screener/* behaviour to processing.kagent.app with the origin header from DPS's SSM parameter, screener cache and headers policies, error caching, CloudFront 5xx alarm | 170 | W14, D4 | I-INF-02, I-INF-03, I-INF-05 | security, alarms, runbook, performance | `feat/bond-screener-webapp-infra-screener` | [webapp #6](https://github.com/maverickuser/bond-screener-web/pull/6) | merged (7c0782d) |
| W16 | bond-screener-web | SW5 | code | App wiring: hooks joining state, api and components, main.tsx, mock API server and fixtures, make test-integration, first Playwright cases | 250 | W10b, W13 | I-WEB-01, I-WEB-02 | reliability | `feat/bond-screener-webapp-app-wiring` | [webapp #19](https://github.com/maverickuser/bond-screener-web/pull/19) | merged (d35a1a9) |
| W16b | bond-screener-web | SW5 | code | Component styling (chips, histogram bars via --bar-height, table, cards, detail, result states) and one 'Filters' landmark | 250 | W16 | U-WEB-20 | compatibility | `feat/bond-screener-webapp-component-styles` | [webapp #20](https://github.com/maverickuser/bond-screener-web/pull/20) | merged (d013d3f) |
| W16c | bond-screener-web | SW5 | code | Paging inside an expanded issuer group: 'Show more bonds in <issuer>' button following the group's nextToken | 100 | W16b | U-WEB-05, I-WEB-02 | reliability | `feat/bond-screener-webapp-group-paging` | [webapp #21](https://github.com/maverickuser/bond-screener-web/pull/21) | merged (7b56ebb) |
| W17 | bond-screener-web | SW5 | test | Playwright suite: filters and URL, sort and period, groups, row detail, errors and retries, stale and empty states, popovers, preferences | 0 | W16c | I-WEB-03, I-WEB-04, I-WEB-05, I-WEB-06, I-WEB-07, I-WEB-08, I-WEB-09, I-WEB-12 | reliability | `feat/bond-screener-webapp-e2e-behaviour` | [webapp #22](https://github.com/maverickuser/bond-screener-web/pull/22) | merged (c3d87cd) |
| W18 | bond-screener-web | SW5 | test | Playwright: responsive, accessibility, CSP and performance; JS bundle budget in make build | 40 | W17 | I-WEB-10, I-WEB-11, I-WEB-13, I-WEB-14 | performance, security | `feat/bond-screener-webapp-e2e-quality` | [webapp #23](https://github.com/maverickuser/bond-screener-web/pull/23) | merged (a171e65) |
| W12b | bond-screener-web | SW6 | contract | Contract: OpenAPI 1.1.0 copy from DPS main with provenance, generated types, sync script, make check-contracts, fixture validation | 120 | W16, D17 | C-WEB-01, C-WEB-02 | compatibility | `feat/bond-screener-webapp-contract-copy` | [webapp #24](https://github.com/maverickuser/bond-screener-web/pull/24) | merged (0e1f1c1) |
| W19 | bond-screener-web | SW6 | code | Gated deploy.yml (inactive until AWS_ROLE_TO_ASSUME and HOSTED_ZONE_ID exist), S-WEB-01 smoke script; close the webapp plan | 170 | W12b, W18, W15 | I-INF-06, S-WEB-01 | config, security, runbook | `feat/bond-screener-webapp-deploy-workflow` | [webapp #25](https://github.com/maverickuser/bond-screener-web/pull/25) | merged (4449fc2) |

Stacks:

| Stack | Repository | Order (bottom to top) | Starts from `main` after |
|---|---|---|---|
| SD1 | data-processing-service | D1 | – |
| SD2 | data-processing-service | D3 | D1 merged |
| SD3 | data-processing-service | D4 | D1 merged |
| SD4 | data-processing-service | D5, D6, D7 | D1 merged |
| SD5 | data-processing-service | D8, D8a, D11 | D7 and D3 merged |
| SD6 | data-processing-service | D9, D10, D12a, D13b | D7 merged |
| SD7 | data-processing-service | D13a | D5 and D4 merged |
| SD8 | data-processing-service | D12b, D14, D15, D16, D17, D18 (D17b, outside the DAG, after D17) | D11 and D12a merged; D14 also waits for D13a and D13b; D18 for W19 |
| SW1 | bond-screener-web | W1 to W5 | – |
| SW2 | bond-screener-web | W6, W7a, W7b, W8, W9a, W9, W10a, W10b | W5 merged |
| SW3 | bond-screener-web | W11, W12a, W13 | W4 merged |
| SW4 | bond-screener-web | W14, W15 | W2 merged; W15 also waits for D4 |
| SW5 | bond-screener-web | W16, W16b, W16c, W17, W18 | W10b and W13 merged |
| SW6 | bond-screener-web | W12b, W19 | W16 and D17 merged; W19 also waits for W18 and W15 |

Cross-repository order, provider before consumer:

- W12b (the OpenAPI copy, generated types and fixture validation) waits for D17 (routes and OpenAPI 1.1.0).
- W15 (the CloudFront screener behaviour with the origin header) waits for D4 (origin secret).
- D18 (closing this plan) waits for W19.

The webapp's client (W12a) is typed against its own view types and needs nothing from DPS. Everything else in the webapp proceeds in parallel.

Critical path, 16 waves: D1 → D5 → D6 → D7 → D8 → D8a → D11 → D12b → D14 → D15 → D16 → D17 → W12b → W19 → D18. The webapp chain W1 → … → W10b → W16 → W17 → W18 reaches W19 in the same wave. With D16 deferred, D17 followed D15 directly (the dotted edge below).

## DAG

```mermaid
flowchart TD
  subgraph SD1["SD1 · data-processing-service"]
    D1["D1: Design: HLD, LLD 20.6-20.11/22.1/23, decision 0011, OpenAPI 1.1.0 proposal, test IDs, plan<br/>design · merged"]
  end
  subgraph SD2["SD2 · data-processing-service"]
    D3["D3: Migrations V12-V14 (CREATE INDEX CONCURRENTLY IF NOT EXISTS), no transactional advisory lock, invalid-index check, migration repair mode<br/>code · merged"]
  end
  subgraph SD3["SD3 · data-processing-service"]
    D4["D4: Origin secret: generations, SSM SecureString parameter and sensitive output in infra/persistent; SCREENER_ORIGIN_SECRETS passed to the read function<br/>infra · merged"]
  end
  subgraph SD4["SD4 · data-processing-service"]
    D5["D5: Screener package and rating values: Notch, RatingGrade, RatingAgencyGroup, ScreenerRating; AGENTS.md map gains screener/<br/>code · merged"]
    D6["D6: Lead rating, rated-by set, default on record and the ScreenerRowBuilder skeleton (ScreenerBond, raw load rows, volume periods)<br/>code · merged"]
    D7["D7: Derivations: interest frequency, structure, income per ₹1 lakh face value, issuer type, backing, repayment priority<br/>code · merged"]
  end
  subgraph SD5["SD5 · data-processing-service"]
    D8["D8: Copy loader: ScreenerSource port, JdbcScreenerSource and ScreenerSql (three read-only statements), ScreenerCopy container and as-of date<br/>code · merged"]
    D8a["D8a: Load gate I-SCR-15a: copy load time, database CPU, retained heap, credit model; test-load target and CI job<br/>test · merged"]
    D11["D11: ScreenerCopyHolder (60/55-minute lifetime), ScreenerWarmUp, and ReadApiHandler as the read function's entry point<br/>code · merged"]
  end
  subgraph SD6["SD6 · data-processing-service"]
    D9["D9: In-memory filters and sort: ScreenerFilters, CouponRange, MaturityRange, filter evaluation, ScreenerSort comparators<br/>code · merged"]
    D10["D10: Paging and groups over the copy: ScreenerPosition keyset, IssuerGroupKey, IssuerGroup aggregates, ScreenerPage<br/>code · merged"]
    D12a["D12a: Facets over the copy: totals, leave-one-out chip groups, issuers, coupon and maturity histograms<br/>code · merged"]
    D13b["D13b: Strict query parsing: ScreenerQueryParser for both routes<br/>code · merged"]
  end
  subgraph SD7["SD7 · data-processing-service"]
    D13a["D13a: Origin check: OriginSecrets, ScreenerOriginFilter, ProblemType FORBIDDEN, startup check of SCREENER_ORIGIN_SECRETS<br/>code · merged"]
  end
  subgraph SD8["SD8 · data-processing-service"]
    D12b["D12b: Use cases ListScreenerBonds and GetScreenerFacets over the holder (page-token scope, copy stamp, nextToken)<br/>code · merged"]
    D14["D14: ScreenerController for /v1/screener/bonds and /v1/screener/facets with response mapping and Cache-Control<br/>code · merged"]
    D15["D15: ScreenerRequestObserver request log, ScreenerRequest/ScreenerLatency/ScreenerCopyLoad metrics, copy-load and warm-up log lines<br/>observability · merged"]
    D16["D16: Load gate I-SCR-15b: in-memory p50/p95/p99 for bonds and facets - gate before the routes PR<br/>test · deferred by the user"]
    D17["D17: Screener routes with 10/20 throttles, warm-up rule, five alarms, triggers created only after promotion, read OpenAPI 1.1.0, smoke S-06/S-07<br/>code · merged"]
    D18["D18: Close the lead plan: move docs/plans/active/bond-screener-webapp* to docs/plans/completed/, update the status file<br/>docs · pr_open"]
  end
  subgraph SW1["SW1 · bond-screener-web"]
    W1["W1: Design: webapp LLD, decisions 0001-0002, testing strategy (U-WEB-18 to U-WEB-20 added), tech debt, plan<br/>design · merged"]
    W2["W2: Bootstrap: toolchain pins, Makefile with failing stubs for later targets, ESLint module rules, coverage gate, ci.yml, PR template, AGENTS.md, status file, app shell<br/>code · merged"]
    W3["W3: Documentation check: scripts/check_docs.py with tests, make check-docs, CI stage<br/>code · merged"]
    W4["W4: Domain core: ScreenerFilters, canonicalQuery, ScreenerSort/toggleOrder, VolumePeriod, format, view types for rows, groups and facets<br/>code · merged"]
    W5["W5: Domain: presets, active tags and Clear all, column definitions and sets<br/>code · merged"]
  end
  subgraph SW2["SW2 · bond-screener-web"]
    W6["W6: Info buttons, popovers and the explanations content<br/>code · merged"]
    W7a["W7a: Filter rail building blocks: domain limits, chip labels, toggleValue, histogramBars, ChipGroup/Chip, RangeFilter<br/>code · merged"]
    W7b["W7b: Filter rail assembly: IssuerFilter, SearchBox, FilterRail with all groups, needs-data entries<br/>code · merged"]
    W8["W8: Results header, presets bar, active tags, toolbar (sort, group, compact, hide filters) and the columns menu<br/>code · merged"]
    W9a["W9a: Cell formatting and the row detail<br/>code · merged"]
    W9["W9: Table, sortable headers, group rows, mobile cards and row detail<br/>code · merged"]
    W10a["W10a: States: stale banner, empty state with suggestions, error and retry states<br/>code · merged"]
    W10b["W10b: Layout and themes: filter drawer, responsive layout, footer, light/dark palettes, reduced motion, self-hosted Inter<br/>code · merged"]
  end
  subgraph SW3["SW3 · bond-screener-web"]
    W11["W11: State: URL codec (replaceState/pushState), preferences storage, injected random source<br/>code · merged"]
    W12a["W12a: API client: HttpScreenerClient and withRetries against the domain view types<br/>code · merged"]
    W13["W13: Query lifecycle: 250 ms debounce, abort and discard, parallel bonds+facets, paging, retry states<br/>code · merged"]
  end
  subgraph SW4["SW4 · bond-screener-web"]
    W14["W14: Terraform part 1: providers, site bucket with OAC and policy, ACM (us-east-1), distribution with the site behaviour and headers policy, Route 53 alias; make check-infra<br/>infra · merged"]
    W15["W15: Terraform part 2: /v1/screener/* behaviour to processing.kagent.app with the origin header from DPS's SSM parameter, screener cache and headers policies, error caching, CloudFront 5xx alarm<br/>infra · merged"]
  end
  subgraph SW5["SW5 · bond-screener-web"]
    W16["W16: App wiring: hooks joining state, api and components, main.tsx, mock API server and fixtures, make test-integration, first Playwright cases<br/>code · merged"]
    W16b["W16b: Component styling (chips, histogram bars via --bar-height, table, cards, detail, result states) and one 'Filters' landmark<br/>code · merged"]
    W16c["W16c: Paging inside an expanded issuer group: 'Show more bonds in <issuer>' button following the group's nextToken<br/>code · merged"]
    W17["W17: Playwright suite: filters and URL, sort and period, groups, row detail, errors and retries, stale and empty states, popovers, preferences<br/>test · merged"]
    W18["W18: Playwright: responsive, accessibility, CSP and performance; JS bundle budget in make build<br/>test · merged"]
  end
  subgraph SW6["SW6 · bond-screener-web"]
    W12b["W12b: Contract: OpenAPI 1.1.0 copy from DPS main with provenance, generated types, sync script, make check-contracts, fixture validation<br/>contract · merged"]
    W19["W19: Gated deploy.yml (inactive until AWS_ROLE_TO_ASSUME and HOSTED_ZONE_ID exist), S-WEB-01 smoke script; close the webapp plan<br/>code · merged"]
  end
  D1 --> D3
  D1 --> D4
  D1 --> D5
  D5 --> D6
  D6 --> D7
  D7 --> D8
  D3 --> D8
  D8 --> D8a
  D8a --> D11
  D7 --> D9
  D9 --> D10
  D10 --> D12a
  D12a --> D13b
  D5 --> D13a
  D4 --> D13a
  D11 --> D12b
  D12a --> D12b
  D12b --> D14
  D13a --> D14
  D13b --> D14
  D14 --> D15
  D15 --> D16
  D15 --> D17
  D16 -.-> D17
  D17 --> D18
  W19 --> D18
  W1 --> W2
  W2 --> W3
  W3 --> W4
  W4 --> W5
  W5 --> W6
  W6 --> W7a
  W7a --> W7b
  W7b --> W8
  W8 --> W9a
  W9a --> W9
  W9 --> W10a
  W10a --> W10b
  W4 --> W11
  W11 --> W12a
  W12a --> W13
  W2 --> W14
  W14 --> W15
  D4 --> W15
  W10b --> W16
  W13 --> W16
  W16 --> W16b
  W16b --> W16c
  W16c --> W17
  W17 --> W18
  W16 --> W12b
  D17 --> W12b
  W12b --> W19
  W18 --> W19
  W15 --> W19
  class D1,D3,D4,D5,D6,D7,D8,D8a,D11,D9,D10,D12a,D13b,D13a,D12b,D14,D15,D17,W1,W2,W3,W4,W5,W6,W7a,W7b,W8,W9a,W9,W10a,W10b,W11,W12a,W13,W14,W15,W16,W16b,W16c,W17,W18,W12b,W19 merged
  class D18 pr_open
  class D16 blocked
  classDef merged fill:#d3f9d8,stroke:#2b8a3e
  classDef approved fill:#e7f5ff,stroke:#1971c2
  classDef pr_open fill:#fff9db,stroke:#e67700
  classDef blocked fill:#ffe3e3,stroke:#c92a2a
```

## Merge procedure

1. **Rebase and test.** Before each merge, rebase the PR onto the current `origin/main`, using `git rebase --onto` for a stacked child, push, and wait for green CI on that exact head. A rewritten head needs the reviewer's `git range-diff` check. Because `[skip ci]` also skips `main`'s own CI, the squash must equal a tree that CI has tested.
2. **DPS merges.** Squash, one PR at a time, with `[skip ci]` in the merge commit subject only, never in a PR commit.
3. **Rebase conflicts.** A conflict in `docs/plans/implementation-status.md` or in this plan's PR table is resolved by keeping both rows.
4. **Plan updates.** The orchestrator keeps tasks.json and the PR table current outside the PRs and commits them when the plan closes (D18); each PR records its own status in docs/plans/implementation-status.md and its row in this plan's task table.

## Merge triggers

| Repository | Workflows on merge to `main` | Effect |
|---|---|---|
| data-processing-service | `ci.yml` and `deploy.yml` on `push` to `main` (no paths filter); `smoke.yml` via `workflow_run` after Deploy | `[skip ci]` on every merge commit: nothing runs and nothing deploys |
| bond-screener-web | none until W2; then `ci.yml` (checks only); from W19, `deploy.yml` on `push` | The deploy gate finds `AWS_ROLE_TO_ASSUME` and `HOSTED_ZONE_ID` absent and deploys nothing (decision 0002) |

## The bundled DPS deploy (user)

**Prerequisites:**

- D17 has merged. The webapp need not be finished.
- The deploy role has the SSM permissions listed in D4 and in `implementation-context-spec.md`.

**What `deploy.yml` (`workflow_dispatch` on `main`) does, in order:**

1. Applies `infra/persistent`: the passwords and the SSM parameter.
2. Applies `infra/application` with the existing triggers kept and the screener triggers off. The read function gets `ReadApiHandler` and `SCREENER_ORIGIN_SECRETS` on its new version.
3. Migrates: V12–V14 build concurrently, then the invalid-index check runs.
4. Promotes the aliases.
5. Applies again with the triggers on: the two screener routes and the warm-up target and permission are created now, so they never reach the old version.

S-01, S-02, S-06 and S-07 then run.

**Post-deploy checklist:**

1. The run is green, including the migration (`applied migrations=3`, no invalid index) and the alias promotion.
2. Smoke S-01, S-02, S-06 and S-07 pass.
3. The six existing read routes answer as before.
4. Within 10 minutes, a `Screener warm-up` log line and `ScreenerCopyLoad` with `Trigger=warmUp` appear.
5. There are no read-function errors, and the five screener alarms are `OK` or `INSUFFICIENT_DATA`.
6. The SSM parameter exists.
7. The observed load time and `CPUCreditBalance` are recorded here.

**If the migration fails on an invalid index:** rerun `deploy.yml` by hand with `repair_screener_indexes` set (LLD 22.1).

**Rollback, in order:**

1. Revert D17 with a PR merged without `[skip ci]`, or followed by a user deploy. The routes, the warm-up and the alarms are removed; the existing routes are untouched.
2. If the read function itself misbehaves, also revert D11's handler line, which restores `ApiGatewayHandler`. The screener code stays unreachable.
3. D13a's startup check fails only when `SCREENER_ORIGIN_SECRETS` is missing. Fix the variable rather than reverting D4.
4. Never drop the V12–V14 indexes or the parameter; they are additive.

**Webapp:** redeploy an earlier ref, or leave it inactive.

## User actions outside the DAG

No task in the DAG tags, releases or deploys.

1. **Webapp required check.** After W2 merges, make `ci passed` a required check on bond-screener-web `main`.
2. **DPS deploy role.** Before the bundled deploy, grant the SSM permissions (D4's `user_action`, `implementation-context-spec.md`).
3. **The bundled DPS deploy.** Run it and the checklist above.
4. **Webapp activation.** After W19 merges and the DPS deploy:
   - create the bond-screener-web OIDC deploy role (webapp LLD 8.1, with `ssm:GetParameter` and possibly `kms:Decrypt`);
   - set `AWS_ROLE_TO_ASSUME` and `HOSTED_ZONE_ID`.

   The next push or a manual run deploys the site and runs S-WEB-01.
5. **Pending values, never guessed.** The RDS credit mode for `database-cpu-credits`; `alert_email` stays unset in both repositories (accepted risk).

## Reviews

- G3 plan critique, round 1, and its resolution: [reviews/G3-critique-1.md](bond-screener-webapp/reviews/G3-critique-1.md).

## Progress log

- 2026-11-28: G1 approved. Design written on `docs/bond-screener-webapp`: HLD, LLD sections 20.6–20.11 and edits to 10, 20, 22.1, 23.1, 23.2, 23.8; decision 0011; test IDs U-SCR-01 to U-SCR-10, I-SCR-01 to I-SCR-15, S-06, S-07; OpenAPI 1.1.0 proposal. Fixed the "five read endpoints" wording (six since decision 0006).
- 2026-11-28: G2 review changes applied (requirement amended): same-origin CloudFront path with shared cache and origin secret instead of CORS; per-route throttles; no WAF in v1 (deferred, tech debt); lowest-rating lead rule with all agencies' ratings; interest-frequency window; income label and part-repayment rule; price convention check first; concurrent index migrations V12–V15 with an invalid-index check; load test split by route with a credit model; five DPS alarms without notifications; access-log `sourceIp` kept as an explicit exception. New tests U-SCR-11, I-SCR-16, I-DB-05, I-DB-06.
- 2026-11-28: second G2 revision (requirement amended): in-memory copy per execution environment, reloaded inside an invocation after 60 s, replaces a statement per request; indexes reduced to V12–V14; route throttles 10 per second, burst 20; warm-up every 5 minutes through `ReadApiHandler`; lead rating by agency preference, agency filter as "rated by any"; I-SCR-15 reworked; I-SCR-16 replaced by U-SCR-04; new U-SCR-12 to U-SCR-15. Open: whether latency targets cover reloading requests.
- 2026-11-28: revision 3.1: copy lifetime one hour (warm-up reloads at 55 minutes; latency targets apply to copy-served requests, which settles the open question); a bond is a recorded default when any agency's current rating is D (`defaultOnRecord`, `hideDefaults`, group `defaultOnRecordCount`).
- 2026-11-28: G2 approved. Task DAG written (37 tasks, 10 stacks: [tasks.json](bond-screener-webapp/tasks.json)); waiting for G3.
- 2026-11-28: plan revision 2 after the G3 critique and the owner's decisions: price check dropped (per-bond assumption), index repair mode, W12 split, one bundled DPS deploy with screener triggers after promotion, I-SCR-15 split into 15a/15b with a `test-load` target, I-ADM-07 split into 07a–07c, new U-SCR-16, U-WEB-18 to U-WEB-20, I-DB-07. 41 tasks, 14 stacks.
- 2026-11-28: G3 approved; design PRs opened (DPS #95, webapp #1).
- 2026-11-30: D9 in review as [PR #104](https://github.com/maverickuser/data-processing-service/pull/104) (`feat/bond-screener-webapp-filters-sort`): `ScreenerFilters`, `CouponRange`, `MaturityRange`, `ScreenerBondMatcher`, `ScreenerSort` and `SortOrder`; U-SCR-02 and U-SCR-03. The group comparators of U-SCR-03 are left to D10, which adds `IssuerGroup`.
- 2026-11-30: D8a committed on `feat/bond-screener-webapp-load-gate-refresh`: I-SCR-15a (`ScreenerCopyRefreshLoadIT`, tag `load`), `make test-load`, `load.yml`. Ten loads took 1.7–2.9 s and 2.5–2.9 database CPU-s each. The credit share is 8.13% of the baseline and the copy's heap 23.1 MiB. **The gate failed**: the universe statement's volume aggregate scans summaries sequentially at the worst-case seed (see 'Load gates'). Implementation stops before D11 for the owner's decision.
- 2026-11-30: owner chose V3 after the D8a investigation (V0 grouped, V1 volume filter, V2 extra index, V3 per-security lateral). D8a is based on `main` de29b62 (D8 merged), and `ScreenerSql.UNIVERSE` now reads per security with lateral range reads on V12; no migration. I-SCR-15a passes: loads 1.77–2.27 s, 1.59–2.00 database CPU-s, credit share 5.55%, heap 23.1 MiB. A unit check in U-SCR-10 pins the lateral form.
- 2026-11-30: D8a in review as [#105](https://github.com/maverickuser/data-processing-service/pull/105), base `main` de29b62. Review round 1: I-SCR-15a now asserts the D11 gate (credit share at most 50%, retained heap at most 200 MiB), requires the universe plan to read `security_daily_market_summaries_bse_by_isin` and fails on temporary blocks written by any plan; `make test-load` fails when the run wrote no `ScreenerCopyRefreshLoadIT` result or skipped all its tests; LLD 20.9 'Statement 1's shape' matches its table (V0 and V3 timed, V1 and V2 checked for plan shape).
- 2026-11-30: D9 merged (572c2d0). D10 in review (`feat/bond-screener-webapp-paging-groups`): `ScreenerPosition` keyset, `IssuerGroupKey`, `IssuerGroup` aggregates, `ScreenerPage`, and the group comparators of U-SCR-03; U-SCR-05. LLD 20.11 now lists `ScreenerFilters.queryWords()` and the Unicode-whitespace trimming of `q`, and 20.7 fixes the group key as unpadded Base64.
- 2026-11-30: D10 in review as [PR #106](https://github.com/maverickuser/data-processing-service/pull/106), rebased onto `main` de29b62. Review round 1: R1 LLD 20.11 no longer gives `ScreenerCopy` a `page` or `facets` method (it holds the rows); paging is `ScreenerPage.ofRows` with an `AfterBond` or `ofGroups` with an `AfterGroup`, with the order, called by the D12b use cases; the D12a and D12b rows say so. R2 LLD 20.7 states that the position carries the issuer name on group and `sort=issuer` pages, so D12b keeps tokens within `PageToken`'s 1,024-character cap and tests a maximum-length issuer name. R4 no change.
- 2026-11-30: D8a merged as 14d2719 (`[skip ci]`) after a clean round 2. D10 rebased onto `main` 14d2719 with the code unchanged.
- 2026-11-30: D10 review round 2 (PR #106, rebased onto `main` 14d2719): docs only. U-SCR-16 and the HLD's package table no longer give `ScreenerCopy` a paging or facets role (it holds the rows; `ScreenerPage` and `IssuerGroup` page and group them; facets are a D12a type); LLD 20.11 writes a group expansion as `matcher.and(key::matches)` and drops the self-contradicting "rows only" wording.
- 2026-11-30: D11 committed on `feat/bond-screener-webapp-copy-holder-handler`, base `main` 14d2719: `ScreenerCopyHolder` (60 minutes for a request, 55 for the warm-up; a copy exactly that old is served; a failed load drops a copy past its hour, a failed warm-up keeps one still within it, and a failure surfaces as `ScreenerCopyUnavailableException`, a transient data-access exception answered `503` with `Retry-After`), `ScreenerWarmUp`, and `ReadApiHandler` as the read function's handler in `infra/application` (the submission function keeps `ApiGatewayHandler`; `check_lambda_package.sh` loads both). The `Screener copy loaded`, `Screener copy load failed` and `Screener warm-up` log lines are emitted here; the `ScreenerCopyLoad` metric stays with D15. Tests: U-SCR-15, I-ADM-07b, plus `ReadApiHandlerIT`.
- 2026-12-01: D11 rebased onto `main` 57b1686 (D10 merged) with the code unchanged; D10 rows set to merged.
- 2026-12-01: D11 review round 1 (PR #107 at 1b8f115): R1 `ScreenerWarmUpTest` pins the 55-minute warm-up lifetime (calling `current()` from the warm-up now fails a test); R3 LLD 20.11's `ScreenerConfiguration` row names the holder and warm-up; R6 `ReadApiHandlerIT` checks that the proxy answers a warm-up event with an extra member and closes the context its handler started; a tech-debt row records one flaky run of `JdbcScreenerSourceIT.statementOverTheTimeoutFailsTheLoad`. Size: about 341 production lines against the 225 estimated, inside the 400-line limit; the estimate left out the strict event parsing, the 503 exception type and the log lines.
- 2026-12-01: D10 merged (57b1686). D12a committed on `feat/bond-screener-webapp-facets`, based on `main` 57b1686: `ScreenerFacets.of(rows, filters, asOfDate, issuerSearch)` counts totals, the seven chip groups, the issuers and both histograms in one pass, using `ScreenerBondMatcher.failedFacetGroups` (one bit per left-out group); U-SCR-16. LLD 20.8 now defines a histogram's whole months by the as-of date plus calendar months (the maturity filter's bounds) and where added selected issuers go; LLD 20.11 names `ScreenerFacets`, and U-SCR-16 and the HLD package row follow.
- 2026-12-02: D11 merged as bcd804c (`[skip ci]`). D12a rebased onto `main` bcd804c with the code unchanged.
- 2026-12-05: D12a merged as 693590a (#108). D13b committed on `feat/bond-screener-webapp-query-parser`, based on `main` 693590a: `ScreenerQueryParser` (`screener.adapter.web`) turns either route's raw query into `ScreenerFilters` plus `ScreenerListOptions` (`screener.domain`, new; the list use case of D12b takes it) or `issuerSearch`, with the allow-lists, the 0.25 grid with at most two decimals for coupon and maturity bounds (D9 review R4), `q` trimmed of `\p{IsWhite_Space}` (D9 R1), the counts and lengths of LLD 20.7, 20.8 and 23.2 measured as `String.length()` like `ScreenerFacets` (D12a), and `400` problems that name at most a parameter. LLD 20.7 gains the parsing rules; LLD 20.11 names `ScreenerListOptions`. Test: U-SCR-01.
- 2026-12-05: D13b in review as [PR #109](https://github.com/maverickuser/data-processing-service/pull/109). Review round 1 (5ee8b38): R1 a 1,025-character `pageToken` is tested; R2 the OpenAPI proposal says `q`, `issuer`, `issuerSearch` and `group` lengths are UTF-16 code units; R3, R4 more refused cases; R5 rows updated; R6 LLD 20.7 says a `400` names at most the parameters involved; R7 an empty `pageToken` is the first page.
- 2026-12-05: D12a merged as 693590a (`[skip ci]`). D12b in review as PR #110 (`feat/bond-screener-webapp-use-cases`, based on `main` 693590a): `ListScreenerBonds` and `GetScreenerFacets` (U-SCR-04). Token length: the scope is hashed, an expansion's row position leaves out the issuer name, and a page whose last item's token would pass 1,024 characters ends at its last item whose token fits (LLD 20.7). The list takes its options as separate parameters, since D13b adds `ScreenerListOptions` in parallel; D14 passes that record's components. A refused token raises the screener-owned `InvalidPageTokenException` (LLD 20.11 keeps `screener` off `review.application`; D14 maps it to a `400` `INVALID_REQUEST` problem), as D13b's parser raises `ApiProblemException(INVALID_REQUEST)` in the adapter.
- 2026-12-05: D12b review round 1 (PR #110 at e871819): R1 the list decodes the position as well as the scope and stamp before it reads the copy, so no refused token loads one; R3 every refusal test checks that the holder was not called; R4 a full page whose only fitting group is its first ends after one group; R5 collision-shaped parameters have different scopes; R8 the scope holds `q` as its case-folded, sorted search words (LLD 20.7). R6 and R7 go to D14 and D15.
- 2026-12-05: D13b merged as af89e6b (`[skip ci]`). D12b rebased onto `main` af89e6b with the code unchanged.
- 2026-12-05: D12b merged as d7f7759 (#110, `[skip ci]`). D14 committed on `feat/bond-screener-webapp-controller`, based on `main` d7f7759: `ScreenerController` for `/v1/screener/bonds` and `/v1/screener/facets` with `ScreenerBondPageResponse` and `ScreenerFacetsResponse` (every property present, null without a source, notch labels, `ratedAOrBetter`), `ListScreenerBonds`, `GetScreenerFacets` and `ScreenerQueryParser` as beans. Caching: `ScreenerOriginFilter` sets `no-store` on every screener response before its check and the controller's `200` replaces it with `public, max-age=60` (LLD 20.10 now says so). A refused page token is a `400` naming `pageToken`; the over-long-name page is the generic `500` (tech-debt row updated). `ScreenerListOptions.MAX_PAGE_TOKEN_LENGTH` derives from `PageToken.MAX_LENGTH`; the D12b review's fold checks are in `ListScreenerBondsTest`. `HttpErrorResponsesIT` now expects an accepted origin header to reach the parser (`400`, `no-store`) rather than a missing route. Tests: U-SCR-07, I-SCR-01 to I-SCR-05, I-SCR-07, I-SCR-09 to I-SCR-12. Still reachable through no API Gateway route (D17).
- 2026-12-05: D14 review round 1 (PR #111 at 55ec6f8): R1 `GlobalExceptionHandler` now sets `Cache-Control: no-store` on every problem it writes, on every route, replacing any earlier value, so a `200` body that fails while it is written is a `500` no cache keeps (LLD 20.10; U-SCR-07 gains the case); R2 the D14 rows link PR #111. R3 goes to D15: I-SCR-14 checks that the Lambda response's `multiValueHeaders` holds exactly one `Cache-Control` entry.
- 2026-12-05: D14 merged as 5d3c5e4 (#111). D15 committed on `feat/bond-screener-webapp-request-observability`, based on `main` 5d3c5e4: `ScreenerRequestObserver` writes `Screener request served` and records `ScreenerRequest` and `ScreenerLatency` for both routes with the final status (a `500` raised while a `200` body is written is a `SERVER_ERROR`), gives each request a `correlationId` that its problem reuses, and adds `exceptionClass` to a server error, so the page whose tokens cannot fit is told apart (D12b review R6; tech-debt row updated); `ScreenerCopyHolder` records `ScreenerCopyLoad`; a failing metric write or observer is logged and changes no response. The Lambda container's access line held the caller's IP address and is turned off. LLD 20.10 and 20.11 record the details. `ScreenerLambdaIT` (I-SCR-14, I-OPS-05) runs through `ReadApiHandler` and checks the single `Cache-Control` in `headers` and `multiValueHeaders` (D14 review R3). Tests: U-SCR-08, U-SCR-09, I-OPS-05, I-SCR-14.
- 2026-12-05: D15 review round 1 (PR #112 at a77162f): deviations 1–3 accepted. R1 `refreshed` and `Refreshed` count load attempts (`ScreenerCopyHolder.loadAttempts()`), so a failed load is `true` and the latency targets cover only requests served from the copy (LLD 20.9, 20.10); R2 a bonds `200` whose body fails while written is logged with `pageSize` 0; R3 the D15 rows link #112; R4, R5 more test cases (unobserved paths log nothing; an `Error` escaping the chain is logged and rethrown); R7 tech-debt row for the Afterburner WARN; R8 LLD `activeFilterGroups` wording; R9 the origin filter's order comment.
- 2026-12-05: D15 merged as eb62e83 (#112, `[skip ci]`). D16 (I-SCR-15b) deferred by the user's decision ("leave the load test and work on functionality"); D17 proceeds without it, and a tech-debt row records the unmeasured serving latency. I-SCR-15a passed in D8a (#105).
- 2026-12-05: D17 committed on `feat/bond-screener-webapp-routes`, based on `main` eb62e83: both screener routes on the read function with route throttles of 10 per second, burst 20 (stage 20/40, no CORS); the warm-up rule every 5 minutes on the live read alias (input `{"screenerWarmUp": true}`, no EventBridge or Lambda retries, maximum event age 300 s, permission scoped to the rule); routes, throttles and the warm-up target and permission gated by `enable_screener_triggers`, which `deploy.yml`'s first apply keeps on only when the screener routes are already in the state (C6, LLD 23.6); the five alarms; read OpenAPI 1.1.0 from the proposal, which is deleted; S-06 and S-07 in `smoke.sh`. `ScreenerContractIT` found no difference between the document and what `ScreenerController` serves. Tests: I-ADM-07c, I-READ-06, S-06, S-07 (script verdicts).
- 2026-12-06: D17 merged as 0621982 (#113, `[skip ci]`). D17b, a follow-up to D17 found by W12b, committed on `fix/bond-screener-webapp-openapi-descriptions`, based on `main` 0621982: the read OpenAPI's `Security.totalIssueSize` and `ScreenerFacets.totals.ratedAOrBetter` descriptions held an unquoted comma inside a YAML flow mapping, so each was cut short and a stray null key (`"in crore rupees."`, `"AA or A."`) reached the YAML and the generated JSON, which a strict Ajv rejects. Both are quoted, the JSON is regenerated, and `make check-contracts` now rejects any schema keyword outside JSON Schema 2020-12 and OpenAPI 3.1 and any null keyword value other than `const`, `default` or `example`. The document stays 1.1.0 (no rule asks for a bump; not yet deployed or copied), so W12b copies 1.1.0 from `main` once D17b merges. Docs and contract check only; no Java, Terraform or task change.
- 2026-12-06: D17b in review as [PR #114](https://github.com/maverickuser/data-processing-service/pull/114). Review round 1 (65fd08d): R1 the status file shows D17 merged (#113) and D17b in review (#114); R2 the vocabulary test plants a bad keyword under every subschema keyword, and dropping any one traversal fails it; R3 `example`, `examples` and `x-` subtrees are not inspected; R4 a null anywhere in the document fails, except a schema's literal keywords (`const`, `default`, `enum`, `example`, `examples`), example payloads and `x-` values; R5 a subschema map or list of the wrong shape is reported as `not a mapping` or `not a list`.
- 2026-12-06: D17b merged as 952e73b (#114, `[skip ci]`), a follow-up outside the DAG that the user approved. Its review round-2 suggestions R6 to R9 for `scripts/check_contracts.rb` were taken up in D18.
- 2026-12-06: the webapp finished: W12b merged as 0e1f1c1 (webapp #24) and W19 as 4449fc2 (webapp #25), which closed the webapp plan. On W19's merge, the webapp's `deploy.yml` ran on `main`: the gate succeeded, found the secrets absent, and skipped every other job.
- 2026-12-06: plan closed (D18, `docs/bond-screener-webapp-close`, base `main` 952e73b). The plan, its requirement, reviews and the final tasks.json moved to `docs/plans/completed/`; the PR table records every task's final state. Every task of both repositories is merged except D16, deferred by the user on 2026-12-05 to work on functionality first; its tech-debt row stays. Also in D18: the LLD 22.1 wording from the D3 round-3 review (R1), tech-debt rows for the flaky integration tests and the CI static-analysis flake, and the D17b round-2 suggestions R6 to R9 for `make check-contracts`. The bundled DPS deploy has not run yet; the user actions still open are listed under 'User actions outside the DAG'.
