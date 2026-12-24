# Requirement: partial-as-final redemption (schedule-partial-as-final)

Status: draft for gate G1, 2026-12-24.

## Restated requirement

Some amortising bonds have NSDL schedules in which every repayment, the last included, is labelled "Partial Redemption", although the repayments add up to the bond's outstanding face value. The yield calculator requires a `FULL_REDEMPTION` among the payments it keeps (`YieldCashFlows.datesAndKindsAreConsistent`, LLD 24.3 step 5.3), so it refuses these bonds with `INCONSISTENT_SCHEDULE` and the screener shows "Schedule unclear".

For the yield only, the calculator treats the kept repayment that brings outstanding principal to zero as the bond's final redemption; every other check runs unchanged. NSDL's stored data, the cash-flow read model and the bond page are not changed. This is a calculation rule change: a new calculation version (3), a decision record (0031) and a recompute run by the owner (LLD 24.7, 24.8).

## Acceptance criteria

- AC-1: When the kept payments of a summary hold no `FULL_REDEMPTION`, every kept redemption amount is known, and the cumulative total of the kept `PARTIAL_REDEMPTION` totals reaches the summary's `face_value` within the tolerance, the payment at which it does is the final redemption, and the yield computes (examples: `INE148I07WM8`, `INE0NES07287`, `INE148I07QX7`).
- AC-2: The tolerance is ₹0.01 times the number of kept redemptions, compared on payment totals (not principal), inclusive, in exact decimal arithmetic. A total outside it (`INE939X07267`: 99,472.19 against 88,889) stays `INCONSISTENT_SCHEDULE`.
- AC-3: The 15-day check against `redemption_date` applies to the promoted payment: `INE148I07NV8` (86 days) stays refused; 1-day gaps (`INE148I07TG6`, `INE148I07TQ5`) compute.
- AC-4: A kept payment due after the promoted one is refused as a payment after the final redemption.
- AC-5: When a kept redemption amount is missing, no promotion happens and the reason is what it is today; the rule never produces a value from incomplete amounts.
- AC-6: The promoted final redemption is used by every rule that reads "the final redemption": the short-final-period exemption in `ResolvedPayments` and the cumulative test in `AccrualTimeline`, through one shared rule.
- AC-7: Bonds that already have a `FULL_REDEMPTION` and compute in version 2 get identical figures. Every existing real-bond fixture entry stays byte-identical except the added `couponRate` field and three issue-level entries (`INE540P07400`, `INE658F08433`, `INE658F08490`) that now compute under the scaling rule; the test's calculation-version assertion becomes 3 (wording corrected at design review, 2026-12-24).
- AC-8: `BondYieldCalculator.VERSION` becomes 3, with decision record 0031; LLD 24.3, the HLD, decision 0021's dependent text and the testing strategy are amended.
- AC-9: The bond page keeps NSDL's own label (`PARTIAL_REDEMPTION`) and today's outstanding face value; no OpenAPI change.
- AC-10: The yield log lines carry a count of records computed with the promoted final redemption (no ISINs, prices or amounts).
- AC-11: After the owner's recompute, the `INCONSISTENT_SCHEDULE` bond count falls by roughly the simulated 35 to 44, and no bond moves to `CALCULATION_ERROR`.

## Non-functional targets

- Correctness: exact `BigDecimal`; tolerance as AC-2; never a value from incomplete or over-face amounts.
- Performance: within the existing I-YLD-07 gates (file 4 s, recompute 1.5 s).
- Observability: the count field in AC-10; no new alarm (the existing `yield-calculation-errors` alarm covers calculation errors).
- Security/PII: no new data; log lines hold counts only.
- Compatibility: no contract change; price-basis thresholds unchanged.
- Rollout: merge, Deploy and Smoke, then the owner runs "Recompute yields" (a second recompute; the 2026-12-24 one ran on version 2). Not between 20:00 and 22:00 IST.

## Out of scope

Total-only final repayments (issue-level amounts and low redemption totals are in scope since the [amount-fixes addendum](requirement-amount-fixes.md)), schedules without any redemption entry, payments after the final redemption, perpetual bonds, and changes to NSDL ingest or the bond page.

## Decisions (owner, 2026-12-24)

- The rule lives in the yield calculator, not at NSDL ingest.
- Tolerance: one paisa per kept instalment.
- The promoted final redemption feeds every final-redemption rule.
- Add a count field to the yield log lines.
- Defaults taken from the analysis: promote only when all amounts are known; promote the zeroing payment, so later payments refuse the bond; the recompute rewrites price-basis decisions as it does today.

## Assumptions

The comparison uses the summary's BSE `face_value` (outstanding face), never the original face or the page's figure; no stored face value means no promotion.
