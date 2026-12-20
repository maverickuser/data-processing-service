# Testing strategy and required test cases

Date: 2026-10-02. This is the catalogue of test cases the implementation must contain. Each case has a stable ID. A PR lists the IDs it adds; `docs/plans/implementation-status.md` records which are present and passing. Adding behaviour without adding or extending a case here is a review finding.

LLD references are to `docs/specs/structured-file-processing-lld.md`.

## Test sizes

Following Google's small/medium/large split:

| Size | Suffix | Runs with | May use | Coverage gate |
|---|---|---|---|---|
| Unit (small) | `*Test` | `make test-unit` | Plain Java, in-memory fakes of ports. No Spring context, no Docker, no network, no clock, no sleeping | Line coverage strictly greater than 95% of authored production code |
| Integration (medium) | `*IT` | `make test-integration` | Spring Boot context, Testcontainers PostgreSQL 16, LocalStack S3 and SQS, Lambda handlers invoked directly with API Gateway, SQS, and schedule event fixtures | Not counted towards the unit gate |
| Load (medium) | `*IT` with JUnit tag `load` | the `test-load` Makefile target (added with `I-SCR-15a`); a separate CI job on PRs touching `screener/**` or `db/migration/**`, outside `ci passed` | As integration, at the design's worst-case volume; prints the runner size with its numbers | Not counted towards the unit gate; excluded from `make test-integration` |
| Smoke (large) | workflow only | Final release workflow | Deployed service, real AWS | Runs after deployment; never on a pull request |

## Rules

- Test behaviour through the public surface of a class or use case. Do not assert on private state or call order unless the order is the behaviour (for example transaction boundaries).
- Prefer hand-written in-memory fakes of ports over mocks. Use Mockito only to inject a failure that a fake cannot express simply. The one standing exception is JDBC repositories: their unit tests mock Spring's JDBC operations interface and assert the SQL and bound parameters, and every repository method also has a database integration test.
- Time and IDs are injected. Tests use a fixed `Clock` and a deterministic ID supplier.
- One behaviour per test. Method names are sentences: `keepsLastValidRowWhenIsinRepeats`.
- Table-driven cases use JUnit 5 `@ParameterizedTest`. Each row is a named case.
- Fixtures live in `src/test/resources/fixtures/`. They are sanitised, small, and committed. The five NSDL sample payloads and one bhavcopy extract are golden inputs with golden canonical and mapped outputs.
- Assertions use AssertJ. Compare `BigDecimal` with `isEqualByComparingTo`.
- An integration test owns its data: it creates what it needs and does not depend on test order.
- No test may be disabled without a linked issue and a recorded reason.

## Unit test cases

### Value types and normalization (`shared`, `canonical`)

| ID | Case | LLD |
|---|---|---|
| U-VAL-01 | `Isin` trims and uppercases; blank and whitespace-only are rejected; no length or check-digit validation is applied | 5.2 |
| U-VAL-02 | `Percent` parses `8.94`, `"8.94"`, `"8.94%"`, `" 100 % "` to the same value with unit `PERCENT`; negative is rejected; zero and values above 100 are accepted | 13.4, 15.2 |
| U-VAL-03 | `TradeDate` filename parsing: `BSE_fgroup01012026.csv` gives exchange `BSE` and `2026-01-01`; missing prefix, missing digits, and `32132026` are rejected | 2.1 |
| U-NUM-01 | Grouped numbers accepted: `1234.56`, `1,234.56`, `1,23,456.78`, `0`, `0.00`, leading and trailing spaces | 5.2 |
| U-NUM-02 | Grouped numbers rejected: `1,2,34`, `12,34.5,6`, `1,,234`, `,123`, `1.234,56`, `1e5`, `₹100`, `(100)`, `abc` | 5.2 |
| U-NUM-03 | High-precision decimals keep every digit; no rounding; scale is preserved in the canonical string | 5.2 |
| U-NUM-04 | Whole-number fields: `14.00` becomes `14`; `14.50` fails with `NOT_WHOLE_NUMBER` | 5.2 |
| U-NUM-05 | Negative price, volume, trade count, turnover, and face value fail with `NEGATIVE_VALUE` and keep the parsed number; zero passes | 4.2, 5.2 |
| U-NUM-06 | `keepBeforeFirstPercent` keeps the text before the first `%`: `8.1% (cat I & II …)` is `8.1`; text without `%` is unchanged | 13.4 |
| U-NUM-07 | `zeroToNull` makes `0`, `00`, `0.0`, `0.00` no value and keeps every other number | 5.2 |
| U-DATE-01 | Dates accept `DD-MM-YYYY` and `YYYY-MM-DD`, normalise to ISO; `32-13-2026`, `2026-02-30`, `10/06/2019` are rejected | 13.4 |
| U-PRES-01 | Missing, JSON `null`, `""`, `"  "`, `"-"`, `"N.A."` are all classified as no-value and are not errors | 13.4 |
| U-TEXT-01 | JSON text fields accept strings only; number, boolean, object, and array are field errors; case is preserved | 13.4 |

### Contracts (`contract`)

| ID | Case | LLD |
|---|---|---|
| U-CON-01 | All four committed contracts load and validate | 13.1 |
| U-CON-02 | Unknown rule name, unknown type, duplicate field, mapping of an undeclared canonical field, and a mapping contract naming a missing source contract each fail startup with a clear message | 6 |
| U-CON-03 | Dataset URN resolves to its source and mapping contracts; unknown URN is rejected | 2.1 |
| U-CON-04 | Contract content hash is stable for identical content and changes when content changes | 6.2 |
| U-CON-05 | A CSV `percent` field may fill the row's security through `securityFields`; an unmapped, doubly mapped, undeclared or wrongly typed security field, an `onInvalid: ignoreValue` field that is required or a row-rule operand, and a percent normalizer in CSV are each reported | 5.2, 15.3 |

### CSV stage 1 (`canonical.csv`)

| ID | Case | LLD |
|---|---|---|
| U-CSV-01 | Headers match after trimming and case-folding (`Number of Trades ` with trailing space); columns may be reordered; extra columns are ignored | 5.1 |
| U-CSV-02 | A missing selected header (including `FACE VALUE`) rejects the file with `REQUIRED_HEADER_MISSING` | 5.1 |
| U-CSV-03 | Duplicate headers after normalization, including unselected ones, reject the file | 5.1 |
| U-CSV-04 | Empty file and header-only file are rejected with `EMPTY_FILE` | 5.1 |
| U-CSV-05 | Broken quoting, or a record with the wrong cell count late in the file, rejects the whole file with `MALFORMED_CSV` and produces no accepted rows | 5.1 |
| U-CSV-06 | UTF-8 byte-order mark is ignored; invalid UTF-8 is `MALFORMED_CSV`; blank lines are skipped and not counted | 5.1 |
| U-CSV-07 | Quoted grouped number `"1,14,200.00"` is read as one cell and parsed | 5.1 |
| U-CSV-08 | Blank optional fields pass as null; blank ISIN fails with `REQUIRED_VALUE_MISSING`; leading zeros in security code survive | 5.2 |
| U-CSV-09 | Every applicable error on a row is collected, not only the first | 5.3 |
| U-CSV-10 | Price comparisons run only when both operands are present and valid; each of the five rules has a passing and failing case | 5.3 |
| U-CSV-11 | Record numbers are one-based with the header as record 1; a record spanning two physical lines has one record number | 4.2 |
| U-DUP-01 | Valid rows 2 and 5 and invalid row 9 for one ISIN: row 5 accepted, row 2 superseded with a reference to 5, row 9 invalid | 5.4 |
| U-DUP-02 | Only invalid rows for an ISIN produce no accepted row | 5.4 |
| U-DUP-03 | ISINs differing only by case or surrounding spaces are the same ISIN | 5.4 |
| U-CSV-12 | Counts: accepted + invalid + superseded equals source records | 20.3 |
| U-CSV-13 | Coupon: `8.50` is a percent, `0` and blank are no value; text, a negative, malformed grouping or an oversized coupon is `IGNORED` with its error while the row passes; its issue is stored without a rejected record and with the action taken; a file of accepted rows with such an error is `COMPLETED_WITH_ERRORS` | 5.2, 17.5 |

