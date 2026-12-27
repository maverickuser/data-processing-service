# Derived repayments

Status: design written 2026-12-25 (branch `docs/derived-repayments`).

Goal: a yield where the repayment of the face value is provable from published data, each derived figure explained; also the second pass of decision 0034.

- Requirement: [requirement.md](derived-repayments/requirement.md), with [the redemption-units requirement](derived-repayments/requirement-redemption-units.md)
- Design: [derived-repayments-hld.md](../../specs/derived-repayments-hld.md), [redemption-units-hld.md](../../specs/redemption-units-hld.md); LLD sections 24 and 30
- Decisions: [0034](../../decisions/0034-redemption-units-second-pass.md), [0040](../../decisions/0040-derived-principal-repayments.md)
- Tasks: [tasks.json](derived-repayments/tasks.json)

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-25 |
| G2 | HLD, LLD, decisions, test IDs, plan | pending |
| G3 | Task DAG | pending |

## Scope in merge order

| Task | Scope | Test IDs | Lines |
|---|---|---|---|
| T0 | design documents | | |
| T1 | second pass of decision 0034, built, not yet called | U-YLD-41 to 48 | 350 |
| T2 | `DerivedRepayment`, not yet called; fixtures | U-YLD-90 to 95 | 180 |
| T3 | stored `repayment`, table, texts, OpenAPI | U-SCR-75, 76, I-YLD-31 | 220 |
| T4 | both turned on; new calculation version; counts; 0039 rules follow | U-YLD-96, I-YLD-17, I-YLD-30, I-YLD-07 | 220 |
| R1 | owner: recompute and read each `Schedule checked` line | | |
| T5 | close | | |

Each task has its own branch from `main`. T2 and T4 need decision 0038's T5 (stored terms in the yield inputs); T4 also needs 0038's T6, its web release, and decision 0039's service tasks merged. Every merge deploys; T4 not between 20:00 and 22:00 IST. Agents never run the recompute.

The plan of `docs/redemption-units` is retired; this plan replaces it.

The analysis scripts and schedules are in a session scratchpad that may be cleared (`/private/tmp/claude-501/s/198608267012/scratchpad/`, `design40/v5.py` with `run5.py`, and `review232/`): T2 commits what it needs under `src/test/resources/fixtures/derived-repayments/`, from the public read API if the scratchpad is gone.

## Task DAG

```mermaid
flowchart LR
  T0 --> T1
  T0 --> T3
  A[0038 T5] --> T2
  T1 --> T4
  T2 --> T4
  T3 --> T4
  B[0038 T6 and web release] --> T4
  C[0039 T1 and T2] --> T4
  T4 --> R1 --> T5
```

## Pull requests

| Task | PR | Merge commit |
|---|---|---|

## Progress log

- 2026-12-25: design written; nothing merged.
- 2026-12-27: T1 (#191), T3 (#192) and T2 (#193) merged; T4 built (second pass and derivation on, calculation version 7), not yet merged.
