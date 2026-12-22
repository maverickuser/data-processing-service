# 0024 — The screener sends the bond page fields, filters by industry, tax treatment and listed shares, and searches bond names

Date: 2026-12-20
Status: accepted (G2 approved 2026-12-22; [design](../specs/bond-page-data-hld.md); revised 2026-12-21 with the owner's answers of that day)

## Context

Decisions 0022 and 0023 store NSDL's and BSE's bond page fields. The screener's responses carry none of them: LLD 20.6 lists industry, listing-company status, tax treatment, subscription status and the BSE security name as "Not derived", and `q` matches only the issuer name, the ISIN and the BSE scrip code (LLD 20.7). The requirement (`bond-page-data`, AC-3 to AC-6 and AC-9) asks for the fields on the bond details, the finest industry level as a list filter, facet and row field, the BSE short name on list rows, and search over the bond names. On 2026-12-21 the owner added filters for tax treatment and the issuer's listed shares, so the site's three "needs data" entries become real filters, kept subscription status on the bond page only, and asked that the API say whether an option's first date has passed and that an option count as on record only from its meaningful texts.

## Decision

- **Copy.** Each row also holds the bond name, the BSE short name of its latest BSE summary, the three former issuer names, the finest industry level, and two derived values: `taxTreatment` (`TAX_FREE` for a stored `tax_free` of `Yes`, `TAXABLE` for `No`, otherwise `NOT_KNOWN`; trimmed, case ignored) and `sharesListed` (`LISTED` when the stored CIN starts with `L`, `NOT_LISTED` with `U`, otherwise `NOT_KNOWN`; nothing else is read from the CIN). The copy's statement 1 reads them, so the load gains no statement. Strings repeated across rows (industry, issuer names) are shared, not copied per row.
- **Search.** `q`'s words also match the bond name, the BSE short name and the former issuer names, with the same rules: every word, plain text, case ignored character by character, 64 characters at most. The legal description `instrumentDesc` is not stored and not searched.
- **Industry filter and facet.** `industry` (repeated, at most 20 values of 1–256 characters, compared exactly with the stored finest level, trimmed) and `industryNotKnown` (`true` or `false`) form one filter group: a row matches either. The facets gain `industries` (the 40 levels with the most rows, plus every selected one, as `issuers` does) and `industryNotKnownCount`.
- **Tax treatment and listed-shares filters.** `taxTreatment` (`TAX_FREE`, `TAXABLE`, `NOT_KNOWN`) and `sharesListed` (`LISTED`, `NOT_LISTED`, `NOT_KNOWN`) are repeated chip groups like `issuerType`: OR within, AND across, counted in the facets' `groups` with every value and zeros, each leaving out its own group. Subscription status is not a filter.
- **Token scope.** `industry`, `industryNotKnown`, `taxTreatment` and `sharesListed` enter a page token's scope only when set, so tokens issued before this release stay valid.
- **List rows** gain `bseShortName`, `industry`, `taxTreatment` and `sharesListed`.
- **Details.** `GET /v1/screener/bonds/{isin}` gains `names`, `issuer`, `issue`, `tax`, `guarantee` and `redemption` (LLD 20.12): every stored field, `null` without a source, and:
  - `issuer.sharesListed` and `tax.taxFree` (`true`, `false` or `null`) follow the row's two derived values;
  - each guarantor's `kind` from its nature (`CORPORATE`, `GOVERNMENT` for `Government` or NSDL's `Goverment`, `PERSONAL`, `OTHER`), and its `name`, `nature` text and `details` only for `CORPORATE` and `GOVERNMENT`; for every other kind all three are `null`, so a person's name is never sent;
  - `redemption.callOption` and `putOption`: `null` unless the option is on record, that is its deadline text or its notice text is meaningful, or one of the first three pieces of its dates text (split at `;`) is. A text or piece is meaningful unless, trimmed, it is blank, `-`, `N.A.`, `N.A`, `NA`, `Nil` or `Not Applicable` (case ignored). So `NA;NA;NA;As per Term Sheet` with `NA` deadline and notice is not on record. On record: its four texts as stored, `firstDate` (below) and `firstDatePassed`: `true` when `firstDate` is before the response's `asOfDate`, `false` otherwise, `null` without a `firstDate`, so the site compares no date.
- **Option first date.** `OptionDates.firstStated(text)` reads only the deadline text. It accepts day-first numeric dates (`16.03.2027`, `12/03/2027`, `16-03-2027`), ISO dates, and English month names with a day and a four-digit year in either order (`May 18, 2027`, `9th September 2027`). Exactly one distinct valid calendar date gives that date. No date, two or more different dates, an impossible date, a two-digit year or a year alone gives `null`. A date is never computed from a phrase such as "66 months from allotment". The date and its flag are worked out when the response is written, from the stored text and the copy's as-of date.
- **The option flag beside the yield** is this feature's, shown by the site's task W-2 from the fields above (bond-screener-web decision 0018). `bond-yield` shows the yield to maturity without a flag and needs no field of this decision.
- **Contract.** The read OpenAPI moves to 1.9.0 (on top of `bond-yield`'s 1.8.0, merged), adding properties, four query parameters, two facet groups, the path of decision 0025 and the wording of decision 0022's withheld raw values, and nothing else.

## Consequences

- LLD sections 20.6 (the "Not derived" list shrinks to the NSE symbol; credit enhancement still reads only ratings), 20.7, 20.8, 20.9 (memory estimate and I-SCR-15a seed), 20.10 (`activeFilterGroups` 0–18), 20.11 and 20.12 (one more statement; the response limits) change.
- No new log field, metric or alarm: no logged field holds a value of these fields.
- The site's "needs data" rail entries for industry, tax treatment and listing status become filters; subscription dates are shown on the bond page (bond-screener-web decision 0018).
- Of the 808 profiled bonds, 49 options are on record and 8 have a first date, one of them passed on 2026-12-21.
- Tests: U-SCR-32 to U-SCR-37 and U-SCR-40 and I-SCR-20 are new; U-SCR-02, U-SCR-07, I-SCR-15a, I-SCR-15b and I-READ-06 are extended.
