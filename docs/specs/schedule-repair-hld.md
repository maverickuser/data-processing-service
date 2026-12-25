# Schedule repair — high-level design

Status: proposed (G2 pending) · Requirement: [requirement.md](../plans/active/schedule-repair/requirement.md) · Decision: [0038](../decisions/0038-schedule-repair.md) · This repository's design: [LLD](structured-file-processing-lld.md) section 28.

## 1. Problem and goals

Some NSDL payment rows contradict the bond's terms and produce a wrong yield. Repair what the terms prove (AC-1 to AC-3), refuse the rest with a reason (AC-4), leave bonds with incomplete terms alone (AC-5), and explain every change (AC-6 to AC-9).

## 2. Non-goals

See the requirement's "Out of scope". No estimate of an unpublished amount; no change to stored NSDL rows; no browser arithmetic.

## 3. Context

The yield is built by `YieldCashFlows.build` from the stored `SCHEDULE` rows (LLD 24.3). The payment table of the bond page is built separately from the same rows by `CashFlowScheduler` (LLD 20.12). The only terms stored are the coupon rate (which the bhavcopy may override, decision 0004), the coupon type, the dates and the face value. The interest frequency shown today is **inferred from the payment dates** (LLD 20.6), so it cannot test those dates.

### Evidence (2026-12-25, read-only, existing files)

- A first measurement flagged 113 of the screener's bonds, 57 with a yield. It inferred the frequency from the rows under test, so its counts are an indication only. For example it flagged `INE053F07538`, whose final ₹29.79 is a correct pro-rated coupon at its second category's rate (8.3%).
- A prototype of the rule below, run on the stored NSDL coupon files available locally (869 of 1,808 screener ISINs), gave: 10 repaired, about 12 refused (11 of them show a yield today), the rest unchanged. The prototype is not the specified code (it did not check the day count the same way, did not apply STRPP, perpetual or moved-payment exclusions, and simplified scaling), so these are estimates. It also predates the guards added after critique (stored-rate and last-coupon confirmation, record dates, premium and `OTHER` exclusions, the long-final cases). I-YLD-25's real bonds pin the outcomes.

## 4. Design

This design and its gates cover data-processing-service. The site's design (its plan and decision record) is not written; T3, the merge that first writes a repair or the new reason, is held until that design is approved and the site is released.

### 4.1 Components and responsibilities

| Repository | Package | Responsibility | |
|---|---|---|---|
| data-processing-service | `contracts/`, `mapping`, `publication` | NSDL contract v6 captures the terms; stored on `securities` | changed |
| data-processing-service | `bondyield.domain` | `CouponTerms` (parsing, completeness), `ScheduleCheck` (the rule), repaired payments | new |
| data-processing-service | `screener.domain` | `ScheduleRepair` (stored value), applying it to `CashFlowTable`, the texts | new and changed |
| data-processing-service | `bondyield.adapter.persistence`, `screener.adapter` | store and read `security_yields.schedule_repair`; API fields | changed |
| bond-screener-web | list, bond page | render the info mark, text and row labels; the new reason's text | changed (its own plan and decision, not written here) |

### 4.2 Data flow

```mermaid
flowchart TD
  N[NSDL files] -->|contract v6| S[(securities: terms)]
  N --> F[(security_cash_flows: as published)]
  S --> B[YieldCashFlows.build]
  F --> B
  B -->|existing reason| R[as today]
  B -->|built| E{terms complete and bond covered?}
  E -->|no| R
  E -->|yes| C{ScheduleCheck}
  C -->|agrees| R
  C -->|provable| P[repaired cash flows] --> Y[solve]
  C -->|other mismatch| X[SCHEDULE_DIFFERS_FROM_TERMS]
  Y --> T[(security_yields + schedule_repair)]
  X --> T
  T --> L[list: scheduleNote]
  T --> D[bond page: note, labelled rows, totals]
```

A failure inside the rule is contained per summary as `CALCULATION_ERROR` (LLD 24.7).

### 4.3 Interfaces and contracts

| Contract | Change | Consumers | Compatibility |
|---|---|---|---|
| `nsdl-security-json` / `-mapping` v6 | ten new scalars | this service | version bump; queued v5 jobs fail after release, so deploy with no NSDL job queued |
| read OpenAPI, next free version (1.12.0 at writing) | reason `SCHEDULE_DIFFERS_FROM_TERMS`; `scheduleNote` on a bond row; `repair` on a payment | bond-screener-web | additive; the site shape-checks `reason` as text |
| `security_yields` | column `schedule_repair`, wider reason checks | this service | additive |

### 4.4 Data and state

Next free Flyway number (V20 at writing): nullable `TEXT` term columns on `securities`, `schedule_repair JSONB` on `security_yields`, three reason checks widened as in V19. No backfill in SQL: terms arrive by reprocessing stored NSDL files (decision 0026), outcomes by the recompute. Retention unchanged.

## 5. Alternatives considered

