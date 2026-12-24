# Screener refresh after a yield recompute

Goal: after the manual yield recompute, the bond list shows the same yield as the bond page within about 90 seconds.

- Requirement (authoritative for scope): [requirement.md](screener-refresh/requirement.md)
- High-level design: [screener-refresh-hld.md](../../specs/screener-refresh-hld.md)
- Decision: [0033](../../decisions/0033-reload-screener-copies-after-recompute.md)
- This service's design: [LLD](../../specs/structured-file-processing-lld.md) sections 17.1, 17.3, 20.6, 20.9, 20.10, 20.11, 22.1, 23.5, 24.1, 24.8, 24.9 and 24.11; test cases U-SCR-43, U-SCR-44, U-YLD-40, I-SCR-23, I-YLD-16 and I-DB-11 in [testing-strategy.md](../../engineering/testing-strategy.md)

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved |
| G2 | HLD, LLD sections, decision 0033, test IDs, this plan | approved 2026-12-24 under the owner's standing auto-approve direction (critic clean, no open questions) |
| G3 | Task DAG | approved 2026-12-24 under the same standing direction |

## PRs

| Task | PR | State |
|---|---|---|
| T1 (design) | [#178](https://github.com/maverickuser/data-processing-service/pull/178) | merged |
| T2 (`feat/screener-refresh`) | - | in review |

## Task DAG

Tasks: [tasks.json](screener-refresh/tasks.json).

```mermaid
flowchart TD
  subgraph S1["S1 · data-processing-service"]
    T1["T1: Design: screener copy reload after a yield recompute (decision 0033)<br/>design · planned"]
    T2["T2: Reload the screener copies after a yield recompute through a data-generation counter<br/>code · planned"]
  end
  T1 --> T2
  classDef merged fill:#d3f9d8,stroke:#2b8a3e
  classDef approved fill:#e7f5ff,stroke:#1971c2
  classDef pr_open fill:#fff9db,stroke:#e67700
  classDef blocked fill:#ffe3e3,stroke:#c92a2a
```

Waves:

wave 1: T1 (data-processing-service)
wave 2: T2 (data-processing-service)

## Merge triggers

| Workflow | Runs on |
|---|---|
| `deploy.yml` | every push to `main`, documents included |
| `smoke.yml` | after Deploy |
| `ci.yml` | pull requests and pushes to `main` |
| `load.yml` | pull requests touching screener, bondyield or a migration (T2 only) |
| recompute-yields, reprocess-sources, destroy | manual, owner only |

T1 changes documents only but still deploys. T2 deploys the migration, the reader and the advance.
Merge one at a time, wait for Deploy and Smoke, never while a recompute or reprocess runs
(including schedule-partial-as-final's version 3 recompute). No `[skip ci]`.

## Order and overlap

- This feature and the version 3 recompute are independent; whichever is ready first goes first.
- PR #177 (version 3) also changes `RecomputeStoredYields`, its test and `YieldRecomputeIT`. T2 starts
  from `main` after it merges and reruns every gate, `load.yml` included.
- The `dag.py` warning that no task delivers metrics is accepted: HLD section 6, no new metric.
- At the first recompute after T2: check `Screener data generation advanced` once per committed
  invocation, `Screener copy loaded` with `reason=dataChanged`, and that the list matches the bond page
  about 90 s later.

## Notes for implementation

- The migration takes the next free number at merge (LLD section 22.1); this work merges before yield-near-maturity N-1, which uses V19.
- Tests that count the `securities_data` tables or list role grants change with the migration.
- The implementation PR updates `docs/plans/implementation-status.md` and the `AGENTS.md` repository map (the new `bondyield` port and adapter, and the data-generation check under `screener/`).
- Rollback reverts code only and keeps the applied migration file (HLD section 8).
- Never merge or deploy while a recompute or reprocess runs.

## Progress log

- 2026-12-24: T2 implemented on `feat/screener-refresh` with migration V18, based on `main` after calculation version 3 (#177). yield-near-maturity N-1 takes the next free migration number.
