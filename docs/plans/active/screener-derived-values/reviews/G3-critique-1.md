# G3 plan critique, round 1

Critic: feature-flow:design-critic (plan mode). Date: 2026-12-19.
`dag.py validate`: ok, 11 tasks, 4 stacks, 3 justified warnings. The waves match the plan's DAG block.

Verdict: **changes needed.** C1 to C5 are required. The DAG's shape, merge order, line budgets and deploy safety hold.

| ID | Label | Task | Finding | Fix |
|---|---|---|---|---|
| C1 | required | W-1 | The list and facets shape checks are tested in `client.test.ts` (U-WEB-02), which is not among W-1's IDs. | Add U-WEB-02 to W-1, and extend the U-WEB-02 row for decision 0011. |
| C2 | required | W-1 | W-1's documents to update leave out the web LLD's Authority line and §5 version text, which become false when W-1 merges. | Add both to W-1, with 1.5.0 and D-2's merge commit. |
| C3 | required | W-2 | W-2 creates `priceAge.ts`, but the AGENTS.md entry for it is given to W-3. The stale rule is named in two AGENTS.md places. LLD §11 lacks U-WEB-33. | W-2 updates both AGENTS.md mentions and LLD §11. W-3 adds only `faceValue.ts` and `liquidity.ts`. |
| C4 | required | W-0 | The web status row and the tasks.json note still name the old branch. | Correct both. |
| C5 | required | W-4/D-3 | Web `docs/README.md` and web plan line 5 link the DPS requirement under `active/`, and D-3 then moves it, so both links break. | Point both at the DPS HLD. |
| C6 | suggestion | D-1b | The scheduler runs on every live details request, so its new tracking must never throw. | Add that to the acceptance, keep the details tests green, and narrow the title. |
| C7 | suggestion | D-2 | The G2-R2 guard is tested only in the domain. | Add use-case cases for a matured and a not-matured row with a full redemption. |
| C8 | suggestion | D-2 | "I-SCR-15a not rerun" contradicts `load.yml`, which runs it, informationally, on the PR. | Reword to say it runs informationally. |
| C9 | suggestion | D-0 | HLD §8 step 3 still says D-1. | Say D-1a, D-1b, then D-2. |
| C10 | suggestion | W-3 | The How to buy warning lines get no browser or axe check until W-4. | Move those I-WEB-19 cases into W-3. |
| C11 | suggestion | several | The "mark implemented" catalogue edits do nothing, and W-1 should state that the existing tests pass with the new required properties. | Reword. |
| C12 | question | merges | Which merges deploy and which use `[skip ci]`. | Owner to decide at G3. |
