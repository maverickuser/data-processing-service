# Derived principal repayment — high-level design

Status: proposed · Requirement: [requirement.md](../plans/active/derived-repayments/requirement.md) · Plan: [derived-repayments.md](../plans/active/derived-repayments.md) · Decisions: [0040](../decisions/0040-derived-principal-repayments.md), [0034](../decisions/0034-redemption-units-second-pass.md) ([its design](redemption-units-hld.md))

The [LLD](structured-file-processing-lld.md) sections 24 and 30 are authoritative for behaviour.

## Goals and non-goals

Show a yield where the one repayment of the face value is proven by published interest, with an info mark. Not: instalments, guessing, changing stored cash flows or any figure shown today, web computation.

## Design

| Component (`bondyield.domain` unless named) | Change |
|---|---|
| `DerivedRepayment` | new, pure: LLD 30.2 |
| `YieldCashFlows` | calls it after both passes refuse |
| `screener.domain.ScheduleRepair`, note, repaired table | `repayment`, two codes and texts (30.4) |
| `publication.domain.YieldCounts` | `principalDerived` |
| `NoYieldRules` (decision 0039) | follows the pass that gave the reason (30.7) |

```mermaid
flowchart TD
  T[publish or recompute] --> S[standard pass and section 28]
  S -->|computes or other reason| Y[store as today]
  S -->|missing amounts or inconsistent| P[second pass, decision 0034]
  P -->|computes| Y
  P -->|still refused| D[derived repayment, section 30]
  D -->|proved| R[solve, store figures and repayment]
  D -->|declined| N[keep the refusal]
  R --> A[read API: scheduleNote, repair] --> W[web renders text]
```

**Contracts:** read OpenAPI next minor after 0039's, descriptions only. **Data:** no migration. **Web:** no computation, field or enum; it relies on the 0038 web release, which must confirm that its `ADDED` and `CORRECTED` labels do not say "interest".

## Alternatives considered

See decision 0040.

## Non-functional design

| Area | Mechanism |
|---|---|
| Observability | `principalDerived`, `ScheduleRepairs{Trigger}`, `Schedule checked` (30.5); no alarm: a decline is a data condition |
| Reliability | pure code inside `ContainedCalculation`; idempotency and resume as LLD 24.7, 24.8; no outbound call, so no timeout or retry |
| Performance | only refused days, in memory, one walk of the payments; I-YLD-07 gates unchanged |
| Security | not applicable: no IAM, route, secret or input change; no amounts or term texts logged |
| Compatibility | additive; reading release before writing release |
| Cost | not applicable: no new resource |

## Rollout

Every merge runs `deploy.yml` then `smoke.yml`; `load.yml` runs on `bondyield` and `screener` pull requests. Order: decision 0039 merges first (read-time, no version), decision 0038 (T5, T6; its own version), then this with 0034 (the following version). Decision 0037 is independent. The `docs/redemption-units` branch and its plan are retired: its design is carried here and must not be merged separately. Rollback: revert T4, recompute.

## Risks

| Risk | Mitigation |
|---|---|
| The evidence does not cover N2, stub rows or exclusions (LLD 30.6) | hand-checked fixtures; owner reads each derived bond |
| Principal in truth differs (premium, call) | exclusions; published amounts must not contradict |
| Terms not yet stored for a bond | it stays refused until the reprocess or a refetch |

## Open questions

1. NSDL's premium text `NA` (also `NIL`, `0`, `Not Applicable`) is stored as a premium, so decision 0038 and this rule exclude those bonds (`INE519Q08178`, `INE05F407DY4`). Read it as no premium, for both? Default: keep excluded.
