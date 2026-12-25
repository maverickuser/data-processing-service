# Schedule repair

Status: design written 2026-12-25 (branch `docs/schedule-repair`).

Goal: a yield is solved over payments that agree with the bond's terms: provable gaps and a short final period are repaired and explained, every other mismatch shows no yield with a reason (calculation version 7).

- Requirement (authoritative for scope): [requirement.md](schedule-repair/requirement.md)
- High-level design: [schedule-repair-hld.md](../../specs/schedule-repair-hld.md)
- Decision: [0038](../../decisions/0038-schedule-repair.md)
- This service's design: [LLD](../../specs/structured-file-processing-lld.md) section 28; test cases in [testing-strategy.md](../../engineering/testing-strategy.md), "Schedule repair"
- Gates here cover data-processing-service only. Webapp plan and decision: not written yet (bond-screener-web); T3 is held until they are approved and the site is released
- Depends on: decision 0034 (version 6 per decision 0035) merging before T3 (version 5 is on `main`). T3 does not wait for decision 0037 (proposed; it claims version 6 as 0034 does) and takes the next free calculation version at merge (expected 7); decision 0026's reprocess for the terms, deployed and run by 2027-01-15.

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-25 (owner's standing "just do it", recorded on the orchestrator's instruction) |
| G2 | HLD, LLD section 28, decision 0038, test IDs, this plan | pending (critique round 1 answered) |
| G3 | Task DAG and stack layout | pending |

## Scope in merge order

HLD section 8: T1 terms (contract v6, migration, storage; U-CON-12, U-MAP-10, I-JSON-20, I-DB-20), owner reprocess, T2 reason and read fields (U-SCR-60 to U-SCR-63, I-READ-20, I-SCR-30), web, T3 rule and version 7 (U-YLD-60 to U-YLD-74, I-YLD-25, I-YLD-26), owner recompute, close. Agents never run the reprocess or recompute. Refetch is deferred and not part of this release.

## Task DAG

Placeholder: written at G3.

## PRs

| Task | PR | Merge commit |
|---|---|---|

## Progress log

- 2026-12-25: design written; nothing merged.
- 2026-12-25: critique round 1 answered; rebased on `main` at `8f06e13` (#183, version 5).
