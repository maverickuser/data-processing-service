# Bond page data

Status: design approved at G2 on 2026-12-22 (written 2026-12-20; revised 2026-12-21 after critic round 1 and the owner's answers; rebased 2026-12-22 onto `main` at `a67a76d`).

Goal: data-processing-service stores NSDL's bond page fields (names, industry, issuer CIN and nature, issue mode, tax, subscription dates, guarantees, call and put option text) and BSE's short name, sends them on the screener's details, filters and counts by industry, tax treatment and listed shares, sends the BSE short name on list rows, searches bond names, answers a bond's position for Previous and Next, and reprocesses the stored source files before they expire; bond-screener-web renders it all. Decision records: [0022](../../decisions/0022-store-nsdl-bond-page-fields.md), [0023](../../decisions/0023-store-bse-short-name.md), [0024](../../decisions/0024-screener-bond-page-fields.md), [0025](../../decisions/0025-screener-bond-position.md) and [0026](../../decisions/0026-reprocess-stored-source-files.md).

- Requirement (authoritative for scope): [requirement.md](bond-page-data/requirement.md)
- High-level design (authoritative across repositories): [bond-page-data-hld.md](../../specs/bond-page-data-hld.md), on GitHub at <https://github.com/maverickuser/data-processing-service/blob/main/docs/specs/bond-page-data-hld.md>
- This service's design: [LLD](../../specs/structured-file-processing-lld.md) sections 2.2, 12, 13.2, 15.3, 15.7, 15.8, 16, 19, 20 to 20.14, 21, 22.1, 23.1, 23.2, 23.5, 23.8 and 25; test cases U-CON-06, U-CSV-14, U-JSON-18 to U-JSON-22, U-ADM-05 to U-ADM-08, U-SCR-32 to U-SCR-40, I-DB-08, I-ADM-07e, I-ADM-08, I-CSV-10, I-JSON-12, I-JSON-13, I-SCR-20, I-SCR-21, I-OPS-07 and S-08 in [testing-strategy.md](../../engineering/testing-strategy.md)
- Webapp plan: <https://github.com/maverickuser/bond-screener-web/blob/main/docs/plans/active/bond-page-data.md>
- `bond-yield` is merged and deployed (2026-12-22; V15, read OpenAPI 1.8.0, web decision 0017 with W-1, W-2a and W-2b), so no task waits for it; every implementation task rebases onto `main` and the places the yield changed (HLD sections 3 and 8).

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-20 |
| G2 | HLD, LLD sections, decision records, test IDs, plan | approved 2026-12-22 |
| G3 | Task DAG and stack layout (after it, merges proceed without per-merge approval) | pending |

## Scope in this repository

In merge order (HLD section 8). Each merge to `main` deploys; each PR is safe to deploy on its own.

1. **D-0 Design documents** (`docs/bond-page-data`): HLD, LLD, decisions 0022 to 0026, test IDs, tech debt, this plan; rebased onto `main` at `a67a76d` (`bond-yield` merged) before it was committed.
2. **D-1 NSDL v5 and V16**: `nsdl-security-json-v5`, `nsdl-security-mapping-v5`, the contract key `withholdRawValue` and raw values withheld from job errors, the guarantee collection's target, migration V16 (columns, `security_guarantees`, `processing_reprocess`), sanitised real six-file fixtures. U-CON-06, U-JSON-18 to U-JSON-22, I-JSON-12, I-JSON-13, I-DB-08; U-CON-01, I-DB-01 extended. V16 follows the deployed V15. Merges when no NSDL job is queued. If D-1 has not merged and deployed by 2027-01-08, the owner chooses that day to take the full NSDL refetch after D-1 (HLD section 8).
3. **D-2 BSE v3**: `bse-debt-bhavcopy-csv-v3`, `bse-debt-bhavcopy-mapping-v3`, the real-header fixture replacing `BSE_fgroup01012026.csv`. U-CSV-14, I-CSV-10. Merge when no BSE job is queued.
4. **D-3 Reprocess command**: `ReadmitStoredJobs` with its failure handling (`stopReason`, `previouslyFailed`, `unsent`), its repository reads, the refetch list, `SourceReprocessHandler`, the `source-reprocess` function and role (`infra/application`), `reprocess-sources.yml`, `scripts/reprocess_sources.sh` (`AWS_MAX_ATTEMPTS=1`, `--cli-read-timeout 360`), the `ReadmittedJobs` metric; AGENTS.md (workflow list). U-ADM-05 to U-ADM-08, I-ADM-07e, I-ADM-08, I-OPS-07.
5. **D-RUN (owner)**: read `securitiesCountWithoutDetails`; Actions → "Reprocess sources" on `main`: BSE, then NSDL, one label; a new label for any `previouslyFailed` groups after the 22:00 IST sweep; then the list-refetch mode and forced NSDL runs at the fetch service, slowly. Before 2027-01-18, not between 20:00 and 22:00 IST (LLD 25.5). Not an agent step.
6. **D-4a Screener domain**: row fields (short name, names, industry, `TaxTreatment`, `SharesListed`), matcher (search over names, industry group, two chip groups), facets (`industries`, two groups), `OptionDates`, `OptionTerms` (with `firstDatePassed`), `Guarantor`, `BondPosition`. Rebases onto `bond-yield`'s merged D-4 (`ytm` on the row types). Unused by any route. U-SCR-32 to U-SCR-38, U-SCR-40; U-SCR-02 extended.
7. **D-4b Screener wiring and read OpenAPI 1.9.0** (on top of 1.8.0; the web's yield W-1 has merged, so the hold on 1.9.0 is lifted): copy and details reads, parser, controller, position route, responses, Terraform route, throttle and alarms, smoke S-08, AGENTS.md (routes). U-SCR-39, I-SCR-20, I-SCR-21, S-08; U-SCR-07, I-SCR-15a, I-SCR-15b, I-ADM-07c, I-OPS-05, I-READ-06 extended. Touches `screener/**`, so `load.yml` runs I-SCR-15a and I-SCR-15b; the reviewer checks them.
8. **D-GATE (manual)**: D-4b deployed and smoke green, D-RUN done, and a live `GET https://bonds.kagent.app/v1/screener/bonds/{isin}` answers with `names` and a live `…/position` answers. Then the webapp's W-1 may merge.
9. **D-5 Close**: after the webapp's last PR, this plan moves to `docs/plans/completed/`.

## Cross-branch items

Tracked here until done; each is made on the other feature's branch, never from this one.

| Item | Owner | Needed by | State |
|---|---|---|---|
| `bond-yield` HLD section 8, "Flags" line (about line 246): replace "adds the flag beside the yield from its own table" and the `first_call_date` / `first_put_date` columns with: this feature's web task W-2 words the flag from `redemption.callOption` and `putOption` (`firstDate`, `firstDatePassed`) of the details response (this HLD, section 4.3) | `bond-yield` architect, asked by the coordinator | before G2 of either feature is recorded as approved | done: the yield HLD's "Flags" line (section 8) already says so |
| Read OpenAPI `JobError.rawValue` description ("or withheld by its contract") | this feature, D-4b (1.9.0) | D-4b | open; the gap from D-1 to D-4b is described in HLD 4.3 |

## PRs

| Task | Branch | PR | State |
|---|---|---|---|

## Task DAG

Generated from [bond-page-data/tasks.json](bond-page-data/tasks.json) by `dag.py mermaid` and `dag.py waves`; G3 pending.

Task split against the HLD's rollout (section 8), to keep each PR within about 400 production lines and safe to deploy alone: D-1 is D-1a (V16 and the `withholdRawValue` key, unused by any shipped contract) and D-1b (NSDL v5); D-3 is D-3a (selection and admission), D-3b (catch-up, failures, refetch list, handler, metric and logs) and D-3c (function, role, workflow, script); D-4a is D-4a1 (list domain) and D-4a2 (details and position domain); D-4b is D-4b1 (read plumbing, not exposed), D-4b2 (position route, throttle, alarms, S-08; safe before the code because the origin check guards every `/v1/screener` path) and D-4b3 (parser, route, responses, read OpenAPI 1.9.0, written once). The web's W-2 is W-2a (bond page fields and the option flag) and W-2b (list filters, rows, search). D-RUN is R-RUN (reprocess) and R-REFETCH (list-refetch and paced forced NSDL runs); D-GATE is R-GATE.

Every merge to `main` deploys in both repositories. Merge conditions: D-1b only with no NSDL job queued and D-2 only with no BSE job queued and not between 20:00 IST and the day's bhavcopy processing (the owner confirms both). Critical path for the file expiry (about 2027-01-18): D-0, D-1a, D-1b and D-2, D-3a, D-3b, D-3c, R-RUN; if D-1b has not deployed by 2027-01-08 the owner decides on the full NSDL refetch (HLD section 8). R-RUN, R-REFETCH and R-GATE are owner steps; agents never run the workflows.

```mermaid
flowchart TD
  subgraph S-DPS["S-DPS · data-processing-service"]
    D-0["D-0: Design documents: HLD, LLD sections 2.2, 13.2, 15.3, 15.8, 16, 20.6-20.14, 22.1, 23, 25, decisions 0022-0026, test IDs, tech debt, plan, tasks.json<br/>design · planned"]
    D-1a["D-1a: Migration V16 (27 nullable securities columns, security_short_name on summaries, security_guarantees with NULLS NOT DISTINCT identity, login role processing_reprocess and grants); contract-model key withholdRawValue and field errors stored and served without rawValue when the contract withholds it (no shipped contract sets it yet)<br/>code · planned"]
    D-1b["D-1b: NSDL contracts v5: nsdl-security-json-v5 and nsdl-security-mapping-v5 (C1-C9 scalars, option texts, guarantees collection to security_guarantees; guaranteedBy, guaranteeNature, otherDetails marked withholdRawValue), append-only guarantee writer target, sanitised real six-file NSDL fixtures<br/>contract · planned"]
    D-3a["D-3a: ReadmitStoredJobs selection and admission, not yet invoked: per ordering group under the admission lock, latest completed candidate, SKIPPED rules (current version, older than 29 days, newer non-failed job), reprocess identity (key reprocess:{label}:{jobId}, event id urn:bond-platform:reprocess:..., copied event), payload hash, pinned current contracts, FILE_PROCESSING outbox event; admission repository reads<br/>code · planned"]
    D-3b["D-3b: Catch-up delivery and failure handling (SEND_FAILED, LOCK_TIMEOUT, DATABASE_ERROR, CATCH_UP_LIMIT, TIME_BUDGET; unsent, delivered counts), refetch list (JdbcRefetchList), SourceReprocessHandler with strict payload validation, ReadmittedJobs metric and the three log lines, check_lambda_package.sh handler list, AGENTS.md lambda/ map line<br/>code · planned"]
    D-3c["D-3c: source-reprocess function (handler SourceReprocessHandler, 300 s, reserved concurrency 1, no trigger) and least-privilege role (sqs:SendMessage on the processing queue, rds-db:connect as processing_reprocess, logs, ENIs; no S3); .github/workflows/reprocess-sources.yml (workflow_dispatch, main only, prod, OIDC); scripts/reprocess_sources.sh (AWS_MAX_ATTEMPTS=1, --cli-read-timeout 360, cursor loop, 30 s waits, refetch-isins artifact) with script tests; AGENTS.md workflow and script lists; runbook pointer (LLD 25.5)<br/>infra · planned"]
  end
  subgraph S-BSE["S-BSE · data-processing-service"]
    D-2["D-2: BSE contracts v3: bse-debt-bhavcopy-csv-v3 and bse-debt-bhavcopy-mapping-v3 (sc_name trimmed to security_short_name), summary upsert writes the column, real-header fixture replacing BSE_fgroup01012026.csv<br/>contract · planned"]
  end
  subgraph S-SCR-LIST["S-SCR-LIST · data-processing-service"]
    D-4a1["D-4a1: Screener list domain, unused by any route: ScreenerSecurityRow/ScreenerBond fields (bond name, latest BSE short name, former names, finest industry, TaxTreatment, SharesListed), ScreenerFilters (industry group, taxTreatment and sharesListed chip groups; 18 filter rows), ScreenerBondMatcher (q over bond name, short name, former names; industry OR group; two chip groups), ScreenerFacets (industries top 40 plus selected, industryNotKnownCount, two groups)<br/>code · planned"]
  end
  subgraph S-SCR-PAGE["S-SCR-PAGE · data-processing-service"]
    D-4a2["D-4a2: Screener details and position domain, unused by any route: OptionDates (one distinct date from the deadline text or none), OptionTerms (on-record rule, firstDate, firstDatePassed against asOfDate), Guarantor (allow-list CORPORATE/GOVERNMENT, else no name, nature or details), BondPosition (one O(n) pass with the list's matcher and ScreenerPage comparator)<br/>code · planned"]
  end
  subgraph S-SCR-INFRA["S-SCR-INFRA · data-processing-service"]
    D-4b2["D-4b2: Position route infrastructure: API Gateway route GET /v1/screener/bonds/{isin}/position with throttle 10/s burst 20, alarms screener-position-latency (p95 > 300 ms, 3 of 5, Refreshed=false) and screener-position-5xx (> 1% for 5 min), smoke S-08 in smoke.yml<br/>infra · planned"]
  end
  subgraph S-SCR-READ["S-SCR-READ · data-processing-service"]
    D-4b1["D-4b1: Screener read plumbing, not exposed: copy statement 1 reads names, industry, tax_free, issuer_cin and the latest summary's security_short_name; JdbcBondDetailSource reads the LLD 15.3 fields and guarantees (four statements, one transaction, 5 s timeout) into BondDetail with OptionTerms and Guarantor; ScreenerListScope takes the new filters (old tokens unchanged without them); GetScreenerBondPosition use case; I-SCR-15a seed at worst-case lengths; LLD 20.9 memory figures verified<br/>code · planned"]
    D-4b3["D-4b3: Expose and document: ScreenerQueryParser (industry 20x256, industryNotKnown, taxTreatment, sharesListed; position parameters as the list's, groupBy/group/pageToken/quantity refused), controller position route, row fields bseShortName/industry/taxTreatment/sharesListed, facets industries/industryNotKnownCount/groups, details names/issuer/issue/tax/guarantee/redemption, position response, request log and metrics Route=position, read OpenAPI 1.9.0 (YAML and JSON twin, JobError.rawValue 'or withheld by its contract'), AGENTS.md routes<br/>code · planned"]
  end
  subgraph S-RUN["S-RUN · data-processing-service"]
    R-RUN["R-RUN: OWNER: read securitiesCountWithoutDetails; Actions -> Reprocess sources on main: dataset BSE, then NSDL, one label; a new label for previouslyFailed groups after the 22:00 IST sweep. Before 2027-01-18, never 20:00-22:00 IST (agents never run it)<br/>release · planned"]
  end
  subgraph S-REFETCH["S-REFETCH · data-processing-service"]
    R-REFETCH["R-REFETCH: OWNER: Reprocess sources in list-refetch mode, then forced NSDL runs at the fetch service (POST /v1/events/nsdl-bond-data/runs, force: true) for the listed ISINs, slowly (fetch decision 0005)<br/>release · planned"]
  end
  subgraph S-GATE["S-GATE · data-processing-service"]
    R-GATE["R-GATE: OWNER GATE (D-GATE): D-4b3 deployed and smoke (S-01, S-02, S-06 to S-08) green, R-RUN done (done: true for BSE and NSDL), a live GET https://bonds.kagent.app/v1/screener/bonds/{isin} shows names, and a live .../position answers<br/>release · planned"]
  end
  subgraph S-WEB["S-WEB · bond-screener-web"]
    W-0["W-0: Design documents: LLD sections 1, 3.1-3.4, 4.2, 5, 11; decision 0018 (supersedes parts of 0006 and 0013); test IDs U-WEB-40 to 46, I-WEB-24 to 26; plan<br/>design · planned"]
    W-1["W-1: Resync to read OpenAPI 1.9.0: sync script copy and provenance, regenerated types, view types, shape checks, fixtures with the 1.9.0 properties and position- fixtures (bond-detail-page-data.json); renders nothing new<br/>contract · planned"]
  end
  subgraph S-WEB-PAGE["S-WEB-PAGE · bond-screener-web"]
    W-2a["W-2a: Bond page fields and the option flag: src/domain/bondFields.ts (sharesListedText, taxTreatmentText, taxText, guarantorText, optionFlag), Bond details rows (names, former names, four industry levels, CIN, shares listed, nature, issue mode and dates, tax, guarantee and guarantors, redemption type, call and put option texts), call/put flags under the YTM key figure (call first) and leading each option row<br/>code · planned"]
  end
  subgraph S-WEB-LIST["S-WEB-LIST · bond-screener-web"]
    W-2b["W-2b: List filters and rows: IndustryFilter (facets industries with counts, Not known, 20-value cap, active tags, URL), Tax treatment chip group under More filters and Issuer's shares under Issuer (facet counts, tags, URL, no empty-state suggestion), industry as the Bond cell's second line on rows and cards, row detail BSE short name / tax treatment / issuer's shares, NSE symbol line and the four 'needs data' entries removed, search label and placeholder 'Search bond name, issuer, ISIN or BSE code'<br/>code · planned"]
  end
  subgraph S-WEB-NAV["S-WEB-NAV · bond-screener-web"]
    W-3["W-3: Previous and Next: readBond list context (from=list), bondHref with the list query on row links and 'View full details', getPosition (canonical query, sort=ytm when chosen, volume period from preferences), positionText, the bond page nav ('3 of 779', Previous, Next named by issuer), '<- All bonds' with the query; closes the web plan (move to docs/plans/completed/, status file)<br/>code · planned"]
  end
  subgraph S-CLOSE["S-CLOSE · data-processing-service"]
    D-5["D-5: Close the plan: move docs/plans/active/bond-page-data(.md) to docs/plans/completed/, update implementation-status.md and tech-debt.md<br/>docs · planned"]
  end
  D-0 --> D-1a
  D-1a --> D-1b
  D-1b --> D-3a
  D-2 --> D-3a
  D-3a --> D-3b
  D-3b --> D-3c
  D-1a --> D-2
  D-0 --> D-4a1
  D-0 --> D-4a2
  D-1a --> D-4b1
  D-4a1 --> D-4b1
  D-4a2 --> D-4b1
  D-0 --> D-4b2
  D-4b1 --> D-4b3
  D-4b2 --> D-4b3
  D-3c --> R-RUN
  R-RUN --> R-REFETCH
  D-4b3 --> R-GATE
  R-RUN --> R-GATE
  W-0 --> W-1
  R-GATE --> W-1
  W-1 --> W-2a
  W-1 --> W-2b
  W-2a --> W-3
  W-2b --> W-3
  W-3 --> D-5
  R-GATE --> D-5
  D-3c --> D-5
  D-4b3 --> D-5
  classDef merged fill:#d3f9d8,stroke:#2b8a3e
  classDef approved fill:#e7f5ff,stroke:#1971c2
  classDef pr_open fill:#fff9db,stroke:#e67700
  classDef blocked fill:#ffe3e3,stroke:#c92a2a
```

Waves:

```text
wave 1: D-0 (data-processing-service), W-0 (bond-screener-web)
wave 2: D-1a (data-processing-service), D-4a1 (data-processing-service), D-4a2 (data-processing-service), D-4b2 (data-processing-service)
wave 3: D-1b (data-processing-service), D-2 (data-processing-service), D-4b1 (data-processing-service)
wave 4: D-3a (data-processing-service), D-4b3 (data-processing-service)
wave 5: D-3b (data-processing-service)
wave 6: D-3c (data-processing-service)
wave 7: R-RUN (data-processing-service)
wave 8: R-GATE (data-processing-service), R-REFETCH (data-processing-service)
wave 9: W-1 (bond-screener-web)
wave 10: W-2a (bond-screener-web), W-2b (bond-screener-web)
wave 11: W-3 (bond-screener-web)
wave 12: D-5 (data-processing-service)
```


## Progress log

- 2026-12-20: G1 approved; design written in `docs/bond-page-data` (D-0), not yet committed.
- 2026-12-21: critic round 1 findings C1 to C13 and the owner's four answers applied to the design (still uncommitted).
- 2026-12-22: G2 approved. Committed and rebased onto `main` at `a67a76d`, where `bond-yield` had merged: V15 deployed, so V16 is next free; read OpenAPI 1.8.0 live, so 1.9.0 is unblocked; decisions 0022 to 0026 and contract versions NSDL v4 to v5 and BSE v2 to v3 verified still current; the holds on D-1, D-4a and D-4b are lifted.
- 2026-12-22: task DAG written (21 tasks, 14 stacks; `dag.py validate` clean); G3 pending.
