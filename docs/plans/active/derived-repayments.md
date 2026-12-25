# Derived repayments

Status: design written 2026-12-25 (branch `docs/derived-repayments`).

Goal: a yield where the principal repayments are provable from published data, each derived figure explained; also the second pass of decision 0034.

- Requirement: [requirement.md](derived-repayments/requirement.md), with [the redemption-units requirement](derived-repayments/requirement-redemption-units.md)
- Design: [derived-repayments-hld.md](../../specs/derived-repayments-hld.md), [redemption-units-hld.md](../../specs/redemption-units-hld.md); LLD sections 24 and 29
- Decisions: [0034](../../decisions/0034-redemption-units-second-pass.md), [0040](../../decisions/0040-derived-principal-repayments.md)
- Tasks: [tasks.json](derived-repayments/tasks.json)

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-25 |
| G2 | HLD, LLD, decisions, test IDs, plan | pending |
| G3 | Task DAG | pending |

## Scope in merge order

| Task | Scope | Test IDs |
|---|---|---|
| T0 | design documents | |
| T1 | second pass of decision 0034, not yet called | U-YLD-41 to 48 |
| T2 | `DerivedRepayments`, not yet called, and the validation | U-YLD-80 to 85 |
| T3 | stored `repayments`, table, texts, OpenAPI | U-SCR-70, 71, I-YLD-31 |
| T4 | both turned on, new calculation version, counts | U-YLD-86, 87, I-YLD-17, I-YLD-30, I-YLD-07 |
| R1 | owner: recompute and read each `Schedule checked` line | |
| T5 | close | |

T4 merges only after decision 0038's rule (its T6) and the web release that shows `scheduleNote`. Every merge deploys; T4 not between 20:00 and 22:00 IST. Agents never run the recompute. Decision 0037 is independent.

The analysis scripts and schedules are in a session scratchpad that may be cleared (`/private/tmp/claude-501/s/198608267012/scratchpad/`, `design40/v4.py` with `run4.py`, and `review232/`): T2 commits the schedules it needs as fixtures under `src/test/resources/fixtures/`, from the public read API if the scratchpad is gone.

## Task DAG

```mermaid
flowchart LR
  T0 --> T1
  T0 --> T2
  T0 --> T3
  T1 --> T4
  T2 --> T4
  T3 --> T4
  X[0038 T6 and web release] --> T4
  T4 --> R1 --> T5
```

## Pull requests

| Task | PR | Merge commit |
|---|---|---|

## Progress log

- 2026-12-25: design written; nothing merged.
