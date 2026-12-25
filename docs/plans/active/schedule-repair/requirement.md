# Schedule repair — requirement

Status: written 2026-12-25 from the owner decision below. G1: **approved 2026-12-25** under the owner's standing instruction ("just do it, implment and merge and eploy ot"), recorded on the orchestrator's instruction. The design's open questions took their cautious defaults (HLD section 9).

## Owner decision (2026-12-25)

> When a bond's terms and NSDL's payment rows disagree, repair only what the terms prove (a missing final or interim coupon; a final short period paid as a full period), show no yield with a specific reason for any other mismatch, and add an info mark explaining the repair: what was changed and why, on the screener list and bond page; the bond page payment table shows generated or corrected rows labelled, so totals match the yield. Bonds with incomplete terms behave as today.

## Problem

NSDL's payment rows for some bonds contradict the bond's own terms, and the yield is solved over the rows as published. Example: NHAI `INE906B07DF8` (8.75% annual, "final interest at the time of maturity") lists no interest after 15 March 2028 although it redeems on 5 February 2029, and shows a yield of -1.26%; with the coupon of ₹78.39 the terms require, about 2.09%. REC `INE020B07GX4` pays a full year's ₹73.80 for the 18 days from 1 to 19 December 2027; the terms give ₹3.63.

## Acceptance criteria

| ID | Criterion |
|---|---|
| AC-1 | A final coupon that the terms require and the rows do not hold is added to the yield's cash flows. |
| AC-2 | A missing interim coupon is added, only when the next published coupon is exactly what the terms give for its own period (one full coupon, or the short final one). |
| AC-3 | A final short period paid as a full period is replaced by the pro-rated coupon. |
| AC-4 | Any other disagreement gives no yield, with a reason specific to schedules that differ from the terms, and a text saying what differs. Nothing is repaired in part. |
| AC-5 | A bond whose stored terms are incomplete, or that the rule does not cover (see the LLD, section 28.2), gets the figures it gets today. |
| AC-6 | A repaired or mismatched bond carries an info mark on the screener list and the bond page saying what was changed or differs and why. |
| AC-7 | The bond page's payment table labels every added or corrected row, shows what NSDL published, and its totals include the repaired amounts the yield used. |
| AC-8 | The browser computes nothing and words nothing from numbers: the API sends the flags, amounts and texts. |
| AC-9 | Stored NSDL cash flows are never changed. |

## Non-functional targets

| Area | Target |
|---|---|
| Performance | The existing gates of I-YLD-07 hold (4 s for the 450-bond file, 1.5 s for the 250-summary recompute). |
| Observability | Counts of repaired and mismatched records on the existing yield log lines and in metrics. No new alarm. |
| Security | No new IAM permission, route or secret. |
| Compatibility | Additive API and schema changes; the site is released before a new reason is written. |

## Out of scope

Blank or missing **amounts** on listed rows (still `MISSING_FUTURE_AMOUNTS`; never estimated), category-dependent rate selection, premium redemptions, schedules with an `OTHER` payment, fetching missing NSDL files again (deferred), step rates, compounding and index-linked bonds, perpetuals, STRPPs, amortising and issue-level schedules, wrong record dates, and the fetch service.

## Decided questions

None open. The defaults taken are recorded in the [HLD](../../../specs/schedule-repair-hld.md), section 9.
