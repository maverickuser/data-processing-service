# Active plans

A change that takes more than one PR, or more than one session, gets a plan here before work starts. A one-PR change needs no plan; its PR description is enough.

- Name the file after the change: `<slug>.md`, matching the branch slug.
- Start with the goal, the decision record it implements (if any), and the PRs in order. Under each PR, list its scope and the test-case IDs it adds.
- Keep a short progress log at the end: what merged, what was found, and what changed in the plan. Update it in every PR of the change, so a new session can resume from the file alone.
- When the last PR merges, move the file to [`../completed/`](../completed) in that PR and record the outcome in [`implementation-status.md`](../implementation-status.md).

Active plans:

- [derived-repayments.md](derived-repayments.md) — yields from a repayment the published interest proves (decisions 0034 and 0040)
- [bond-page-data.md](bond-page-data.md): the bond page's stored fields, industry filter, search over bond names, Previous and Next, and the reprocessing of stored source files (decisions 0022 to 0026), with its approved requirement in [bond-page-data/](bond-page-data/requirement.md). Ships after `bond-yield`.
- [yield-price-basis.md](yield-price-basis.md): the price basis of each bond's BSE close, BSE's reported trades (`icdm`) as a dataset and yield calculation version 2 (decisions 0027 to 0029; design approved at G2 and G3 on 2026-12-22), with its approved requirement in [yield-price-basis/](yield-price-basis/requirement.md). Ships after `bond-page-data`.
- [yield-near-maturity.md](yield-near-maturity.md): no yield shown for a record settling fewer than 91 days before the final redemption, reason `TOO_CLOSE_TO_MATURITY` (decision 0032, calculation version 4; G2 passed 2026-12-24), with its approved requirement in [yield-near-maturity/](yield-near-maturity/requirement.md).
- [schedule-repair.md](schedule-repair.md): repair a payment schedule only where the bond's terms prove it (decision 0038, next free calculation version, expected 6; G1 and G2 approved 2026-12-25, G3 pending), with its requirement in [schedule-repair/](schedule-repair/requirement.md).

The no-yield reasons plan (decision 0039) is [completed](../completed/yield-reasons.md) for this repository as of 2026-12-25, with its approved requirement in [yield-reasons/](../completed/yield-reasons/requirement.md).

The trading chart plan (decision 0045) is [completed](../completed/bond-trading-chart.md) as of 2027-01-02, except the owner's alarm check (T6), with its approved requirement in [bond-trading-chart/](../completed/bond-trading-chart/requirement.md).

The partial redemption as final plan (decision 0031, calculation version 3) is [completed](../completed/schedule-partial-as-final.md) as of 2026-12-24, with its approved requirement in [schedule-partial-as-final/](../completed/schedule-partial-as-final/requirement.md).

The screener refresh plan (decision 0033) is [completed](../completed/screener-refresh.md) as of 2026-12-24, with its approved requirement in [screener-refresh/](../completed/screener-refresh/requirement.md).

The bond yield plan (decisions 0020 and 0021) is [completed](../completed/bond-yield.md) as of 2026-12-22, with its approved requirement in [bond-yield/](../completed/bond-yield/requirement.md).

The screener derived values plan (decision 0016) is [completed](../completed/screener-derived-values.md) as of 2026-12-19, with its approved requirement in [screener-derived-values/](../completed/screener-derived-values/requirement.md).

The bond screener plan (decision 0011) is [completed](../completed/bond-screener-webapp.md) as of 2026-12-06, with its approved requirement in [bond-screener-webapp/](../completed/bond-screener-webapp/requirement.md).

The original build plan is also [completed](../completed/data-processing-service-implementation-plan.md).
