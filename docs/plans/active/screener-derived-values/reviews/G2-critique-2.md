# G2 design critique, round 2

Critic: feature-flow:design-critic (same agent as round 1). Date: 2026-12-19.
Material: DPS worktree at origin/main `2368116` and web worktree at origin/main `4f2ad57` (#38 and #39 included). Both have uncommitted design changes.

Verdict: **not clean.** R1 and R2 are required and both are small text fixes. Every round-1 finding (C1 to C14) is resolved, and the revision adds no new blocking problem.

## Round-1 status

C1 to C9 and C11 to C14 are resolved. C10's wording and its tech-debt row are applied, but the documents claim an acceptance by the owner that is not recorded (R2). The owner's G2 answers Q1, Q2, Q3, OQ-1 and OQ-2 are applied consistently, except that the requirement does not record them (R1).

## Findings

| ID | Label | Finding | Fix |
|---|---|---|---|
| R1 | required | `requirement.md` carries an amendment note only on AC-6. AC-2 still says `youReceive` equals `totalForQuantity.total`, although OQ-2(a) makes it null when no payment is listed. AC-1 still reads "else `original_face_value`", against OQ-1(a) and the negative-value rule. Q1 is not recorded, and "owner answer Q2" is ambiguous with G1's Q2. | Add "Amended at G2 (2026-12-19)" notes to AC-1 and AC-2. Add a table of G2 answers (G2-Q1 to G2-Q3, G2-OQ-1, G2-OQ-2) and cite those labels. |
| R2 | required | The LLD 20.12 bullet, HLD line 226 and the DPS tech-debt row each say the owner accepted the risk that a moved full redemption shows ₹0 for a bond that is still live. The record shows no such acceptance: G1 accepted only partial redemptions reported too early, and G2-Q1 is about display. | Label it "proposed at G2; owner to confirm" and ask the owner at G2. |
| S1 | suggestion | U-SCR-07 says `assertNoForbiddenField` covers volume-series bodies. It covers only list and facets, and it cannot cover volumes because `bucket` is banned there. | Say "list and facets bodies". |
| S2 | suggestion | The rule "a template is chosen by a null, a boolean or an enum" leaves out sentence 2's choice by whether `payments` is empty, and the statistics paragraph left out when there are no bars. | Add "or whether a list the API sent is empty" in web LLD §1 and 4.2, decision 0011 and AGENTS.md. |
| S3 | suggestion | The D-0 and W-0 status rows say "in review" with no PR, and list `make check-docs` as verified without that being confirmed. | Use "in progress" until the PR opens, and record the checks that ran on the final head. |

## Questions for the owner

OQ-3: approval of the wording. R2: confirm or decline accepting the moved-full-redemption risk.
