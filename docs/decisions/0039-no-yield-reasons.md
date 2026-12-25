# 0039. Say why each bond has no yield

Date: 2026-12-25. Status: proposed.

## Context

The list and bond page name only the reason code of a missing yield ("Unusual price", "Schedule unclear", "Not yet published"). The owner wants every such bond to read "Not applicable" with a specific reason behind an info mark. A review of 232 such bonds on 2026-12-25 found the causes; most follow from stored data ([requirement](../plans/completed/yield-reasons/requirement.md)).

## Decision

- The service words the reason: `noYieldReason`, a string on every screener bond, `null` exactly when `ytm.reason` is `null`. The site renders it and computes nothing.
- It is chosen by the ordered rules of LLD section 29 from stored data, when the screener copy loads and when one bond's details are read. Nothing new is stored: no migration, no recompute, no calculation version.
- No text is written for one ISIN. A rule states only what the stored data shows; where none applies, the reason code's fallback sentence is used. Causes the code cannot detect get the fallback or the price sentence their figures support; market-linked bonds are one such case, as are day and month swapped.
- A sentence attributes amounts and schedules to NSDL, and names NSDL only where its record is stored.
- The rules live in `bondyield`, behind a port in `screener.domain`, so they read the same resolved payments as the calculation.

## Consequences

LLD sections 20.6, 20.9 and 29; next free read OpenAPI minor (expected 1.14.0); one more copy load statement; tests in testing-strategy "No-yield reasons". Wording changes need only a service release. The site (its decision 0039) ships after this service. `ytm.reason` and yield figures are unchanged.
