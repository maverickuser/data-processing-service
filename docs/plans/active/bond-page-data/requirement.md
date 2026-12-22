# Bond page data: requirement

Status: approved at gate G1 on 2026-12-20. Lead repository: data-processing-service. Also changes bond-screener-web. data-fetch-service is not changed. Ships after `bond-yield`.

## Requirement

The live bond page (`https://bonds.kagent.app/?bond={isin}`) lacks data the prototype shows, and NSDL or BSE already send most of it. data-processing-service stores these fields, and the read API exposes them on the bond details, and on list rows, filters and search where the prototype uses them. The web replaces its "needs data" and "Not on record" placeholders with the values sent. The bond page gains Previous and Next, which move through the list the reader came from. Rows that already exist are filled by reprocessing the stored source files.

## Fields

Source shapes were profiled on the NSDL files of 808 bonds and the 46 bhavcopies of 13 Oct–18 Dec 2026.

| # | Field | Source | Shown |
|---|---|---|---|
| C1 | Industry, four levels | NSDL isin-details `macro`, `sector`, `industry`, `basicIndusrty` | Finest level (`basicIndusrty`, 27 values) as the list filter, facet and row subtitle; all four levels on the bond page |
| C2 | Issuer CIN, issuer nature, shares listed or not | isin-details `cin`, `issuerTypeNature` | "Shares listed" or "Shares not listed", from the CIN's first letter (L or U) only; issuer nature (NBFC, bank, other) |
| C3 | Mode of issue | instrument-details `modeOfIssue` | Public issue, private placement (EBP or not), bonus, scheme |
| C4 | Tax treatment | instrument-details `taxFree`, `incomeTaxSection` | Tax-free, with its section |
| C5 | Subscription dates | instrument-details `scheduledOpeningDate`, `scheduledClosingDate`, `actualClosingDate` | Open and close dates; "-" stays empty |
| C6 | Guarantee | instrument-details `creditEnhancement.guarantee`, `guaranteeDetails[]` | Guarantee status; each guarantor's nature and percent. Corporate and government guarantors are named; an individual shows as "Personal guarantee" |
| C7 | Bond names | NSDL `secType` (descriptive name); BSE bhavcopy `sc_name` (12-character short code) | `secType` as "Bond name", `sc_name` as "BSE short name"; search matches both |
| C8 | Call and put options, redemption type, defaulted redemption | redemptions.json `callOption`, `putOption`, `redemptionType`, `defaultedRedemption` | Option text as NSDL sends it. A first call or put date only when the text holds exactly one unambiguous date, otherwise none. `bond-yield` reads these to show "callable on D" or "callable (see terms)" |
| C9 | Former issuer names | isin-details `formerNameOne` to `formerNameThree` | On the bond page; search matches them |
| — | Previous and Next | Computed by the API | "3 of 779" with links, over the list's current filters and sort |

Not in scope:

- **C10, weighted average price:** the real bhavcopy has no such column.
- **`creditEnhanceDetails[]` and `creditEnhancementAvailed`:** placeholder-only in every file.
- **`instrumentDesc`:** about 200 characters of legal text, kept out of search.
- **The partial-redemption list `redemption[]`.**
- **BSE `Maturity Date`:** filled in only 96 of 18,935 rows.
- **The four items with no source,** such as the NSE symbol.

## Decisions (answered 2026-12-20)

| # | Question | Answer |
|---|---|---|
| 1 | Call and put options | Store the text, plus a date only when the text holds one unambiguous date. Show "callable on D", otherwise "callable (see terms)". Never compute dates from phrases like "66 months from allotment" |
| 2 | Filling existing rows | A new internal data-processing-service command reprocesses the stored raw files (no NSDL calls): the 808 NSDL sets and the 46 bhavcopies. The owner runs it before about 19 Jan 2027, when the raw files expire. The remaining bonds (about 900) are fetched again from NSDL at a slow pace |
| 3 | Industry level | The finest level (27 values) for the filter, facet and row subtitle; all four on the bond page |
| 4 | Guarantor names | Companies and governments only; "Personal guarantee" for individuals |
| 5 | Bond name and search | `secType` as the name and `sc_name` as the short name. `q` matches both and the former names, but not the legal description |
| 6 | Previous and Next | Through the flat list with its filters and sort, even when grouped by issuer. Hidden when the page is opened without a list |
| 7 | Order | Ships after `bond-yield`. This feature takes migration V16, data-processing-service decisions 0022 onward, read API 1.9.0 and web decision 0018. Previous and Next include `bond-yield`'s YTM sort |
| 8 | PSU spelling (found here) | Fixed separately and first, in data-processing-service PR #131 (decision 0019) |