### JSON stage 1 (`canonical.json`)

| ID | Case | LLD |
|---|---|---|
| U-JSON-01 | Each of the five sample payloads yields the expected canonical scalars and collection entries (golden files) | 13.2 |
| U-JSON-02 | All paths are applied to every file regardless of filename suffix; a file with no selected paths (redemptions) yields nothing and no error | 13.1, 19 |
| U-JSON-03 | Property names match case-sensitively; `IssuerName` does not satisfy `issuerName` | 13.4 |
| U-JSON-04 | Filename ISIN: `INE831R08076_ratings.json` and `INE831R08076.json` both give the ISIN; `_ratings.json` is `INVALID_SOURCE_FILENAME` | 13.1 |
| U-JSON-05 | Mixed filename ISINs fail the whole request | 13.1 |
| U-JSON-06 | Payload ISIN differing from filename ISIN is a warning only and produces no validation issue | 13.1, 16 |
| U-JSON-07 | Malformed JSON, and duplicate property names in one object, skip that file with an error; other files continue | 13.7 |
| U-JSON-08 | Object where an array is expected (`currentRatings`) rejects that collection with path and expected/actual types; other sections continue | 13.7 |
| U-JSON-09 | An invalid field inside a collection entry is rejected alone; the entry keeps its other valid values | 13.4 |
| U-JSON-10 | An entry with no valid non-blank value is skipped | 13.4 |
| U-JSON-11 | `issuePrice` is canonicalised as `original_face_value` from a number and from a grouped string | 13.2 |
| U-JSON-13 | Cash flows from the `INE0O7U07046` sample: `Partial Redemption` entries carry `new_face_value` (8750, 7500, …); `Interest` and `Full Redemption` entries have none | 15.4 |
| U-JSON-12 | Numbers are read as `BigDecimal`; `89400` and `"89,400.00"` normalise to equal values | 13.6 |
| U-JSON-14 | A percent string is read up to its first `%` (`8.76% p.a. FOR CATEGORY IV` is `8.76`); `RESET RATE (REFER REMARKS)` and `Nifty Midcap 150` fail with `INVALID_DECIMAL` | 13.4 |
| U-JSON-15 | The interest cash-flow list is read with the same fields as the scheduled one and mapped with source category `INTEREST` | 13.2, 13.6 |
| U-JSON-16 | An interest cash-flow entry's `amount_payable` is read from `amountRedeem`; the scheduled list still reads `amountPayable` | 13.2 |
| U-JSON-17 | The instrument details yield `total_issue_size` (decimal) and `seniority_repayment` (text), mapped to `totalIssueSize` and `seniorityRepayment` | 13.2, 15.3 |

### Stage 2 and publication decisions (`mapping`, `publication`)

| ID | Case | LLD |
|---|---|---|
| U-MAP-01 | CSV canonical row maps to a daily market summary with manifest `tradeDate` and `exchangeName`, including `faceValue` | 2.2 |
| U-MAP-02 | Only `ACCEPTED` rows are mapped | 6.2 |
| U-MAP-03 | JSON canonical scalars map to the security fields in LLD 15.3, including `originalFaceValue` | 15.3 |
| U-MAP-04 | Current and earlier ratings map to the same target with `sourceCategory` `CURRENT` and `EARLIER` | 15.6 |
| U-MAP-05 | An accepted bhavcopy row gives its coupon rate with the run's trade date and its source; quarantined rows, zero, blank and ignored rates give none; a contract filling another security field is refused | 2.2 |
| U-COUPON-01 | Bhavcopy rate: replaces none, NSDL's, and an older or same-day different rate; keeps a newer trade date's rate; the same rate from a later date only advances the trade date | 15.3 |
| U-COUPON-02 | NSDL rate is stored only while no bhavcopy rate exists | 15.3 |
| U-COUPON-03 | Rates disagree only when both sources have numerically different rates | 15.3 |
| U-COUPON-04 | CSV publication locks the reported securities and stores replaced and advanced rates before the summaries | 15.3 |
| U-COUPON-05 | JSON publication leaves out its coupon rate when a bhavcopy rate is stored | 15.3 |
| U-COUPON-06 | The repository locks coupons in ISIN order, writes rate, source, trade date and reference for a replacement, only the trade date for an advance, and clears source and date with the rate | 15.3, 22.1 |
| U-DETAILS-01 | An existing security missing a counted detail is asked again under 3 requests (the first plus two retries) and a day after the last; not sooner, not beyond 3 | 14.1 |
| U-DETAILS-02 | CSV publication requests created securities and those asked again, in ISIN order, and records each request | 14.1 |
| U-DETAILS-04 | A security missing any of coupon rate, cash flows, current ratings, or collateral status is asked again; one with all four, or with a coupon in the bhavcopy and the rest, is not | 14.1 |
| U-DETAILS-03 | The repository locks with request count and time, and counts requests without touching `updated_at` | 14.3, 22.1 |
| U-SCAL-01 | A scalar changes only when the normalised value differs; an identical value produces no update | 13.5 |
| U-SCAL-02 | No-value inputs never erase an existing value | 13.5 |
| U-SCAL-03 | Two files supply different valid values: later S3 `LastModified` wins; object key breaks ties; precedence is per field | 13.5 |
| U-COLL-01 | Entries differing only in missing versus `null` versus placeholder versus invalid for a field are the same entry | 13.4 |
| U-COLL-02 | A changed combination of values is a new entry; nothing is overwritten | 13.6 |
| U-UNSEC-01 | `Unsecured` clears coverage basis and coverage and suppresses asset appends | 15.2 |
| U-UNSEC-02 | `Unsecured` with meaningful coverage or assets records `CONFLICTING_COLLATERAL_DATA`, applies the status, and the outcome is `COMPLETED_WITH_ERRORS` | 15.2 |
| U-OUT-01 | CSV outcome: all accepted → `COMPLETED`; some rejected → `COMPLETED_WITH_ERRORS`; none accepted → `FAILED` | 9 |
| U-OUT-02 | JSON outcome: usable data and no errors → `COMPLETED`; unchanged valid data counts as usable; only placeholders → `FAILED` | 13.8 |

### Admission, jobs, outbox, review (`admission`, `job`, `outbox`, `review`)

