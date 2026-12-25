# Why a bond has no yield

Status: completed for this repository 2026-12-25 (branch `feat/yield-reasons`, T1 and T2 in one PR). T3, the site, is tracked by the web plan in bond-screener-web.

- Requirement: [requirement.md](yield-reasons/requirement.md)
- High-level design: [yield-reasons-hld.md](../../specs/yield-reasons-hld.md)
- Decision: [0039](../../decisions/0039-no-yield-reasons.md); LLD section 29
- Task source: [tasks.json](yield-reasons/tasks.json)

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-25 |
| G2 | HLD, LLD section 29, decision 0039, test IDs, this plan | pending |
| G3 | Task DAG and stack layout | pending |

## Scope in merge order

| Task | Scope | Test IDs |
|---|---|---|
| T1 | port, rules and sentences, not yet called (carries these design documents) | U-YLD-80 to U-YLD-83 |
| T2 | load, field, OpenAPI, log counts, implementation status; closes this plan into `completed/`, leaving T3 to the web plan | U-SCR-70, U-SCR-71, I-READ-21, I-SCR-31 |
| T3 | site: its design commit, resync, "Not applicable" and info mark; closes the web plan and updates its status file | U-WEB-55, I-WEB-32 |

Every merge deploys. T3 starts after T2 is merged and a live response carries the field.

## Task DAG

```mermaid
flowchart LR
  T1 --> T2 --> T3
```

## PRs

| Task | PR | Merge commit |
|---|---|---|

## Progress log

- 2026-12-25: design written; nothing merged.
- 2026-12-25: T1 and T2 built as one PR. Review fixes in LLD 29.2: rule 13 needs a kept partial redemption; rules 21 and 22 say the yield from NSDL's figures is negative; "not yet matured" is judged against the as-of date; rules 5 to 7, 10, 14, 15, 17, 18 and the `INCONSISTENT_SCHEDULE` fallback tightened to what their data proves.
