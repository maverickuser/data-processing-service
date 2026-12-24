# Active plans

A change that takes more than one PR, or more than one session, gets a plan here before work starts. A one-PR change needs no plan; its PR description is enough.

- Name the file after the change: `<slug>.md`, matching the branch slug.
- Start with the goal, the decision record it implements (if any), and the PRs in order. Under each PR, list its scope and the test-case IDs it adds.
- Keep a short progress log at the end: what merged, what was found, and what changed in the plan. Update it in every PR of the change, so a new session can resume from the file alone.
- When the last PR merges, move the file to [`../completed/`](../completed) in that PR and record the outcome in [`implementation-status.md`](../implementation-status.md).

Active plans:

- [bond-page-data.md](bond-page-data.md): the bond page's stored fields, industry filter, search over bond names, Previous and Next, and the reprocessing of stored source files (decisions 0022 to 0026), with its approved requirement in [bond-page-data/](bond-page-data/requirement.md). Ships after `bond-yield`.
- [yield-price-basis.md](yield-price-basis.md): the price basis of each bond's BSE close, BSE's reported trades (`icdm`) as a dataset and yield calculation version 2 (decisions 0027 to 0029; design approved at G2 and G3 on 2026-12-22), with its approved requirement in [yield-price-basis/](yield-price-basis/requirement.md). Ships after `bond-page-data`.
- [schedule-partial-as-final.md](schedule-partial-as-final.md): a kept partial redemption that zeroes the outstanding face value is the final redemption for the yield, proven issue-level amounts are scaled to one bond, and a redemption total below half the face value is `MISSING_FUTURE_AMOUNTS` (decision 0031, calculation version 3), with its approved requirement in [schedule-partial-as-final/](schedule-partial-as-final/requirement.md). Ships after `yield-price-basis` D-2b2.
- [yield-near-maturity.md](yield-near-maturity.md): no yield shown for a record settling fewer than 91 days before the final redemption, reason `TOO_CLOSE_TO_MATURITY` (decision 0032, calculation version 4; G2 passed 2026-12-24), with its approved requirement in [yield-near-maturity/](yield-near-maturity/requirement.md).
- [screener-refresh.md](screener-refresh.md): the screener copies reload after a manual yield recompute, through a data-generation counter (decision 0033), with its approved requirement in [screener-refresh/](screener-refresh/requirement.md).

The bond yield plan (decisions 0020 and 0021) is [completed](../completed/bond-yield.md) as of 2026-12-22, with its approved requirement in [bond-yield/](../completed/bond-yield/requirement.md).

The screener derived values plan (decision 0016) is [completed](../completed/screener-derived-values.md) as of 2026-12-19, with its approved requirement in [screener-derived-values/](../completed/screener-derived-values/requirement.md).

The bond screener plan (decision 0011) is [completed](../completed/bond-screener-webapp.md) as of 2026-12-06, with its approved requirement in [bond-screener-webapp/](../completed/bond-screener-webapp/requirement.md).

The original build plan is also [completed](../completed/data-processing-service-implementation-plan.md).
