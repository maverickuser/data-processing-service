# Why a bond has no yield — high-level design

Status: proposed · Requirement: [requirement.md](../plans/completed/yield-reasons/requirement.md)

## 1. Problem and goals

232 bonds show no yield (25 December 2026), under short labels that do not say why. Goals: AC-1 to AC-4 of the requirement.

## 2. Non-goals

No change to any yield figure, reason code, calculation version or stored data.

## 3. Context

The stored record holds `xirr_reason` (LLD 24); the list copy and details send it (20.9, 20.12); the site words it (web LLD 4.2) and marks only `NO_CASH_FLOWS` (web decision 0022).

## 4. Design

### 4.1 Components

| Repository | Where | Change |
|---|---|---|
| data-processing-service | `bondyield.domain.NoYieldRules` behind `screener.domain.NoYieldExplainer` | New: the ordered rules (LLD 29.2) |
| data-processing-service | `screener` load, row, details, response, OpenAPI | `noYieldReason` |
| bond-screener-web | `domain/yield.ts`, list, bond page | "Not applicable" and `InfoMark` |

### 4.2 Data flow

```mermaid
flowchart LR
  DB[(securities, cash flows, security_yields)] --> L{xirr reason?}
  L -- no --> N[noYieldReason null]
  L -- yes --> R[NoYieldRules]
  R -- rule matches --> T[specific sentence]
  R -- none, missing value, or error --> F[fallback sentence of the code]
  T --> API[list and details]
  F --> API
  API --> WEB[Not applicable + info mark]
```

### 4.3 Contracts

Read OpenAPI next free minor (expected 1.14.0): `ScreenerBond.noYieldReason`, required, nullable string. Additive; the current site ignores it.

### 4.4 Data

None stored or migrated.

## 5. Alternatives considered

**Store the sentence in the yield record.** Needs a migration, a new calculation version and the owner's recompute for every wording change.

**Words in the site, chosen by finer reason codes and amounts.** More codes in the contract and the browser would have to hold rules; the requirement puts the text in the service.

**Hand-written text per ISIN (the review's list).** Goes stale when NSDL data changes.

## 6. Non-functional design

- Observability: one WARN and two fields on the copy load log (LLD 29.5). No metric, alarm or runbook entry: the failure mode is a generic sentence. Tracing: not applicable, no new boundary.
- Reliability: a defect in a rule never fails a load or request (29.5). The new statement is not contained: inside the existing transaction and 10-second timeout, its failure fails the load like any other load statement (I-SCR-31).
- Performance: one more statement, limited to bonds needing flows; I-SCR-31 holds the existing load budget (29.3).
- Security: no new IAM, route, secret or input. The text holds only values already public in the API.
- Compatibility: additive field; service first. Configuration: none.

## 7. Test strategy

Small: every rule and fallback (AC-4), row and details wiring (AC-3), site rendering (AC-1, AC-2). Medium: contract and PostgreSQL load (AC-3, performance), browser marks and axe (AC-2). IDs: U-YLD-80 to 83, U-SCR-70, U-SCR-71, I-READ-21, I-SCR-31; web U-WEB-55, I-WEB-32.

## 8. Rollout and merge order

Service T1, then T2; then web T3 (resync and render). Every merge deploys to production. No flag. Rollback: revert the site before removing the field.

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| A sentence overclaims | Rules state only stored facts; anything unproven falls back |
| Rules drift from the calculation | They reuse its resolved payments and cash flows; U-YLD-80 to 82 |
| Decisions 0034, 0037 or 0038 T6 move bonds between causes | Rules read current data; no text is per bond |
| Load grows | Statement limited by reason; I-SCR-31 |

Open questions: none blocking.
