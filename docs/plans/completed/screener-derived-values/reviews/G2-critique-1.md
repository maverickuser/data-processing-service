# G2 design critique, round 1

Critic: feature-flow:design-critic (independent; high effort). Date: 2026-12-18.
Material: DPS worktree `docs/screener-derived-values` at origin/main `2368116` (uncommitted design); web worktree at `d9b0410`, which is one commit behind origin/main `2e1551c` (#38).

Verdict: **changes needed.** C1 is blocking; C2 to C5 are required.

## Findings

| ID | Label | Finding | Fix |
|---|---|---|---|
| C1 | blocking | The web design was written on a stale branch. #38 (origin/main `2e1551c`) already uses web decision number 0010 (compact, dismissible notices). It also changed the stale banner's text to "Prices as of D MMM YYYY, the latest trade on record (N days ago).", gave `StaleBanner` the props `dismissedFor`/`onDismiss`, stored `staleDismissedFor`, rewrote U-WEB-10 and I-WEB-08, and added a second U-WEB-27. The design reuses 0010, keeps the old banner text and drops the dismissal. | Rebase onto `2e1551c` and renumber the web record to 0011 everywhere (DPS HLD, decision 0016, requirement). `staleBannerText` produces #38's text from the API fields; keep the dismissal and remove only `now`. Merge the test-row edits into #38's versions, and renumber the duplicate U-WEB-27 or record it as tech debt. |
| C2 | required | HLD §8 step 4 and §9 say DPS production may not be deployed. The status file's #121 row records a deploy and smoke on 2026-12-18, so it is. The file's own "Deployment" section is stale. The proposed gate (a green smoke) cannot show the new fields, because the smoke tests send no origin secret. | Cite the #121 row. Update the Deployment section in D-0. The W-1 gate becomes a live request through `https://bonds.kagent.app/v1/screener/facets` showing `stale` and `latestTradeAgeDays`; drop the smoke alternative. Same in the web record. |
| C3 | required | Neither design PR updates its `implementation-status.md`, which both repositories require in every PR (precedent #95 did). | Add a D-0 row in DPS and a W-0 row in the web. |
| C4 | required | Two face-value lines claim more than the data shows. (a) ORIGINAL_FACE_VALUE "no part repayment due by {asOfDate} is on record" is false for a bond with part repayments only in the INTEREST list, which still shows PART_REPAYMENT. (b) LAST_TRADE "the depository has none on record" is false on the OQ-1 path. HLD row 219 says the wording is qualified when it is not. | "As issued; NSDL's payment schedule shows no part repayment due by {asOfDate}". "From the exchange's record of the last trade on {date}", with no depository clause, or a separate source value for the OQ-1 path. |
| C5 | required | Web testing-strategy rows U-WEB-10, U-WEB-14 and U-WEB-27 have notes appended that contradict their own text (the `staleness.test.ts` rule, "Not on record" outstanding principal in the row detail, the "Total you receive" label). | Edit the rows in place. |
| C6 | suggestion | `ScreenerControllerTest.FORBIDDEN_WORDS` bans `outstanding` and `source`, and the details guard asserts neither appears in the body (line 237, backing LLD 20.1's "no field sources"). | Rename `source` to `basis` or `rule`, and state exactly how U-SCR-07's guard changes. |
| C7 | suggestion | The data is BSE only, and `traded_volume` is optional, so the thin-trading line can contradict "That trade was 2 days ago". | Say "No units traded on BSE in the 3 months up to {date}…" and "BSE market days". |
| C8 | suggestion | With no close price, "That trade was N days ago" refers to nothing. At age 0 the sentence ends "…on 18 Dec 2026, today." | Use "Its last trade was on {date}, {age}." and put the age in parentheses. |
| C9 | suggestion | "In all from the payments still due" assumes the schedule is complete, and ignores record dates. | Say "from the payments on record that are still due", and mention the record date in sentence 4. |
| C10 | suggestion | A moved full-redemption date can show ₹0 "Fully repaid" for a bond that is still live. | Extend the tech-debt row and word it "Fully redeemed: due on {changedOn}". Optionally, rule 2 applies only to matured rows. |
| C11 | suggestion | `original_face_value` is mapped from NSDL issuePrice, which is not the face value for discount or premium issues. | Record it as a risk and as tech debt. |
| C12 | suggestion | `new_face_value` has no sign check, but the OpenAPI says `minimum: 0`. | A negative followed value is treated as unknown. Add the case to U-SCR-22. |
| C13 | suggestion | The web plan says W-2 to W-4 can run in any order, but W-4's tests assert W-2's and W-3's outputs. The plan has no close-out step. | Fix the order or move the assertions. Add the move to `completed/` in the last PR. |
| C14 | suggestion | The owner's "no arithmetic of any kind" rule is not in web AGENTS.md's Thin client invariant. | Add it. |

## Assessment of the architect's choices

- OQ-1 (a): fits G1 Q5. However, the bhavcopy value may itself be the original face value, so (b) null is more honest. If (a) is chosen, C4(b)'s wording fix goes with it.
- OQ-2 (a): sound.
- `youGetBack`: sound.
- "Total of these payments": sound.
- Decision record in the design PR: matches the #95 precedent, subject to C3.
- Deferring the OpenAPI to D-2: sound.
- Nullability is consistent across the documents. The age computation and the B6 definitions match the ACs. Each AC has tests.

## Questions for the owner

- Q1: matured or fully repaid bonds show "₹0 fully repaid" alongside "you pay about ₹X".
- Q2: a bond issued during the chart window counts its pre-issue market days as days without a trade.
- Q3: whether choosing word forms ("1 bond" / "N bonds", "today", "it" / "them") counts as formatting or as a comparison under AC-8.