Defaults taken without a question (each can be changed at G1):

- **Placeholders:** NSDL's other "no value" spellings ("N.A", "NA", "Nil", "Not Applicable") are stored as sent. Only the option rule treats them as "no option". The global placeholder set is unchanged.
- **Removed values:** a guarantee or former name that NSDL later drops stays stored and shown, because values are append-only and never erased. This is recorded as tech debt.
- **Retries and metrics:** none of the new fields counts toward decision 0008's missing-detail retries, or toward `/v1/metrics`.
- **Reprocessing side effects:** reprocessing a bhavcopy may trigger decision 0008's NSDL requests and `bond-yield`'s recompute. Both are idempotent and capped.
- **Listed status:** taken only from the CIN's first letter.

## Acceptance criteria

1. **AC-1:** After the NSDL contract bump, a reprocessed bond has every field in the table stored and trimmed. A null, blank, `-` or `N.A.` never erases a stored value.
2. **AC-2:** Each named entry of `guaranteeDetails[]` is stored once (append-only, deduplicated). The all-null entry that 761 of 808 files carry stores nothing.
3. **AC-3:** The BSE contract reads `sc_name` into each daily summary. The screener row carries the latest summary's value.
4. **AC-4:** `q` also matches the bond name, the BSE short name and the former names. Matching stays case-insensitive and by word, and the 64-character cap stays.
5. **AC-5:** The industry filter and facet use the finest level, with a "not known" bucket. A list row carries its industry.
6. **AC-6:** The bond details response carries every new field, `null` when there is no source, plus the listed status from the CIN. Personal guarantor names are never sent.
7. **AC-7:** A new route takes an ISIN plus the list's filters and sort, all validated as the list validates them. It returns:
   - the position and the total, where the total equals the list's matching count;
   - the previous and next bond, each with its ISIN and issuer;
   - a null position when the bond is not in that list.

   It uses the list's own matcher and sort, every sort included.
8. **AC-8:** The bond page URL carries the list query. Row links pass it on, and Previous and Next keep it. A bare `/?bond=ISIN` shows no Previous or Next.
9. **AC-9:** The web's four "needs data" filter entries and "BSE security name: Not on record" show real data, or are removed where no source exists. The search placeholder names the bond name.
10. **AC-10:** The reprocess command re-reads stored fetch-service manifests and admits each under a new event id, so it never repeats an existing submission. It can be rerun and resumed, and it is invoked internally, never through a public route.
11. **AC-11:** After the owner runs the reprocess, the 808 bonds with stored NSDL files have the new fields, and the 13 Oct–18 Dec bhavcopies have `sc_name`.

## Non-functional targets

- **Read:** the screener's targets hold, p95 ≤ 300 ms and p99 ≤ 800 ms, on every route, the new one included. The copy load stays within its 10-second timeout, and the memory estimate (LLD 20.9) is updated. The new route has the same origin check, throttle, cache, request log and alarms as the volume route.
- **Correctness:** golden tests from real files for every field shape, the option-date parser included, and its refusals. Unit line coverage stays above 95%.
- **Compatibility:**
  - Migration V16, additive.
  - NSDL contract v5 and BSE contract v3, each deployed when no job of its dataset is queued.
  - Read API 1.9.0, additive.
  - Page tokens issued earlier stay valid.
- **Privacy:** individuals' names are never sent in a response. Logs never carry field values.
- **Rollout:** this feature's data-processing-service PRs go first (migration, contracts, reprocess command, read side). The owner then runs the reprocess before about 19 Jan 2027, and the slow NSDL refetch fills the rest. The web ships last.

## To settle in design (G2)

- How the reprocess command reads the fetch service's stored manifests and objects. It needs read access to the fetch service's artifact bucket, which is a new cross-service permission.
- Which existing decisions and LLD lines are superseded:
  - LLD 20.6 "Not derived";
  - LLD 20.12's response limits;
  - web decision 0013's exclusion of Previous and Next;
  - web decision 0006, where the bond page URL carries no list state.
- The synthetic BSE test fixture (`Security Name`, `Weighted Avg Price`) is replaced by the real header.
