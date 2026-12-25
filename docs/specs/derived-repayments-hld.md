# Derived principal repayments — high-level design

Status: proposed · Requirement: [requirement.md](../plans/active/derived-repayments/requirement.md) · Plan: [derived-repayments.md](../plans/active/derived-repayments.md) · Decisions: [0040](../decisions/0040-derived-principal-repayments.md), [0034](../decisions/0034-redemption-units-second-pass.md) ([its design](redemption-units-hld.md))

The [LLD](structured-file-processing-lld.md) sections 24 and 29 are authoritative for behaviour.

## Goals and non-goals

Show a yield where the principal is provable from published data, with an info mark saying how. Not: guessing where data is missing or contradictory, changing stored cash flows or any figure shown today, a web computation.

## Design

| Component (`bondyield.domain` unless named) | Change |
|---|---|
| `DerivedRepayments` | new, pure: the walk of LLD 29.3 |
| `YieldCashFlows` | calls it after both passes refuse |
| `screener.domain.ScheduleRepair`, `ScheduleNote`, repaired table | `repayments`, three codes and texts (29.5) |
| `publication.domain.YieldCounts` | `principalDerived` |

```mermaid
flowchart TD
  T[publish or recompute] --> S[standard pass and section 28]
  S -->|computes or other reason| Y[store as today]
  S -->|missing amounts or inconsistent| P[second pass, decision 0034]
  P -->|computes| Y
  P -->|still refused| D[derived repayments, section 29]
  D -->|proved| R[solve, store figures and repair]
  D -->|declined| N[keep the refusal]
  R --> A[read API: scheduleNote, repair] --> W[web renders text]
```

**Contracts:** read OpenAPI next minor version, descriptions only; no new field, reason or enum. **Data:** no migration; `schedule_repair` JSON gains `repayments`.

**Web:** no computation and no new field. It needs only the 0038 release, which shows `scheduleNote` and labels rows with `repair`; bond-screener-web must confirm that its `ADDED` and `CORRECTED` labels do not say "interest" (these rows are principal) and show `text`.

## Alternatives considered

See decision 0040.

## Non-functional design

| Area | Mechanism |
|---|---|
| Observability | `principalDerived` count, `ScheduleRepairs{Trigger}`, `Schedule checked` line (29.6); no new alarm: a decline is a data condition |
| Reliability | pure code inside `ContainedCalculation`; idempotency and resume as LLD 24.7, 24.8; no new outbound call, so no timeout or retry |
| Performance | runs only for refused days, in memory, at most 2,500 round principals a row; I-YLD-07 gates unchanged |
| Security | not applicable: no IAM, route, secret or input change; logs carry no amounts |
| Compatibility | additive API text; read release before the writing release (29.5) |
| Cost | not applicable: no new resource |

## Rollout

One repository and a web confirmation. Every merge to `main` runs `deploy.yml` then `smoke.yml`; `load.yml` runs on `bondyield` and `screener` pull requests. Order relative to other work: decision 0038 first (its T4 to T6 still to merge; it takes the next free calculation version), then this (the following one, with 0034). Decision 0037 is independent and takes whichever version is next when it merges; no rule here reads the price basis it changes. Rollback: revert T4, recompute.

## Risks

| Risk | Mitigation |
|---|---|
| The guards were tuned on the data that proves them | U-YLD-85 regression; owner reads each derived bond; rollback |
| NSDL's principal is in truth different (premium, early call) | premium excluded; published amounts must not contradict |
| New data later contradicts a derived figure | every recompute or publication derives again from stored rows |
| 0038 check changes the reason of a bond first | derived only from the two reasons of 29.1 |

## Open questions

None for the design. The approved rules cover derived figures only; "Not applicable" reason texts for bonds that stay without a yield are not part of it.