| ID | Case | LLD |
|---|---|---|
| U-ADM-01 | A valid BSE and a valid NSDL submission event are accepted; each required attribute missing or wrong is a `400` problem | 2.1 |
| U-ADM-02 | Same key and same payload returns the original receipt; same key and different payload is a conflict | 2.1 |
| U-ADM-03 | BSE submission without `inputs.exchangeName` or `inputs.tradeDate` is rejected | 2.1 |
| U-ADM-04 | Ordering group is `trade-date:{date}` for BSE and `isin:{isin}` for NSDL | 8.2, 13.7 |
| U-JOB-01 | Retry policy: temporary failure retries after 1 minute then 5 minutes; third failure is `FAILED`; permanent failure never retries | 8.3, 21 |
| U-JOB-02 | A redelivered message for a terminal job does nothing | 8.1 |
| U-JOB-03 | Manifest and submission disagreeing on dataset, run ID, inputs, or fingerprint fails the job | 2.1 |
| U-SRC-01 | Checksum or size mismatch: CSV fails the job; JSON skips the file; neither retries | 19 |
| U-SRC-02 | Oversize CSV, oversize combined JSON, and oversize manifest fail with `SOURCE_TOO_LARGE` | 1 |
| U-SRC-03 | Missing source object is `SOURCE_NOT_FOUND` and permanent; an S3 timeout is temporary | 21 |
| U-SRC-04 | CSV filename date or exchange disagreeing with manifest inputs fails with `TRADE_DATE_MISMATCH` | 2.1 |
| U-OBX-01 | Security-details CloudEvent has the exact attribute and `data` shape in LLD 14.2; `subject` equals `isin/` plus the ISIN | 14.2 |
| U-OBX-03 | After commit, an event is sent immediately only when no older event is pending in its ordering group; a failed send leaves it pending and does not fail the caller | 23.4 |
| U-OBX-02 | Backoff grows to a 5-minute cap; the event ID and time are unchanged across retries | 21 |
| U-REV-01 | Error preview holds at most five entries; `hasMoreErrors` and `errorCount` are consistent | 16 |
| U-REV-02 | `rawValue` is truncated at 1,000 Unicode characters without splitting a character, with `rawValueTruncated` set; omitted when there is no source value | 16 |
| U-REV-03 | Page token round-trips; a tampered token is a `400` | 16 |
| U-REV-04 | Current rating per agency is the `CURRENT` row with the latest rating date; ties and missing dates fall back to the most recently recorded | 13.6 |
| U-REV-05 | Collateral assets are all returned when `Secured` and none when `Unsecured` | 15.2 |
| U-REV-06 | No response model has a field that can carry an S3 bucket, key, version, or source URL | 16 |
| U-REV-07 | The documentation routes serve only the packaged Swagger UI page, its starter script, Swagger UI's script and style sheet, and the committed read OpenAPI document, each with its media type and an entity tag of its content; the function fails to start if any is missing; only the read function serves them | 23.2 |
| U-REV-08 | Only responses under `/docs` get the documentation pages' Content-Security-Policy; every other response loads nothing | 23.2 |
| U-REV-09 | The ISIN list pages 50 at a time with a token holding the last ISIN shown, round-trips an ISIN of any text, and rejects a changed or foreign token before reading | 20.4 |
| U-REV-10 | Metrics: counts map by column under their agreed names and are read in one statement; a negative count or one larger than the total is refused | 20.5 |

### Screener (`screener`, decision 0011)

