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

Placeholder: generated by `dag.py mermaid` and `dag.py waves` from `bond-page-data/tasks.json` after G2.

## Progress log

- 2026-12-20: G1 approved; design written in `docs/bond-page-data` (D-0), not yet committed.
- 2026-12-21: critic round 1 findings C1 to C13 and the owner's four answers applied to the design (still uncommitted).
- 2026-12-22: G2 approved. Committed and rebased onto `main` at `a67a76d`, where `bond-yield` had merged: V15 deployed, so V16 is next free; read OpenAPI 1.8.0 live, so 1.9.0 is unblocked; decisions 0022 to 0026 and contract versions NSDL v4 to v5 and BSE v2 to v3 verified still current; the holds on D-1, D-4a and D-4b are lifted.
