# Active plans

A change that takes more than one PR, or more than one session, gets a plan here before work starts. A one-PR change needs no plan; its PR description is enough.

- Name the file after the change: `<slug>.md`, matching the branch slug.
- Start with the goal, the decision record it implements (if any), and the PRs in order. Under each PR, list its scope and the test-case IDs it adds.
- Keep a short progress log at the end: what merged, what was found, and what changed in the plan. Update it in every PR of the change, so a new session can resume from the file alone.
- When the last PR merges, move the file to [`../completed/`](../completed) in that PR and record the outcome in [`implementation-status.md`](../implementation-status.md).

Active plans:

- [bond-screener-webapp](bond-screener-webapp.md): live screener endpoints for the bond screener webapp (decision 0011); its approved requirement is in [bond-screener-webapp/](bond-screener-webapp/requirement.md).

The original build plan is [completed](../completed/data-processing-service-implementation-plan.md).
