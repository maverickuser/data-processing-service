# G3 plan critique, round 1, and its resolution

Date: 2026-11-28. Reviewer: the design critic (plan mode) on plan revision 1 (37 tasks). The findings below are as the orchestrator relayed them to the planner, together with the owner's decisions on the critic's open questions. The full critic report is kept by the orchestrator. Findings C3, C5, C15 and C18 were not passed to the planner separately; C4 and C6 arrived inside the owner's decisions U3 and U5. Resolved in plan revision 2 (41 tasks, 14 stacks).

## Owner decisions

| ID | Decision | Resolution |
|---|---|---|
| U1 | Price: assume `close_price` is per bond; no production scan, no guard | D2 removed, with every edge to it. The assumption is recorded in LLD 20.6 and in requirement assumption 3, citing `bse-debt-bhavcopy-csv-v2.yaml` lines 26 and 30 and the fixture `BSE_fgroup01012026.csv`, whose 6 rows with a close price are near their face value. Decision 0011 and HLD §9 are updated |
| U2 | D4 merges without waiting; the user grants the SSM permissions before their deploy | D4's `user_action` and `implementation-context-spec.md` say "merge is safe; `main` can't be deployed until the deploy role has the SSM permissions", with the actions and the parameter ARN |
| U3 | Index repair, option (c) | `IF NOT EXISTS` per script; `spring.flyway.postgresql.transactional-lock: false` (C4); I-DB-05 with a hard timeout; the deploy fails on an `INVALID` index; repair mode `{"repair": true}` through the deploy workflow's `repair_screener_indexes` input only. Updated in LLD 22.1 and 23.6, decision 0011 and the test catalogue; new I-DB-07. D3 is re-estimated at 170 lines |
| U4 | Split W12 | W12a (client and retries against the W4 view types, no DPS dependency); W12b (OpenAPI copy, generated types, `check-contracts`, C-WEB-01, C-WEB-02; after D17). W13, W16, W17 and W18 depend on W12a, and W19 on W12b |
| U5 | One DPS deploy at the end, by the user | C6 fix: `enable_screener_triggers` creates the screener routes and the warm-up target and permission only after alias promotion (LLD 23.6, decision 0011, D17 acceptance, I-ADM-07c). The lead plan records the bundled deploy, its prerequisites, a post-deploy checklist and the rollback order |

## Findings

| ID | Severity | Finding | Resolution |
|---|---|---|---|
| C1 | blocking | The webapp docs check (W3) would fail on targets named in AGENTS.md that do not exist yet | W2 defines `check-contracts`, `test-integration` and `check-infra` as failing stubs (exit 1, "arrives in W12b/W16/W14"), kept out of the webapp's `check` target and CI until their PR. This is in W2's acceptance and webapp LLD §9.1 |
| C2 | required | The webapp AGENTS.md map must list only what exists | Each task adds its own directory: W4 `src/domain`, W6 `src/components`, W11 `src/state`, W12a `src/api`, W12b `src/api/generated`, W14 `infra/application`, W16 `tests/e2e` |
| C4 | required | Concurrent builds hang under Flyway's transactional advisory lock | Part of U3 |
| C6 | blocking | `deploy.yml` applies new triggers before the alias moves, so the warm-up and the routes would first hit the old version | Part of U5 |
| C7 | required | `[skip ci]` skips `main`'s CI, so a squash could be an untested tree | Merge procedure in both plans: rebase onto the current `origin/main` and wait for green CI on that head before each merge |
| C8 | required | HLD §8 and the plan's scope list disagreed with the DAG | HLD §8 and the lead plan's scope list were rewritten in place, and the Refinements override section was deleted |
| C9 | required | New test IDs were missing from the catalogues | Added U-SCR-16, I-DB-07, I-ADM-07a–c, I-SCR-15a/b (DPS) and U-WEB-18–20 (webapp). Also in HLD §7, LLD 20.11, decision 0011 and webapp LLD §11 |
| C10 | suggestion | W14 tests site parts of I-INF-02 and I-INF-03 | Listed on W14 and W15, with a `test_scope` on each |
| C11 | required | Status-file rows and rebase conflicts | Every D3–D17 and W2–W19 task's acceptance adds its status-file row; rebase conflicts keep both rows |
| C12 | required | Both design branches had one name; the `refs/heads/` workaround | The webapp design branch is now `docs/bond-screener-web-design`, and the workaround was removed |
| C13 | required | I-SCR-15 in every integration run | JUnit tag `load`, a `test-load` Makefile target and a separate CI job on `screener/**` and `db/migration/**`: required on D8a and D16, informational after. The runner size is recorded; the seed is the design worst case |
| C14 | required | The load-time gate came too late | I-SCR-15a (load, CPU, heap, credits) in D8a, right after D8, gates D11. I-SCR-15b (latency) stays in D16. A miss stops for the user |
| C16 | suggestion | SD4 was one tall stack | Split into domain (D5–D7), then loader and holder (D8, D8a, D11) and filters and paging (D9, D10, D12a, D13b) in parallel, then D12b. The redundant edges D11→D8, D16→D3 and D17→D2 were dropped |
| C17 | required | Tasks close to the budget | Pre-split D12 (D12a facets, D12b use cases), D13 (D13a origin check, D13b parser) and W10 (W10a states, W10b layout and themes). W2 excludes the lockfile and docs from the count, and covers or excludes `main.tsx`. D17: the OpenAPI is outside the code budget, with a `yq` diff against the proposal and generated JSON. W17 and W18 may include UI fixes within budget |
| C19 | suggestion | Links pinned to the design branch | 14 links switched to `blob/main/` in both repositories |
| C20 | suggestion | Small items | Fixed the webapp plan table separator; `ci passed` as a required check is a user step; D13a adds a test origin secret to the `testsServeEveryRoute` profile, `FunctionStartupIT` and `PostgresIntegrationTest`; plan updates are committed in each task's PR; this file |

## Open after revision 2

- C14 interpretation: D9, D10, D12a and D13b do not wait for the I-SCR-15a gate. They are pure domain or parsing code over rows, and none of the gate's remedies changes them; the gate blocks D11, the first code that serves from the copy. If the critic meant every task after D8, D9's stack must also depend on D8a.
