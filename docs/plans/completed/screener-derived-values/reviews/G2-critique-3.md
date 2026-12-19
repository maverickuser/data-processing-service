# G2 design critique, round 3

Critic: feature-flow:design-critic (same agent as rounds 1 and 2). Date: 2026-12-19.
Material: DPS worktree at `2368116` and web worktree at `4f2ad57`, both equal to origin/main, with uncommitted design changes. The review was read-only, and no `make` target ran.

Verdict: **clean.**

## Round-2 status

- R1: resolved. `requirement.md` has a G2 answers table, and AC-1, AC-2 and AC-6 carry amendment notes.
- R2: resolved. LLD 20.12, the HLD risk row and DPS tech debt say "proposed at G2; owner to confirm" for the ₹0 shown on a bond that is still live.
- S1: resolved.
- S2: resolved (web LLD §1 and 4.2, decision 0011, AGENTS.md).
- S3: resolved. The D-0 and W-0 status rows are "in progress" and list only the checks that ran.

## New finding

| ID | Label | Finding | Fix |
|---|---|---|---|
| T1 | suggestion | The AC-1 note credits the negative `new_face_value` rule to G2-OQ-1, and the G2-Q2 row credits the "nothing traded: whole window" rule to the owner. Both came from the design, not from the owner's answers. | Mark them "(design, for approval at G2)". |

## Open owner questions at G2

- OQ-3: approval of the wording.
- R2: confirm or decline accepting the ₹0 shown on a live bond.