| ID | Case | LLD |
|---|---|---|
| U-SCR-01 | Query parsing accepts every allow-listed value of each filter and list parameter and de-duplicates repeats; an unknown parameter name, an unknown value, a coupon or maturity off the 0.25 grid or out of range, `couponMin > couponMax`, `q` or `issuerSearch` over 64 characters, a 21st issuer or one over 256 characters, `group` with `groupBy`, a list parameter sent to facets, a coupon or maturity bound with more than two decimals or not plain digits (`0.250`, `+1`, `01`, `1e1`), two different values of a single-valued parameter, `priceMin` or `priceMax` that is signed, has a leading zero, an exponent, a third decimal or an 11th integer digit, `priceMin > priceMax`, and a `creditEnhanced` other than `true` or `false` (decision 0013), and `group` or `pageToken` over 1,024 characters are each a `400` problem whose detail names at most the parameter and never contains the value (a marker sent in every refused value or unknown name never appears); `q` is trimmed of Unicode whitespace, no-break space included, and blank `q` is absent; each cap is accepted at its limit and refused one past it; `issuerSearch` is measured in UTF-16 units as `ScreenerFacets` measures it; either price bound is read alone and both routes read the price bounds and `creditEnhanced`; an empty `pageToken` is the first page (`ScreenerQueryParserTest`, `ScreenerListOptionsTest`) Decision 0014: the bond details path ISIN (12 letters or digits, read in upper case) and `quantity` (1 to 10,000, default 1, no sign or leading zero, one value); decision 0015: the volume series' `scope`, `period` and `bucket` with their defaults, any other value, case or name refused naming at most the parameter; any other parameter is refused. | 20.7, 20.8, 23.2 |
| U-SCR-02 | `ScreenerFilters.activeGroupCount` counts each of the 15 filter rows once when set to other than its default (13 before decision 0013); whole ranges (coupon 0–16, maturity 0–10) are inactive; `CouponRange` and `MaturityRange` reject ends off the 0.25 grid, out of range or reversed. `ScreenerBondMatcher` (AC-5, AC-6): each group alone and two together (OR within, AND across), `ratingAgency` as rated by any selected agency, `hideDefaults` on `defaultOnRecord`, the price range inclusive at both ends with either end alone, dropping unknown prices only when active, and `creditEnhanced` on the row's flag (`PriceRangeTest`, decision 0013), the coupon range with an open top at 16 dropping unknown coupons only when active, the maturity range with an open top at 10 that never includes matured or undated rows, and `q` words over issuer, ISIN and scrip code ignoring case, as literal text | 20.7, 20.10 |
| U-SCR-03 | Each of the 12 sort × order comparators puts unknown values last in both orders, `rating` breaks ties by coupon descending (unknown coupons last) in both orders, ISIN is always last, issuer order is code-point (`C`) order (a character outside the Basic Multilingual Plane after U+FF21), `volume` reads the requested period, and each comparator is a total order over 2,000 mixed rows; group comparators likewise, with ties by issuer name and the unnamed group last (`ScreenerSortGroupTest`, added with `IssuerGroup`). | 20.7 |
| U-SCR-04 | Paging over a fixed copy: for each of the 12 sort × order combinations and group mode, walking every page returns every matching row exactly once in comparator order, including pages that start inside the unknown values and a boundary between rows equal on every key but ISIN; across a refresh between pages, unchanged rows neither repeat nor shift; the token's scope is the canonical parameters, and a token from other parameters or a changed token is refused without reading the copy, collision-shaped parameters have different scopes, each price bound and `creditEnhanced` changes the scope while `1000` and `1000.00` share one (decision 0013), and `q` values with the same case-folded search words share one, while the fold never merges words the matcher tells apart (`ß` and `ss`, `a-b` and `ab`; every pair of Basic Multilingual Plane letters the scope merges matches alike under `ScreenerBondMatcher`); the token carries the issuing copy's stamp; every token issued is at most 1,024 characters with issuer names of 256 three-byte or supplementary characters (a page ends early at the last item whose token fits; exactly 1,024 is issued); both use cases return the copy's `latestTradeDate` and as-of date, and the facets are counted at the copy's as-of date (`ListScreenerBondsTest`, `GetScreenerFacetsTest`) | 20.7 |
| U-SCR-05 | `IssuerGroupKey` round-trips any issuer name, including non-ASCII and `=`/`/`, and the unnamed group `n`, as unpadded URL-safe text; a malformed key (padded, non-canonical, not UTF-8, over 1,024 characters) is refused | 20.7 |
| U-SCR-06 | The as-of date is the `Asia/Kolkata` date of the injected clock when the copy loads: 18:29:59Z and 18:30:00Z on one UTC day give different dates; maturity bounds add `12·y` calendar months | 20.6 |
| U-SCR-07 | Screener `200` responses carry `Cache-Control: public, max-age=60` (exactly one value) and every problem, `403` included, carries `no-store`: the parser's `400`, a refused `pageToken` (`400` naming it, the token never shown), `404`, `405`, `500` (a page whose tokens cannot fit, showing nothing of the cause, and a `200` body that fails while it is written, which ends with exactly one `Cache-Control`, `no-store`) and `503` with `Retry-After`; the shared exception handler replaces any earlier `Cache-Control` with `no-store` on every problem (`GlobalExceptionHandlerTest`); no screener response, a preflight included, carries a CORS header. The bodies have every property of LLD 20.7 and 20.8, `null` without a source, a notch's label (`AA+`), `ratedAOrBetter`, and no yield, NSE symbol, BSE name, list-row outstanding face value, storage location or source URL (`ScreenerControllerTest`; through the application in `ScreenerBondsIT`; through the Lambda entry point for problems in `HttpErrorResponsesIT`) Decision 0015: a volume series is a cacheable `200` with every bar's units and height, the total and the band, and a bond outside the universe or an `ISSUER` series without an issuer name a `no-store` `404`. Decision 0014: a bond's details are a cacheable `200` with every property of section 20.12, worked-out amounts and no forbidden word; a bond outside the universe is a `no-store` `404`; a refused ISIN or quantity is a `400` before the use case runs. Decision 0016: the bonds and facets bodies carry `latestTradeAgeDays` and `stale` (both `null` with no anchor), the details `lastTradeAgeDays`, `priceStale`, `thinlyTraded`, `outstandingFaceValue` (or `null`) and the four purchase properties of `cashFlows`, the volume series `statistics` with `firstTradedDay`; every one present, decimals written exactly, enums as constant names. The details' forbidden-word guard (`bondDetailIsCacheableWithWorkedOutAmounts`, which asserts no `"<word>` in the body) changes in one way: besides `principal`, it skips `outstanding`, and instead asserts that the only text starting `"outstanding` is the property name `"outstandingFaceValue"`; `source` and every other word stay banned there, so the property naming the rule is `basis`. `assertNoForbiddenField` over the list and facets bodies is unchanged, `outstanding` included. | 20.10, 20.12, 20.13 |
| U-SCR-08 | The `Screener request served` line has exactly the fields of section 20.10, `refreshed` included, for a list, a group page, an expansion, facets, a `403`, a `400` and a `503` (with `exceptionClass`), and carries the request's `correlationId`, which its problem and the lines of a load it triggers share; a `500` raised while a `200` body is written is logged with status `500` and `SERVER_ERROR`, and a page whose tokens cannot fit shows `java.lang.IllegalStateException`; `Screener copy loaded`, `Screener copy load failed` and `Screener warm-up` have their fields; none contains a parameter value, issuer name, ISIN, token, the origin header, or an unknown parameter name Decision 0014: `/v1/screener/bonds/{isin}` in any spelling is the route `bond`; decision 0015: `/v1/screener/bonds/{isin}/volumes` in any spelling, an encoded slash in the ISIN included, is the route `volumes` with mode `volumes`; `/v1/screener/bonds/` and deeper paths are not observed. | 20.10 |
| U-SCR-09 | `ScreenerRequest` (with `Outcome` `SUCCESS`, `FORBIDDEN`, `CLIENT_ERROR`, `SERVER_ERROR`), `ScreenerLatency` (with `Refreshed`) and `ScreenerCopyLoad` (with `Trigger`) are recorded once each with their units and dimension sets; a failing metric write is logged and does not change the response, nor does an observer that fails before or after the request, and an exception escaping the chain is logged as a `500` and still reaches the container | 20.10, 23.8 |
| U-SCR-10 | `JdbcScreenerSource` runs an anchor read and three load statements in one read-only `REPEATABLE READ` transaction with bound parameters only, sets `work_mem` locally, and maps `NUMERIC` to `BigDecimal` and volumes to `BigInteger` without rounding. The universe statement reads each security's BSE summaries through a lateral range read, never one aggregate grouped over the whole window (D8a) | 20.9, 20.11 |
| U-SCR-11 | `ScreenerOriginFilter`: a missing header, an empty one, a wrong one, one differing only in case, one sent twice and an accepted value followed by `,x` are `403` problems with `no-store` and a fixed detail, and the controller, parser, copy holder and source are never called; each of two configured values is accepted; encoded, `;`-parameter, double-slash and upper-case spellings of a screener path are checked, other paths pass without the header, and a malformed character set is neither resolved nor seen by the problem writer; the header value is never logged; the read function refuses to start without `SCREENER_ORIGIN_SECRETS`, with more than two values, or with a value under 32 characters, and no error shows a value. Until I-SCR-14 (D15), `HttpErrorResponsesIT` checks through the Lambda entry point that a screener path without the header, with a wrong one, with an accepted value followed by a comma, or with a malformed character set is a `403` `FORBIDDEN` problem with `no-store`, that an accepted header passes the check to the controller, whose parser refuses an unknown parameter with a `no-store` `400` (also under the lower-case name API Gateway sends), and that other routes are unaffected | 20.10, 20.11 |
| U-SCR-12 | `Notch.read`, grade and agency group for every single-rating row of the section 20.6 table, plus lower case, `(SO)`, `Provisional`, `A1+`, `Withdrawn` and `Suspended`; agency names starting `CRISIL`, `ICRA`, `INDIA RATING`, `CARE`, another name and none | 20.6 |
| U-SCR-13 | Lead rating and rated-by set for every multi-agency row of the section 20.6 table: agency preference `CRISIL` > `ICRA` > `CARE` > `INDIA_RATINGS` > `OTHER`; an unnotched rating is skipped for the next agency; within `OTHER` the later rating date, then recording time, then name; a dated rating beats an undated one; only unnotched ratings give `UNRATED` with `rating: null` and an empty rated-by set; `ratings` ordered by preference then name; `defaultOnRecord` is true when any agency's current rating is `D` (CRISIL `AAA` with ICRA `D` gives lead grade `AAA` and `defaultOnRecord: true`) and false when the only `D` is withdrawn or earlier; agency names compare in code-point (`C`) order; latest-trade fields are carried as stored, nulls kept; each `VolumePeriod` window starts one period (days for `1D` and `1W`, calendar months otherwise) before the anchor, and the 14 sums are exact `BigInteger`s, none missing or negative | 20.6 |
| U-SCR-14 | Derivations in `ScreenerRowBuilder`: interest frequency for monthly, quarterly, half-yearly and yearly windows, both edges of each gap window, `AT_MATURITY` (one date equal to redemption, matured or not), one date elsewhere, fewer than 2 window dates, a business-day shift, a strict majority and a split or exactly-half one, with unclassified gaps counted in the majority's denominator, and a matured row reading its last 5 dates; a row whose dates from the as-of date reach the end of the schedule with a date after the as-of date reads its last 5 dates, one whose dates stop before the end reads those dates, and one whose dates all fall on or before the as-of date (ended schedule, no redemption date, the redemption day) keeps its one date and is `OTHER`; a short first period seen by the look-back is `OTHER` and a late change from monthly to one quarterly period is `MONTHLY`; the short final period (decision 0012): INE01CY077B7's tail (monthly on the 1st to 2026-12-01, redemption 2026-12-14) is `MONTHLY` as of 2026-08-15, 2026-10-15, 2026-11-20, 2026-12-13 and after maturity and `OTHER` on its redemption day, monthly, quarterly and half-yearly schedules with a short stub at redemption keep their class (a stub inside a shorter class's window included), a 45-day final period after monthly gaps stays in the majority rule (`OTHER` after one monthly gap, `MONTHLY` after three), irregular gaps before a stub, a lone stub, and a short final gap not on the redemption date or without one are `OTHER`; `InterestFrequency.windowStartsAfter` at each window's lower edge; matured only when the redemption date is before the as-of date; `InterestSchedule` refuses more than 5 dates, unordered dates and a count that disagrees with its dates; structure for coupon 0, a partial redemption, no coupon and regular; income `8.94` → `8940.00` exactly and null for `PART_REPAYMENT` and without a coupon; issuer type (`PSU` and NSDL's `Public Sector Undertaking (PSU)`, decision 0019), backing and repayment priority for each mapped and unmapped value | 20.6 |
| U-SCR-15 | `ScreenerCopyHolder` with a fake source and clock: no copy loads; for a request, a copy exactly 60 minutes old is reused and one a millisecond older reloads; for the warm-up, a copy exactly 55 minutes old is kept and one a millisecond older reloads, so a request never meets a copy past its hour while the warm-up runs; a failed load drops the stale copy, surfaces as `503`, and the next call loads again; a failed warm-up keeps a copy still within its 60 minutes, so a request at 57 minutes serves it without loading and one at 60 minutes and a millisecond loads. `ReadApiHandler` sends exactly `{"screenerWarmUp": true}` to the warm-up and every other event, including one with extra members, to the API Gateway proxy | 20.9, 20.10 |
| U-SCR-16 | `ScreenerFacets.of(rows, filters, asOfDate, issuerSearch)` over a fixed copy's rows (AC-4, AC-9): totals (`matching`, `ratedAOrBetter`, `issuers`); each chip group lists every value in order with zeros and leaves out only its own group, a row failing two left-out groups counting in none, and every chip, histogram and issuer count agrees with `ScreenerBondMatcher` with that group's filter replaced; `ratingAgency` counts a bond under each agency that rates it; issuers keep the top 40 by count then name in code-point order, filter by `issuerSearch` ignoring case and add selected issuers with their counts, 0 included; coupon bins `[k/2, (k+1)/2)` with edges 0.5 and 15.5 checked and the last open from 15.5; maturity bins of 6 whole calendar months with the 6- and 114-month edges and an end-of-month as-of date checked, the last open from 114; `unknownCount` and `maturedCount`; price bins on the 1–2–5 scale from 0 to the open bin from ₹1 crore, edges inclusive below, with unknown prices apart, and `creditEnhancedCount` leaving out only its own filter (decision 0013); each histogram ignores only its own range; `q`, `includeMatured` and `hideDefaults` apply to every facet; 10,000 rows within 1 second. `ScreenerBondMatcher.failedFacetGroups` gives each left-out group its own bit | 20.8, 20.9 |
| U-SCR-17 | Credit enhancement (decision 0013): `CreditEnhancement.isMarked` for `(CE)` and `(SO)` in any case, without or with whitespace inside the brackets, and after other text; not for `CE` without brackets, `[CE]`, `(CEO)`, `(SOLD)`, blank or `null`; a row is credit enhanced when any current rating is marked, notched or withdrawn, and not when none is or it has no rating (`CreditEnhancementTest`, `ScreenerRowBuilderTest`) | 20.6 |
| U-SCR-18 | Cash-flow table (decision 0014, `CashFlowSchedulerTest`): partial redemptions split principal from interest by following the face value (fixture `INE0O7U07046`); interest before redemption on one date (`INE831R08076`); `quantity` multiplies every amount and total exactly; payments on or before the as-of date are left out but still move the face value; an entry stored again for one event and date counts once, as recorded last; without a face value a redemption keeps only its total and the totals' parts are `null`; a principal above the amount or a rising face value gives no split; other events, missing amounts and missing dates; an empty table has zero totals; a quantity outside 1 to 10,000 is refused; the payment kind of each event type Decision 0016: the table's `faceValueAtAsOf` (LLD 20.12 step 7) holds `partialValue`, the face value followed through the partial redemptions due on or before the as-of date alone, `lastPartialOn`, the last one's due date, and `fullRedemptionOn`, the last full redemption's due date (each none without one); a full redemption leaves `partialValue` unchanged and sets only `fullRedemptionOn`; a partial redemption due after a full one is still followed; a redemption, partial or full, due on the as-of date itself counts and one due the day after does not; a partial redemption without a new face value leaves `partialValue` unknown; an interest payment does not change it; the listed payments are unchanged | 20.12 |
| U-SCR-19 | Bond details (decision 0014, `TradingSummaryTest`, `GetScreenerBondDetailTest`): the issuer's volumes sum the rows with the same issuer name, matured ones included, per period in order, and are `null` without a name; the use case joins the copy's row with one per-ISIN read, answers nothing and reads nothing for a bond outside the copy, shows no collateral asset for an unsecured bond, and gives a `null` cover when none is stored Decision 0016: the use case adds the row's last-trade data age, `thinlyTraded` from the row's `3M` volume (0 and 1 unit), the outstanding face value and the purchase sums of the requested quantity; a row that is not matured, with a full redemption due before the as-of date, does not give `FULL_REDEMPTION`, and a matured one gives 0 with `FULL_REDEMPTION` (G2-R2) | 20.12 |
| U-SCR-20 | Volume series (decision 0015, `VolumeSeriesTest`): day bars keep every market day and a day without trades is 0; week bars run Monday to Sunday and month bars follow the calendar, each with its first and last market day; units stay exact beyond a long; heights are whole percentages of the tallest bar rounded down, all 0 when nothing traded; the band is the nearest-rank 25th and 75th percentile, `null` without bars; wire names are the constant names only | 20.13 |
| U-SCR-21 | Volume series use case (decision 0015, `GetScreenerVolumesTest`): `BOND` reads the bond alone and `ISSUER` every row with its issuer name, over the window ending on the anchor date; `ISSUER` without an issuer name is refused before any read; a bond outside the copy answers nothing and reads nothing Decision 0016: the series carries the statistics of the same daily volumes it reads, once, for `BOND` and `ISSUER`. | 20.13 |
| U-SCR-22 | Outstanding face value (decision 0016, `OutstandingFaceValueTest`): each rule of LLD 20.12 alone and the first that applies when several do: a partial redemption due on or before the as-of date gives its `new_face_value` with `PARTIAL_REDEMPTION` and its due date, two give the later one; a full redemption due on or before the as-of date gives 0 with `FULL_REDEMPTION` and its due date only when the row is matured, also after partial ones; for a row that is not matured (redemption date on or after the as-of date, or none) it falls through: after a partial redemption to that `PARTIAL_REDEMPTION` value, without one to `ORIGINAL_FACE_VALUE`, then `LAST_TRADE`, then `null`, never 0 (G2-R2); a full redemption due exactly on the as-of date falls through; no partial redemption due gives `original_face_value` (`ORIGINAL_FACE_VALUE`), even with partial redemptions still to come; a partial redemption without a new face value, or with a negative one, skips the original face value for the last trade's (`LAST_TRADE`), or `null` without one, so `value` is never negative; no original face value gives the last trade's; neither gives `null`; a matured row with partial redemptions due but no full redemption on record gives `PARTIAL_REDEMPTION`, and a matured row with no redemption on record gives `ORIGINAL_FACE_VALUE`, or `LAST_TRADE` without an original face value; values keep their stored scale and are never rounded, each with its `basis` (fixture `INE0O7U07046`, seven partial redemptions from 2026-07-02: as of 2026-12-18 it is 7,500 from the one due 2026-10-02, and 0 after its full redemption due 2028-04-02) | 20.12 |
| U-SCR-23 | Purchase sums (decision 0016, `PurchaseSumsTest`): `youPay` is close price × quantity exactly at quantity 1 and 10,000 and with a price of many decimals; `youReceive` is `totalForQuantity.total`; `youEarn` is their difference, positive, negative and zero, with `youGetBack` `MORE`, `LESS` and `SAME` and `by` the absolute difference; no close price makes `youPay`, `youEarn` and `youGetBack` `null` and keeps `youReceive`; a `null` total or an empty table makes `youReceive`, `youEarn` and `youGetBack` `null` and keeps `youPay` | 20.12 |
| U-SCR-24 | Data age (decision 0016, `DataAgeTest`): 0, 7 and 8 days give `stale` false, false and true; a date after the as-of date gives 0; month, year and leap-day boundaries count calendar days; a `null` date gives none; the as-of date of a copy loaded at 18:29:59Z and 18:30:00Z changes the age by one day (U-SCR-06's instants) | 20.6 |
| U-SCR-25 | Liquidity statistics (decision 0016, AC-6 as amended at G2, `LiquidityStatisticsTest`): every market day traded gives a longest gap of 0 and `firstTradedDay` the window's first market day; a bond first traded on the window's 40th of 60 market days gives `firstTradedDay` that day, `marketDays` 21 and no gap from the 39 days before it, while `daysTraded` counts every traded day; none traded gives `firstTradedDay` and `lastTradedDay` `null`, `daysTraded` 0, and `marketDays` and `longestNoTradeDays` both every market day of the window; a day present with 0 units and an absent day both count as not traded; the longest of several gaps after the first trade wins, including an open gap at the end; units beyond a long; no market day gives zeros and `null` | 20.13 |
| U-SCR-26 | Response mapping of decision 0016 (`ScreenerBondDetailResponseTest`, `ScreenerVolumesResponseTest`, `ScreenerBondPageResponseTest`, `ScreenerFacetsResponseTest`): each new property is written once with its JSON name and type, `null` where LLD 20.7, 20.12 and 20.13 allow it, `youGetBack.by` and `youEarn` exact with their sign, and the enums as constant names | 20.7, 20.8, 20.12, 20.13 |
| U-SCR-27 | Time to maturity (decision 0017, `TimeToMaturityTest`, `ScreenerControllerTest`): 0 to 59 days count days; then whole calendar months under 12; then years to one decimal, half up; absent without a redemption date or once matured; the response carries it on a bond |
| U-SCR-28 | Volume window and range (decision 0018, `VolumeWindowTest`, `ScreenerQueryParserTest`, `ScreenerVolumesResponseTest`, `GetScreenerVolumesTest`): chosen days are moved into the twelve months held; refused dates, units and combinations name only the parameter; bars are marked and counted against the range, ends included, never an empty bar |

### Architecture

| ID | Case |
|---|---|
| U-ARCH-01 | `domain` packages import no Spring, AWS SDK, or JDBC types |
| U-ARCH-02 | No feature depends on another feature's adapters; no package cycles |
| U-ARCH-03 | Production code has no floating-point fields, signatures, or conversions, and reads the system clock or generates random UUIDs only in `shared.supplier` (every `java.time` `now()` without a `Clock`, `Clock.system*`, `System.currentTimeMillis`, `new Date()`, `UUID.randomUUID()`) |
| U-ARCH-04 | Every package is `@NullMarked`; Lambda and API Gateway types appear only in `lambda` and adapter packages |

## Integration test cases

### Database and migrations

| ID | Case | LLD |
|---|---|---|
| I-DB-01 | Flyway migrates an empty PostgreSQL 16 database; both schemas and all twelve tables exist with the columns in LLD 22 | 22 |
| I-DB-02 | Append-only unique indexes treat nulls as equal: inserting the same cash flow twice with a null field stores one row | 13.4, 22.1 |
| I-DB-03 | Numeric equality: `89400` and `89400.00` conflict in the unique index | 13.6 |
| I-DB-04 | Deleting a security with child rows is refused | 17.3 |
| I-DB-05 | Migrations V12 to V14 (`CREATE INDEX CONCURRENTLY IF NOT EXISTS`, one per script, `executeInTransaction=false`) run with `spring.flyway.postgresql.transactional-lock: false` under a hard timeout (the test fails, rather than hangs, if a build blocks) while another session writes to the same tables; afterwards no index of either schema is `INVALID`, the migration function's check passes, and re-running `migrate` changes nothing | 22.1 |
| I-DB-06 | An index left `INVALID` (a concurrent build cancelled mid-way) makes the migration function's check fail and name the index, so the invocation fails | 22.1, 23.6 |
| I-DB-07 | Repair mode: with V12's index left `INVALID` and its script recorded as failed, `{"repair": true}` drops only that index (`DROP INDEX CONCURRENTLY`), never a valid index or an index outside V12–V14, and runs Flyway `repair`; the following `migrate` rebuilds it valid, skips the built ones (`IF NOT EXISTS`), and the check passes; the test records how the history shows the failed script before and after `repair`, for the LLD 22.1 runbook. A `{}` event still only migrates. Also: an index left `INVALID` before its script was recorded stops `migrate` before V12 is applied, and repair then migrate rebuild it; repair refuses, changing nothing, when an applied migration's checksum no longer matches | 22.1, 23.6 |

### Admission API

| ID | Case | LLD |
|---|---|---|
| I-ADM-01 | `POST /v1/event-ingestions` returns `202` with a receipt, `Location`, and a persisted request, pinned contracts, and outbox row in one transaction | 2.1 |
| I-ADM-02 | Replay returns the same receipt with `202`, even after the job is terminal; no new run is created | 2.1 |
| I-ADM-03 | Key reuse with a different payload returns `409` problem+json | 2.1 |
| I-ADM-04 | Wrong content type `415`, oversize body `413`, malformed envelope `400`; nothing is persisted | 2.1 |
| I-ADM-05 | Concurrent identical submissions produce one request | 2.1 |
| I-ADM-06 | Every documented response validates against `data-processing-service-openapi.yaml` | 2.1 |
| I-ADM-07 | Terraform test: the `POST /v1/event-ingestions` route has IAM authorization and every `GET` route has none | 23.2 |
| I-ADM-07a | Terraform test (decision 0011): the persistent root has one password per entry of `screener_origin_secret_generations` (at most two, validated) and the SSM `SecureString` parameter `/data-processing-service/screener-origin-secret` holding the newest; the output is sensitive; the read function has `SCREENER_ORIGIN_SECRETS` from the persistent root's output | 20.10 |
| I-ADM-07b | Terraform test (decision 0011): the read function's handler is `ReadApiHandler`; the submission function keeps `ApiGatewayHandler` | 20.10, 23.1 |
| I-ADM-07c | Terraform test (decision 0011): the screener routes (three since decision 0014, four since decision 0015) exist with route throttles of 10 per second, burst 20, while the stage stays 20, burst 40; the API has no CORS configuration; the warm-up rule runs every 5 minutes on the read function's live alias with input `{"screenerWarmUp": true}`, no retries, and a Lambda permission scoped to that rule only; with `enable_screener_triggers=false` neither screener route nor the warm-up target or permission exists; the alarms (a latency alarm on `Refreshed=false` and a 5xx alarm per screener route, four routes since decision 0015, and `CPUCreditBalance`) have the thresholds, periods and datapoints of section 20.10 | 23.2, 20.10, 23.6 |

### CSV end to end

| ID | Case | LLD |
|---|---|---|
| I-CSV-01 | Golden bhavcopy: submission to `COMPLETED`; summaries stored with face value; canonical JSONL written to the canonical bucket; ISIN-only securities created | 3, 14 |
| I-CSV-02 | File with invalid and duplicate rows ends `COMPLETED_WITH_ERRORS`; rejected records and issues stored; accepted rows are not in PostgreSQL canonical storage | 17.5 |
| I-CSV-03 | Malformed late record: job `FAILED`; no summary changed | 3 |
| I-CSV-04 | Resubmission with a new key upserts existing keys, overwrites with nulls, and leaves absent ISINs unchanged | 7 |
| I-CSV-05 | Failure injected midway through publication rolls back every summary, security, and outbox row of that file | 8.1 |
| I-CSV-06 | Two jobs for one trade date run in acceptance order even when the first is retried | 8.2 |
| I-CSV-07 | Temporary S3 failure then success: one request, two runs, counts and errors from the final run only | 8.3, 16 |
| I-CSV-08 | Three temporary failures: job `FAILED`, message in the dead-letter queue, next job for the date proceeds | 8.3, 21 |
| I-CSV-09 | An ignored coupon value is one `validation_issues` row without a rejected record, with its raw value and action taken | 17.5 |

### New-security event

| ID | Case | LLD |
|---|---|---|
| I-EVT-01 | First accepted trade for a new ISIN creates the security and one outbox event in the publication transaction; the event reaches the security-details queue with `contentType` attribute | 14 |
| I-EVT-02 | A later trade for an existing ISIN, including an ISIN-only one, creates no event | 14.3 |
| I-EVT-03 | Two jobs introducing the same ISIN concurrently produce one security and one event | 14.3 |
| I-EVT-04 | A rejected row creates no security and no event | 14.1 |
| I-EVT-05 | SQS unavailable after commit: the event stays pending and is delivered later with the same ID and time | 14.2 |

### JSON end to end

| ID | Case | LLD |
|---|---|---|
| I-JSON-01 | Six-file golden manifest for one ISIN enriches the ISIN-only security; collections stored; redemptions file contributes nothing | 13 |
| I-JSON-02 | Resubmitting the same data changes nothing: no `updated_at` change, no new collection rows, job `COMPLETED` with zero changes | 13.5, 13.8 |
| I-JSON-03 | A later submission with one changed scalar updates that field, its source reference, and `updated_at` only | 13.5 |
| I-JSON-04 | One malformed file and one checksum mismatch are skipped; the rest are applied; job `COMPLETED_WITH_ERRORS` | 13.7, 19 |
| I-JSON-05 | Publication failure rolls back all scalar and collection changes of the request | 13.7 |
| I-JSON-06 | Two requests for one ISIN run in acceptance order; requests for different ISINs are independent | 13.5 |
| I-JSON-07 | `Unsecured` after `Secured` clears coverage on the security and keeps historical asset rows | 15.2 |
| I-JSON-08 | JSON for an ISIN with existing daily summaries leaves those summaries untouched | 14.1 |
| I-JSON-09 | Scheduled and interest cash flows are stored with their source category; an entry identical in both lists is stored once | 13.6, 22.1 |
| I-JSON-10 | Interest cash flows are stored with their `amountRedeem` amount | 13.2, 22.1 |
| I-JSON-11 | An NSDL job stores the security's total issue size and seniority in repayment | 15.3, 22.1 |
| I-COUPON-01 | Bhavcopy rate replaces an NSDL rate with source `BSE_BHAVCOPY`, trade date and reference; an older trade date changes nothing; the same rate later advances only the trade date, not `updated_at`; the end-to-end bhavcopy stores `8.50` for its first ISIN | 15.3 |
| I-COUPON-02 | An NSDL rate is stored with source `NSDL` and is not stored over a bhavcopy rate | 15.3 |
| I-DETAILS-02 | A security with a coupon but no cash flows is requested again a day later; one with all four counted details is not | 14.1 |
| I-DETAILS-01 | A security without coupon is requested again only a day later, three times in all; a coupon in the file stops requests | 14.1 |

### Read APIs

| ID | Case | LLD |
|---|---|---|
| I-READ-01 | Job status for queued, running, completed, completed-with-errors, and failed jobs; CSV and JSON `counts` shapes | 20.3 |
| I-READ-02 | Error list: 120 errors page as 50, 50, 20 in stable order; `isin` filter is trimmed and uppercased | 16 |
| I-READ-03 | Security view for a full security, an ISIN-only security, and an unknown ISIN (`404`) | 20.1 |
| I-READ-04 | Per-ISIN summaries: newest first, inclusive date range, paging, unknown ISIN `404`, known ISIN with none returns empty `items` | 20.2 |
| I-READ-05 | Retired 2026-10-11 with `GET /v1/daily-market-summaries` (decision 0003); see I-READ-10 | — |
| I-READ-06 | Every documented response validates against `data-processing-service-read-openapi.yaml`, including the screener operations' `200`, `400`, `403` and `503` from 1.1.0 (decision 0011), and the bond details' `200` with and without payments, `400`, `403`, `404` and `503` from 1.3.0 (decision 0014), and the volume series' `200`, `400`, `403`, `404` and `503` from 1.4.0 (decision 0015), and from 1.5.0 (decision 0016) every one of them with the derived values, the details' `outstandingFaceValue` and purchase sums both set and `null` | 20 |
| I-READ-07 | No read response body contains a bucket name, object key, or `source_url` present in the test data | 16 |
| I-READ-08 | Decimals are serialised as exact JSON numbers; timestamps are UTC | 20.1 |
| I-READ-09 | Through the Lambda entry point, `/docs` and its files are served under the documentation policy, the served document equals the committed one, an unchanged file is `304`, and any other `/docs` path or packaged library file is a `404` problem | 23.2 |
| I-READ-10 | ISIN list: ascending, pages as 50 then the rest, ISIN-only securities included, empty `items` without securities, `400` on a changed token | 20.4 |
| I-READ-11 | Metrics over HTTP: ISIN-only securities counted; a BSE coupon or an earlier rating is a detail; an earlier rating is not current; the six counts match the stored data | 20.5 |
| I-READ-12 | The security response shows `totalIssueSize` and `seniorityRepayment` | 17.1 |

### Screener (decision 0011)

Each case seeds its own securities, summaries, ratings and cash flows in PostgreSQL 16 and calls the endpoints through the read function's routes, with the origin header set unless the case says otherwise. The copy is loaded by the first request of each case.

| ID | Case | LLD |
|---|---|---|
| I-SCR-01 | Universe: a security whose latest BSE summary is exactly 12 months before the anchor is out, one a day later is in; summaries of another exchange do not count; no BSE summary at all gives empty `items`, zero counts and `latestTradeDate: null` (`ScreenerBondsIT`, `ScreenerFacetsIT`) | 20.6 |
| I-SCR-02 | Matured: a redemption date before the IST as-of date is hidden, today's is shown, `includeMatured=true` shows it, a missing date is never matured; an active maturity range excludes matured and undated rows (`ScreenerBondsIT`) | 20.6, 20.7 |
| I-SCR-03 | Order end to end: the default first page is the 50 best-rated rows by lead rating (`AAA` … `D`, then unrated; coupon descending; ISIN); `sort=volume` in each period and `sort=issuer` in both orders (`ScreenerBondsIT`) | 20.7 |
| I-SCR-04 | Every filter alone and two together: each enum group (OR within, AND across); the price range at its inclusive edge, alone and with a bound below every price, and `creditEnhanced=true` on a bond rated `CARE BBB (CE)`, alone and with a grade (decision 0013); `ratingAgency` as "rated by any selected agency" (a bond with CRISIL `AA` lead and ICRA `A` matches `ratingAgency=ICRA`) and `ratingGrade=AA&ratingAgency=ICRA` as "lead grade AA and rated by ICRA"; `hideDefaults` excludes a bond whose lead is CRISIL `AAA` but whose ICRA rating is `D`, while `ratingGrade=DEFAULT` does not match it; coupon range with open top at 16 and unknown coupons dropped only when active; maturity range including the "Matures within 1 year" bounds; `hideDefaults`; exact issuer names; `q` words over issuer, ISIN and scrip code ignoring case, with `%` and `_` taken literally (`ScreenerBondsIT`; the range rows include both bounds sent, a default bound included, in either order) | 20.7 |
| I-SCR-05 | Paging over HTTP: 120 matching rows page as 50, 50, 20 without repeats; a page token survives a reload of the copy; a foreign or changed token, an unknown parameter and an over-long value are `400` problems that do not contain the sent value (`ScreenerBondsIT`) | 20.7 |
| I-SCR-06 | Load statements: for each agency the loaded current rating equals that agency's entry in `currentRatings` of `GET /v1/securities/{isin}`, an `EARLIER` rating never appears, and a security without ratings has an empty list; the three statements see one moment when a summary is written during the load | 20.9, 13.6 |
| I-SCR-07 | Lead rating end to end: CRISIL `AA+` with ICRA `A` shows CRISIL `AA+` and both in `ratings`; ICRA `D` with CRISIL `AAA` shows grade `AAA` with `defaultOnRecord: true` and is hidden by `hideDefaults`; a suspended CRISIL rating gives the next agency's lead (`ScreenerBondsIT`) | 20.6 |
| I-SCR-08 | Interest windows from the database: a long schedule uses the latest date on or before the as-of date and the 4 after it (an irregular early period is ignored); a matured bond uses its last 5; the distinct-date count caps at 2; the partial-redemption flag comes from its index; the day before redemption, a monthly bond with a 13-day final period is `MONTHLY`, a quarterly one with a 20-day final period `QUARTERLY`, and irregular gaps before a 6-day final period `OTHER` (decision 0012) | 20.6, 20.9 |
| I-SCR-09 | Facets: every single-valued chip count equals the `items` count of the list with that chip as its group's only selection; each `ratingAgency` count equals the bonds rated by that group and their sum can exceed `matching`; totals, `ratedAOrBetter` and the issuer count match the list; all values of each group are present in order, zeros included; one copy serves both responses (`ScreenerFacetsIT`) | 20.8 |
| I-SCR-10 | Histograms: stored close prices `99.99`, `100.00` and `10000000` fall into price bins 0, 1 and 16 with a missing one in `unknownCount`, the price histogram leaves out only the price range and `creditEnhancedCount` only `creditEnhanced`, over HTTP (decision 0013); coupons `0`, `0.49`, `0.5`, `15.5` and `20` fall into bins 0, 0, 1, 31, 31; maturity months 0, 5, 6, 114 and 200 into bins 0, 0, 1, 19, 19; `unknownCount` and `maturedCount` count rows without a value and matured rows; each histogram ignores its own range filter only (`ScreenerFacetsIT`) | 20.8 |
| I-SCR-11 | Issuers facet: 40 issuers by count then name, `issuerSearch` ignoring case, selected issuers added with their counts (0 included), the issuer filter itself left out (`ScreenerFacetsIT`) | 20.8 |
| I-SCR-12 | Group mode: one row per issuer and one for unnamed issuers, aggregates (count, best and worst lead rating, coupon and maturity ranges, summed volume, common or `NOT_KNOWN` issuer type, `defaultOnRecordCount`), `bond` set only for single-bond groups, group order per sort; expanding with `group` lists exactly that group's bonds under the same filters and pages them (`ScreenerBondsIT`) | 20.7 |
| I-SCR-13 | Latest trade and volume: price, face value, scrip code and last-day volume come from the latest BSE summary, nulls kept; each of the 14 period sums covers `(anchor − P, anchor]` exactly, nulls add nothing, no trade in the window gives 0; decimals keep their scale in the JSON | 20.6, 20.9 |
| I-SCR-14 | Through the Lambda entry point (`ReadApiHandler`): starting the application context performs no screener load and opens no connection (SnapStart); without the origin header, with a wrong one, and with an over-long parameter and no header, both routes answer `403` with `no-store` and no statement reaches the database; with either of two configured values they answer `200` with `public, max-age=60`; the warm-up event loads the copy and returns `refreshed: true`, and again before 55 minutes (fixed clock) `refreshed: false`; with the database down (the read role refused logins, its session ended) a stale copy gives `503` with `Retry-After`; every `200` and problem has exactly one `Cache-Control` in both `headers` and `multiValueHeaders` and no CORS header; the log lines and metrics are emitted, and no output line holds an ISIN, issuer name, query value, origin secret or the caller's IP address | 20.9, 20.10 |
| I-SCR-15a | Refresh test (section 20.9), tag `load`, run by the `test-load` Makefile target: 10,000 securities and 2.5 million BSE summaries (the design worst case) in a 2-CPU, 1 GiB PostgreSQL 16; ten loads: wall time, database CPU-seconds per load and the copy's retained heap; fails if a load exceeds 10 s, 10 loads an hour use more than half of the hourly CPU baseline, the copy retains more than 200 MiB, a plan scans summaries or cash flows sequentially, sorts on disk or writes temporary blocks, or the universe statement's plan does not read `security_daily_market_summaries_bse_by_isin`. Prints the credit model (the share of the hourly CPU baseline that 10 loads use, and the loads per hour the baseline sustains) and the CI runner's size. `ScreenerCopyRefreshLoadIT`: the seed (`LoadSeed`, set-wise `generate_series`) is vacuumed and analysed before the loads; the loads run as `processing_reader` on one connection; CPU is the container cgroup's `usage_usec` over each load; the retained heap is the used heap after full collections with the copy held minus the same without it; each load statement runs once under `EXPLAIN (ANALYZE, BUFFERS)` in the load's transaction settings, and the text plan of a statement that breaks a rule is printed. The credit model uses the largest CPU time of the ten loads, and the heap gate the largest retained heap. `make test-load` fails when the run wrote no `ScreenerCopyRefreshLoadIT` result or all its tests were skipped | 20.9 |
| I-SCR-15b | Serving test (section 20.9), tag `load`, run by the `test-load` Makefile target: on the I-SCR-15a seed, 2,000 in-memory requests in the fixed mix from 10 concurrent clients, with 10% facets-only issuer search, through the use cases, the controller's JSON serialization and the request observer: p50, p95, p99 for bonds and facets on separate lines; fails above p95 300 ms or p99 800 ms. Prints the CI runner's size | 20.9 |
| I-SCR-16 | Bond details read (decision 0014, `JdbcBondDetailSourceIT`): the security's issue date, face value and cover with their stored scale, its collateral assets in recording order, and only its `SCHEDULE` cash flows (never the `INTEREST` list, never another ISIN's) by due date; a security without details, and an unknown ISIN, read as empty | 20.12 |
| I-SCR-17 | Volume series read (decision 0015, `JdbcVolumeSourceIT`): every BSE market day of the window, whichever bond traded, without the excluded first bound, the day after the window or NSE days; the chosen bonds' units summed per day, exact, a summary without a volume adding nothing; a window without summaries is empty; a statement held past 5 s fails as a timeout and the next read succeeds | 20.13 |
| I-SCR-18 | Derived values end to end (decision 0016, `ScreenerDerivedValuesIT`, Spring context and Testcontainers PostgreSQL, fixed clock): a bond with a `SCHEDULE` partial redemption due before the as-of date and its `PART_REPAYMENT` flag answers its `new_face_value` as `outstandingFaceValue` and the purchase sums for `quantity=4`; a bond whose partial redemption is only in the `INTEREST` list answers `ORIGINAL_FACE_VALUE` while its row stays `PART_REPAYMENT`; an ISIN-only bond answers its last trade's face value; a bond whose only summary is 4 months before the as-of date is `thinlyTraded`, and another whose last summary is 8 days old is `priceStale` (separate bonds, so each condition is seeded on its own); the partial-redemption bond's issuer, seeded with summaries inside the `3M` window, has a volume series for `3M` that gives the statistics of the seeded days, counted from the first seeded trade; a bond whose `SCHEDULE` partial redemption has a negative `new_face_value` answers `LAST_TRADE`; the list and facets give the copy's data age; the number of statements each route runs is unchanged | 20.6, 20.12, 20.13 |

### Operations

| ID | Case | LLD |
|---|---|---|
| I-OPS-01 | Retention job deletes rejected records and issues older than one year and delivered outbox events older than 30 days; nothing else | 21.1 |
| I-OPS-02 | After cleanup, job status still reports stored counts and an empty error list | 21.1 |
| I-OPS-03 | Invocation dies mid-run: the message becomes visible, a new run starts, and no partial business data exists | 8.1, 23.3 |
| I-OPS-04 | Sweeper delivers pending outbox rows once and in order, and fails a job stuck past its final attempt limit | 23.3, 23.4 |
| I-OPS-05 | Each Lambda handler processes its fixture event end to end (API Gateway, SQS, schedule) and emits the agreed log fields and metrics, including the screener's `ScreenerRequest`, `ScreenerLatency` and `ScreenerCopyLoad`, and the read function's warm-up event | 23.1 |
| I-OPS-06 | Jobs in two different ordering groups run concurrently; two jobs in one group never overlap | 23.3 |

## Smoke test cases (final release workflow only)

| ID | Case |
|---|---|
| S-01 | Deployed read API answers over HTTPS at `processing.kagent.app` without request signing (the `GET` routes are public); an unsigned `GET /v1/securities/INE000000Z06` (a well-formed ISIN that no source issues) returns `404` problem+json. The lookup runs against PostgreSQL, so this proves the read function connects to the database; a connection failure returns `5xx` |
| S-02 | An unsigned `POST /v1/event-ingestions` is rejected with `403` by API Gateway |
| S-06 | An unsigned `GET /v1/screener/facets` sent directly to `processing.kagent.app`, without the origin header, returns a `403` problem with `Cache-Control: no-store`. It proves the route is deployed and the origin check runs first; the end-to-end data path is checked by the webapp's S-WEB-01 once its deploys are active |
| S-07 | A direct `GET /v1/screener/bonds?ratingGrade=NONE` with a wrong origin header returns `403`, not `400`: the origin check runs before parameter validation |

Smoke checks only that the deployed API answers and reaches the database. It does not depend on the fetch service, create or read SQS queues, submit manifests, or assert on stored data. Processing, the new-security event, and canonical files are covered by integration tests (I-EVT-01 to I-EVT-05 and the pipeline cases). Former cases S-03 to S-05 were removed on 2026-10-11; their IDs are not reused. S-06 and S-07 (decision 0011) are in `scripts/smoke.sh` since D17 and run, like S-01 and S-02, only after a deployment (`smoke.yml`), never on a pull request; `scripts/test_smoke.py` checks their verdicts against a fake `curl`.
