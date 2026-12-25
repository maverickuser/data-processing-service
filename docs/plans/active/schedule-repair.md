# Schedule repair

Status: design written 2026-12-25 (branch `docs/schedule-repair`).

Goal: a yield is solved over payments that agree with the bond's terms: provable gaps and a short final period are repaired and explained, every other mismatch shows no yield with a reason (the next free calculation version at merge, expected 6).

- Requirement (authoritative for scope): [requirement.md](schedule-repair/requirement.md)
- High-level design: [schedule-repair-hld.md](../../specs/schedule-repair-hld.md)
- Decision: [0038](../../decisions/0038-schedule-repair.md)
- This service's design: [LLD](../../specs/structured-file-processing-lld.md) section 28; test cases in [testing-strategy.md](../../engineering/testing-strategy.md), "Schedule repair"
- Task source: [tasks.json](schedule-repair/tasks.json)
- Gates here cover data-processing-service only. The web design and code are planned by a separate run in bond-screener-web; R-WEB only holds the merge of T6 until that release.
- Depends on: decision 0026's reprocess for the terms. It does not wait for decision 0034 or 0037; each takes a following calculation version when it merges, and 0034 adds its own clauses to LLD 28.2.

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-25 (owner's standing "just do it", recorded on the orchestrator's instruction) |
| G2 | HLD, LLD section 28, decision 0038, test IDs, this plan | approved 2026-12-25 |
| G3 | Task DAG and stack layout | approved 2026-12-25 |

## Scope in merge order

| Task | Scope | Test IDs | Stack |
|---|---|---|---|
| T0 | design documents | | S1 |
| T1 | NSDL contract v6, migration, term storage | U-CON-12, U-MAP-10, I-JSON-20, I-DB-20 | S1 |
| R1 | owner: reprocess `NSDL` with a new label | | S-R1 |
| T2 | stored repair value and reason; upsert writes `schedule_repair` | U-SCR-63, I-DB-20 | S1 |
| T3 | read fields, repaired table, texts, OpenAPI | U-SCR-60 to U-SCR-63, I-READ-20, I-SCR-30 | S1 |
| T4 | terms parsing and the check, not yet called | U-YLD-60, 62 to 67, 70 to 72 | S2 |
| T5 | term reads and recompute triggers; no figure changes | U-YLD-74 | S2 |
| R-WEB | hold: web release | | S-WEB |
| T6 | the rule turned on, new calculation version, observability, runbook | U-YLD-61, 68, 69, 73, I-YLD-25, I-YLD-26, I-YLD-07 | S3 |
| R2 | owner: recompute, then the LLD 28.9 checks | | S-R2 |
| T7 | close | | S4 |

Agents never run the reprocess or recompute. Refetch is deferred and not part of this release. Rollback: revert T6 and recompute.

## Merge triggers

Every merge to `main` runs `deploy.yml` then `smoke.yml`.

- T1: the owner confirms the quiet window first (no NSDL job queued, LLD 27.2); merged by 2027-01-08.
- R1: done by 2027-01-15 (NSDL file expiry); never 20:00 to 22:00 IST.
- T6: only after R-WEB; not 20:00 to 22:00 IST.

## Task DAG

```mermaid
flowchart LR
  T0 --> T1
  T1 --> R1
  T1 --> T2
  T2 --> T3
  T2 --> T4
  T1 --> T5
  T4 --> T5
  T3 --> RW[R-WEB]
  T5 --> T6
  RW --> T6
  T6 --> R2
  R1 --> R2
  R2 --> T7
```

| Wave | Tasks |
|---|---|
| 1 | T0 |
| 2 | T1 |
| 3 | R1, T2 |
| 4 | T3, T4 |
| 5 | T5, R-WEB |
| 6 | T6 |
| 7 | R2 |
| 8 | T7 |

## PRs

| Task | PR | Merge commit |
|---|---|---|

## Progress log

- 2026-12-25: design written; nothing merged.
- 2026-12-25: critique round 1 answered; rebased on `main` at `8f06e13` (#183, version 5).
- 2026-12-25: T1 implemented on `docs/schedule-repair` (contract v6, migration V20); in review.