- **Write generated rows into `security_cash_flows`.** Rejected: rows are append-only and source data; a generated row could never be withdrawn when NSDL corrects itself.
- **Infer the terms from the rows** (the measurement's method). Rejected: the rows cannot prove themselves wrong.
- **Recompute the repair when the bond page is read.** Rejected: the table and the stored yield could then come from different inputs or releases.
- **Repair bond by bond from a reviewed list.** Rejected: does not follow new data and hides the rule.
- **Refuse every mismatch.** Rejected by the owner's decision.

## 6. Non-functional design

- **Observability.** `scheduleRepaired` and `scheduleMismatch` on `Yields recorded`, `Yields recomputed`, `Yield recompute batch`; one `Schedule checked` line per repaired or mismatched bond, with a runbook step; metric `YieldComputation{Outcome=SCHEDULE_DIFFERS_FROM_TERMS}` and `ScheduleRepairs{Trigger}` (LLD 28.6). No alarm: data conditions; a defect raises the existing `yield-calculation-errors` alarm. Tracing unchanged.
- **Reliability.** Pure function inside the existing transactions; no new call, retry or queue. A rerun gives the same record. A recompute interrupted resumes as today (LLD 24.8).
- **Performance.** One pass over a bond's payments; I-YLD-07's gates unchanged. Copy memory grows by the notes only. Cost: none beyond one reprocess and one recompute.
- **Security.** No IAM change. Term texts are NSDL's instrument terms (no personal data); they are never logged; the API sends generated texts, not NSDL's strings.
- **Compatibility and rollout.** Section 8.

## 7. Test strategy

Small tests for parsing, completeness, each repair and each mismatch (AC-1 to AC-5) with real bonds; medium tests for the contract, migration, write path, reads and recompute (AC-6, AC-7, AC-9). IDs: U-CON-12, U-MAP-10, U-YLD-60 to U-YLD-74, U-SCR-60 to U-SCR-63, I-JSON-20, I-DB-20, I-YLD-25, I-YLD-26, I-READ-20, I-SCR-30 (testing strategy, "Schedule repair"). AC-8 is the web's tests.

## 8. Rollout and merge order

Each merge to this service's `main` deploys (`deploy.yml`, then `smoke.yml`).

| # | Merge or step | Effect | Holds |
|---|---|---|---|
| 1 | T1: contract v6, migration, term storage | terms captured from now | no NSDL job queued; quiet window of LLD 27.2; **deployed by 2027-01-15** with step 2 |
| 2 | Owner: "Reprocess sources", `NSDL`, a new label | terms for bonds with stored files | done by 2027-01-15 |
| 3 | T2: reason value, record column written as `NULL`, read fields | API ready | |
| 4 | Web design, then web release | texts, info mark, row labels | |
| 5 | T3: the rule, calculation version 7 | new records use it | decision 0034 on `main` (not 0037, which is proposed); next free calculation version taken at merge (expected 7); web released; not 20:00 to 22:00 IST |
| 6 | Owner: "Recompute yields", then the runbook of LLD 28.9 | all records version 7 | |

Rollback: revert T3 and rerun the recompute. T2's upsert always writes `schedule_repair`, so the recompute clears every stored repair. T1 and T2 stay. No feature flag. Fetching missing NSDL files again is deferred and not part of this release; a bond without stored terms is unchanged.

**File expiry.** The fetch service keeps run files 30 days. From local records (no AWS call for this design): 819 NSDL coupon files listed on 2026-12-20 expire about 2027-01-19; manual runs recorded since (15 on 21 Dec, 127 on 22 Dec, 87 on 23 Dec, 55 on 24 Dec; possibly incomplete) expire about 20 to 23 January. Reprocessing skips a job submitted more than 29 days before (from 18 January for the 20 December jobs), so 15 January is the latest safe date. A group whose latest completed job is itself an earlier reprocess (decision 0026) carries that later submission date while its files are the original ones: it is admitted and may fail `SOURCE_NOT_FOUND`, changing nothing. Whether such jobs exist is `pending` (the owner's run records).

## 9. Risks and decided questions

| Risk | Mitigation |
|---|---|
| A bond that shows a yield today is refused | Narrow eligibility, tolerance of LLD 28.3, per-bond log line and the owner's reading of it after the recompute |
| NSDL files expire before the reprocess | T1 is first and small; unreprocessed bonds behave as today |
| About half the screener's ISINs may have no stored file | Unchanged behaviour; refetch deferred |
| Free-text terms parsed wrongly | Closed patterns; a repair also needs the stored rate and a published full coupon to agree |
| The price basis moves for some bonds | Visible in `Price basis changed`; read after the recompute (LLD 28.9) |
| Parallel designs: decision 0034 (version 6 per decision 0035) and decision 0037 (proposed) edit the same sections and numbers | T3 last; numbers taken at merge |

**Open questions: none.** Each was settled on the design's cautious default under the owner's standing instruction of 2026-12-25; none was answered one by one, so the owner may revisit them.

1. A rate stated two ways: only a missing coupon or a full coupon for a short period is refused.
2. REC `INE020B07IG5` and `INE020B07IH3` (redemption record date years early): no third repair here. Today they stay "Schedule unclear". Decision 0034's second pass (version 6) reads that record date as not stored, so they build, and this rule then corrects the final coupon (₹88.80 to the pro-rated amount).
3. Day count not published: incomplete terms, unchanged (`INE020B07HT0`, `INE523H07BQ9`).
4. Amortising, issue-level, partial-as-final, premium bonds: not checked.
5. Bonds that show a yield today may show none: accepted.
6. Blank amounts are not generated from the terms.
7. Tolerance: the larger of ₹1 and four days' interest.
