# 0022 — Store NSDL's bond page fields: names, industry, issue, tax, guarantees and options

Date: 2026-12-20
Status: accepted (G2 approved 2026-12-22; [design](../specs/bond-page-data-hld.md); revised 2026-12-21)

## Context

The bond page of bond-screener-web lacks data the prototype shows, and NSDL already sends most of it in the files the fetch service delivers (requirement `bond-page-data`, approved at G1 on 2026-12-20, fields C1 to C9). The NSDL source contract v4 selects none of it, and selects nothing from `{isin}_redemptions.json` (LLD 13.2, 19). The fields were profiled on the NSDL files of 808 bonds stored by the fetch service on 2026-12-20:

- `isin-details`: `secType` (a descriptive bond name, at most 95 characters), `formerNameOne` to `formerNameThree`, `cin`, `issuerTypeNature` (sent with trailing spaces, such as `'NBFC '`), and the four industry levels `macro`, `sector`, `industry` and `basicIndusrty` (NSDL's spelling; 26 distinct values at the finest level, plus 7 files without one).
- `instrument-details`: `modeOfIssue`, `taxFree`, `incomeTaxSection`, `scheduledOpeningDate`, `scheduledClosingDate` and `actualClosingDate` (`DD-MM-YYYY` or `-`), `creditEnhancement.guarantee` and `creditEnhancement.guaranteeDetails[]` (`guaranteedBy`, `guaranteeNature`, `otherDetails`, `guaranteePercent`). 761 files carry one all-null guarantee entry; 80 name a guarantor; the natures are `Personal` (60 entries, each naming a person), `Goverment` (NSDL's spelling, 32) and `Corporate` (22).
- `redemptions`: `redemptionType`, `defaultedRedemption` (always `Not applicable`) and the objects `callOption` and `putOption`, whose fields `specifiedDates`, `deadlineDate`, `notificationTime` and `discount` hold free text. NSDL gives no structured option date: of 69 meaningful option objects, only a few hold one clear date.

## Decision

- **Contracts.** `nsdl-security-json-v5` and `nsdl-security-mapping-v5` add the scalars and one collection of LLD 13.2 and 15.3; one version bump covers both, because both arrive in the same manifest. No existing path, type or rule changes.
- **Scalars** (all `text` unless named): `security_name` (`$.secType`), `former_issuer_name_1` to `_3`, `issuer_cin`, `issuer_nature`, `industry_macro`, `industry_sector`, `industry`, `industry_basic` (`$.basicIndusrty`), `issue_mode`, `tax_free`, `income_tax_section`, `subscription_opening_date`, `subscription_scheduled_closing_date` and `subscription_actual_closing_date` (`date`), `guarantee_status`, `redemption_type`, `defaulted_redemption`, and for each of the call and put options its `dates` (`specifiedDates`), `deadline` (`deadlineDate`), `notice` (`notificationTime`) and `price_basis` (`discount`).
- **Text as sent.** Every value is trimmed, its case kept, and stored as NSDL sends it; the global no-value set (missing, `null`, blank, `-`, `N.A.`) is unchanged, so other spellings such as `NA`, `Nil` or `Not Applicable` are stored. Only the screener's option rule (decision 0024) treats them as "no option".
- **No parsing of option dates at ingestion.** The option text is stored; a first call or put date, and whether it has passed, is worked out when the screener reads it (decision 0024). Stage 2 never parses; a stored date would stay beside a later text that states none, because no value erases a stored one (LLD 13.5); and whether a date has passed changes with the as-of date.
- **Guarantees** are a new append-only collection `security_guarantees` (`guaranteed_by`, `guarantee_nature`, `other_details`, `guarantee_percent`), deduplicated on all four with `NULLS NOT DISTINCT` like the other collections (LLD 13.6, 22.1). The all-null entry stores nothing, by the existing rule that skips an entry without a valid value. Guarantor names of individuals are stored, because NSDL publishes them and the nature decides what is shown; they are never sent (decision 0024) or logged.
- **Withheld raw values.** The public job error routes `GET /v1/processing-jobs/{jobId}` and `GET /v1/processing-jobs/{jobId}/errors` send each field error's source value as `rawValue` (LLD 16), so an invalid guarantor name would be published. The source contract model gains a field key `withholdRawValue`; v5 sets it on `guaranteed_by`, `guarantee_nature` and `other_details`. A field error of such a field is stored without its raw value, so both routes omit `rawValue` (with `rawValueTruncated: false`), and the value stays only in the canonical file and `rejected_records`, which no public route reads. `guarantee_percent`, a number, keeps its raw value. The read OpenAPI's `JobError.rawValue` description says so from 1.9.0 (decision 0024); the response shape does not change.
- **Migration V16** adds the nullable columns to `securities`, the table `security_guarantees` with its grants, and the column of decision 0023. It is additive: the previous release ignores every new column and table. It follows `bond-yield`'s V15 (decision 0020), which has merged and deployed (2026-12-22): Flyway runs without `outOfOrder`, so V16 is the next free number and applies on top of V15.
- **Counts unchanged.** None of the new fields is a detail of `GET /v1/metrics` (LLD 20.5) or of decision 0008's missing-detail requests, and no read of LLD 20.1 (`GET /v1/securities/{isin}`) changes.

## Consequences

- LLD sections 12, 13.2, 15.3, 15.8, 16, 19, 20.5 and 22.1 change; the redemptions file is now read.
- Deploy the release that carries v5 when no NSDL job is queued (AGENTS.md, "PR workflow"); NSDL jobs admitted after it are pinned to v5. Existing bonds get the fields only when their stored files are processed again (decision 0026) or NSDL is fetched again.
- Removed values stay stored: a scalar NSDL later leaves empty, a guarantee or a former name it drops stays stored and shown (requirement default; tech debt).
- Tests: U-CON-06, U-JSON-18 to U-JSON-22, I-JSON-12, I-JSON-13 and I-DB-08 are new; U-CON-01 is extended.
