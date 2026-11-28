# Requirement: Bond Screener webapp

Slug: `bond-screener-webapp` · Design reference: https://claude.ai/artifact/18EhV4wpojQQ3suwp49ey7 · Status: G1 approved 2026-11-28

## Restated requirement

Build a public, read-only Bond Screener web app for Indian corporate bonds and NCDs, modelled on the reference design. It has a filter rail, goal presets, a sortable and groupable table, column choice, compact rows, row details, info popovers, a mobile card layout with a filter drawer, and light and dark themes.

The app is a thin client. It reads only through new paginated screener endpoints in **data-processing-service (DPS)**. Those endpoints query the data DPS already holds **at the moment of the request**. There is no new snapshot, rebuild job or derived table: the existing ingestion jobs keep the data current, and the screener shows whatever is present. *Amended at G2 review, 2026-11-28:* the endpoints do not query the database per request; each read Lambda execution environment serves them from an in-memory copy of the screener universe, reloaded when older than 1 hour. The webapp reaches them same-origin through its CloudFront distribution, so there is no CORS; DPS answers only requests carrying CloudFront's secret origin header.

## Impacted repositories

| Repo | Change |
|---|---|
| data-processing-service (lead) | New read endpoints `GET /v1/screener/bonds` (paged) and `GET /v1/screener/facets`, computed live from existing tables. Read OpenAPI 1.0.0 → 1.1.0 (additive). CORS for the webapp origin on the screener routes. Metrics and alarms for the new routes. Decision record, LLD, test IDs. *Amended at G2 review, 2026-11-28:* the endpoints do not query the database per request; each read Lambda execution environment serves them from an in-memory copy of the screener universe, reloaded when older than 1 hour. The webapp reaches them same-origin through its CloudFront distribution, so there is no CORS; DPS answers only requests carrying CloudFront's secret origin header. |
| bond-screener-web (new) | React + TypeScript + Vite static site, bootstrapped per `AGENT_HARNESS_GUIDE.md` §16–17. Terraform for S3 (private, OAC), CloudFront, ACM (us-east-1) and the Route 53 alias `bonds.kagent.app`. CI without credentials, OIDC deploy workflow. |
| data-fetch-service | None. |
| cloud-platform-network | None. The static site and the existing read Lambda need no VPC change. |

## Acceptance criteria

- **AC-1 Default load.** With no filters, the first page holds the 50 bonds with the best rating. Order: rating best first (AAA > AA+ > … > D > unrated), then coupon high to low, then ISIN ascending. Unknown values sort last.
- **AC-2 Universe.** A bond is listed only if it has at least one BSE daily market summary with a trade date within the 12 months before the dataset's latest trade date. Matured bonds (redemption date before today, IST) are hidden unless "Include matured" is on.
- **AC-3 Server-side filtering.** Every filter, search, sort and page request is answered by the API. Pages hold 50 rows and use an opaque cursor. Infinite scroll fetches the next page. The client never filters locally.
- **AC-4 Facets.** `/v1/screener/facets` returns, for the current filters, the count for every chip of each facet group with all *other* filters applied, plus histogram bins for the coupon and maturity ranges, the count of bonds with no value for each range, and the total match count. Chip counts in the UI equal these values.
- **AC-5 Filters (v1).**
  - Rating grade (AAA, AA, A, BBB, Below BBB, Default (D), Unrated) and rating agency (CRISIL, ICRA, India Ratings, CARE, Others).
  - Coupon range (0–16%).
  - Time to maturity (0–10 years), plus "Include matured".
  - Issuer (multi-select with search) and issuer type (Government/PSU, Non-PSU, Not known).
  - Secured / Unsecured / Not known.
  - Senior / Subordinated / Not known.
  - Interest frequency, inferred from the spacing of the stored interest cash-flow dates (Monthly, Quarterly, Half-yearly, Yearly, At maturity, Other / not known). *Amended at G2 review, 2026-11-28:* At maturity means exactly one distinct interest due date in the whole schedule, equal to the redemption date. Otherwise the spacing is read from up to 5 distinct dates nearest today: the latest past date and the following ones (matured bonds: the last 5). Fewer than 2 dates is Other / not known.
  - Structure (Regular, Zero coupon, Part-repayment, Not known).
  - "Hide recorded payment defaults", where a default means the current rating is D. *Amended at G2 review, 2026-11-28:* a default means any agency's current rating is D, not only the lead rating. Such a bond is hidden by this filter and shows a "Default on record" tag (the detail names the agency), while its grade and sort still follow the lead rating.
  - Free-text search over issuer, ISIN and BSE scrip code, ignoring case.
- **AC-6 Presets.** "Pays monthly" and "Matures within 1 year" (counted from today, IST). Selecting the active preset again clears it.
- **AC-7 Not in v1, shown as "needs data".** Industry, listing-company status, tax treatment, open for subscription, NSE symbol, BSE security name, outstanding principal after part-repayment. These are visible but disabled, or show "Not on record" in the detail view. They are never guessed.
- **AC-8 Yield hidden.** The yield column, yield slider, "Yield 10% or more" preset, median-yield summary and yield sort are left out of v1 entirely, to be added later.
- **AC-9 Results header.** Shows the match count, the % rated A or better and the issuer count, all from the facets response. Each active filter appears as a removable tag, and "Clear all" resets them.
- **AC-10 Sort options.** Rating (best first, the default), coupon, maturity (soonest), price in ₹, issuer A–Z and traded volume. Clicking a column header toggles its direction. Unknown values sort last in both directions.
- **AC-11 Group by issuer.** Grouping is done by the server: it returns one row per issuer for the current filters, with the bond count, best-to-worst rating, coupon range and maturity range. Expanding an issuer fetches its bonds.
- **AC-12 Columns.** Bond, Rating, Coupon · pays, Matures, Price · face value, Traded volume (selectable period: 1 day, 1 week, 1–12 months, summed over BSE daily summaries ending at the latest trade date), plus optional Income per ₹1 lakh/yr (coupon on face), Security, Rated on · outlook, and Issuer type. The Essentials, Income and Risk column presets follow the design, with yield removed. *Amended at G2 review, 2026-11-28:* the optional income column is labelled "Income per ₹1 lakh face value / yr", and it is empty ("Not on record") for part-repayment bonds.
- **AC-13 Row detail.** Clicking a row shows ISIN, BSE scrip code, rating, agency, rating date, outlook, backing, repayment priority, issuer type, last-day volume, last price date, price of one bond in ₹, face value and income per ₹1 lakh. A field with no source shows "Not on record". *Amended at G2 review, 2026-11-28:* income is "income per ₹1 lakh face value", "Not on record" for part-repayment bonds; the detail also lists every agency's current rating.
- **AC-14 Stale banner.** When the newest trade date in the data is more than 7 days before today (IST), a banner shows that date and its age. The data is otherwise shown as is.
- **AC-15 Empty state.** The empty state offers to clear filters. Suggestions like "remove X → N bonds" are optional and use facet counts only where available.
- **AC-16 Errors.** If an API call fails, the list area shows an error with a Retry button. Earlier results are never presented as current.
- **AC-17 Info popovers.** Each "i" button opens the design's plain-language explanation with a worked example. Esc closes it.
- **AC-18 Preferences.** Column choice, compact rows, grouping and volume period survive a reload (localStorage, wrapped in try/catch). Filters are encoded in the URL query string, so a link to a filtered view can be shared.
- **AC-19 Responsive.** At 700 px wide or less, rows become cards. At 900 px or less, filters open as a bottom drawer with "Show N bonds". There is no horizontal page scroll at 360 px.
- **AC-20 Accessibility.** Light and dark themes meet WCAG 2.1 AA contrast. All controls work from the keyboard. The footer says "Not investment advice."

## NFR targets

| Area | Target |
|---|---|
| API latency | `/v1/screener/bonds` and `/v1/screener/facets` p95 ≤ 300 ms and p99 ≤ 800 ms server-side (Lambda duration), measured at warm start against production-sized data (assumed ~10⁴ securities, ~250 trade days × securities in daily summaries). *Amended at G2 review, 2026-11-28:* the targets apply to requests served from the in-memory copy (confirmed by the user). A request that reloads the copy (about once per environment per hour, only the first request of an environment the warm-up does not keep) is measured and reported separately and is expected to take seconds. |
| Throughput | Stays within the existing read throttle of 20 rps, burst 40, and read Lambda reserved concurrency 10. Each filter change sends at most 2 API calls (bonds + facets), debounced by 250 ms. *Amended at G2 review, 2026-11-28:* each screener route also has its own API Gateway throttle of 10 rps, burst 20 (the stage stays at 20/40); accepted risk: when the screener is saturated, existing read routes can see 429s, and the read Lambda's reserved concurrency of 10 is the next limit. Requests reach DPS through the site's CloudFront distribution, whose shared 60 s cache absorbs repeated queries. |
| Database | Live queries on the read-only role within the existing 10 s statement timeout. Any index needed is an additive migration. No new tables are populated by jobs. *Amended at G2 review, 2026-11-28:* there are no live queries per request. Each read Lambda execution environment holds an in-memory copy of the whole screener universe, loaded by a fixed set of three read-only statements (each within the 10 s timeout) and reloaded inside an invocation when older than 60 minutes; the 5-minute warm-up reloads its environment's copy once it is older than 55 minutes. Bonds and facets are computed from that copy. Only the indexes the load needs are added (three), each with `CREATE INDEX CONCURRENTLY` in its own Flyway script outside a transaction, with a check that no index is left invalid. A scheduled warm-up every 5 minutes keeps one environment loaded (not guaranteed). |
| Caching | `Cache-Control: public, max-age=60` on screener responses. The static assets are content-hashed and immutable, and `index.html` has `no-cache`. *Amended at G2 review, 2026-11-28:* the screener responses are also cached for 60 s by the shared CloudFront cache, keyed on the full (client-canonicalised) query string; errors are not cached. Browser caching alone is not a security control. |
| Page | First contentful paint < 2 s at p75 on 4G. JS bundle ≤ 200 KB gzipped. |
| Freshness | The API reflects whatever DPS holds at request time. There is no extra job. The stale banner rule is in AC-14. *Amended at G2 review, 2026-11-28:* agreed reading of "use what is present": a response may be up to 60 minutes old (in-memory copy, chosen because prices change once a day with the bhavcopy, Mon–Fri around 20:00 IST, and NSDL details trickle in) plus 60 s (CloudFront cache). |
| Failure | API errors use the existing RFC 9457 problem format (RFC 9457 obsoletes RFC 7807). The UI shows a retry. A 429 from throttling shows "Busy, retrying" and backs off up to 3 times (1 s, 2 s, 4 s). *Amended at G2 review, 2026-11-28:* retries use full jitter on 1 s, 2 s, 4 s and apply only to 429 and 503, plus a single retry on a network error. |
| Input limits | Filter values are validated against allow-lists. Search is capped at 64 characters and the issuer list at 20. Cursors are capped at 1,024 characters. An invalid request returns 400 without echoing the input. |
| Logging | Existing JSON log format. Per request: route, status, duration in ms, page size, number of active filter groups. No query text, ISINs or IP addresses (consistent with LLD 23.8). *Amended at G2 review, 2026-11-28:* explicit exception: the existing API Gateway access log keeps `sourceIp` (30-day retention) for every route, the screener routes included. Through CloudFront that is an edge address; direct callers' addresses are real. There is no WAF and so no WAF log; this access log stays the only per-client evidence (for direct callers). |
| Metrics | EMF `BondPlatform/DataProcessing`: `ScreenerRequest` (Count; dimensions route and outcome), `ScreenerLatency` (ms; dimension route). *Amended at G2 review, 2026-11-28:* the metric set is the one in LLD section 20.10: `ScreenerRequest` (Count; dimensions `Route` and `Outcome`, with outcomes `SUCCESS`, `FORBIDDEN`, `CLIENT_ERROR`, `SERVER_ERROR`; also `Route` alone), `ScreenerLatency` (ms; dimensions `Route` and `Refreshed`), and `ScreenerCopyLoad` (ms; dimension `Trigger`, `request` or `warmUp`). |
| Alarms | Screener route p95 latency above 300 ms for 3 of 5 minutes. Screener 5xx above 1% for 5 minutes. CloudFront 5xx rate above 1% for 5 minutes (webapp repo). `alert_email` stays unset, as today; this is recorded as tech debt. *Amended at G2 review, 2026-11-28:* no notifications for this pilot. `alert_email` stays unset in both repositories; this is an accepted risk and tech debt and no rollout step depends on it. The alarms still exist: 5 in DPS (4 screener plus RDS `CPUCreditBalance`) and 1 in the webapp (CloudFront 5xx). |
| Security | Public and unauthenticated, like the existing read API. No API key: a key in a browser app is not a secret. Protection is the shared read throttle, input limits and caching. Per-IP rate limiting (AWS WAF) is recorded as tech debt, to add if abuse appears. CORS allows only `https://bonds.kagent.app` on the screener routes and only `GET`. The site has a strict CSP (self only, plus the API origin in `connect-src`), a self-hosted Inter font, no third-party scripts or analytics, and no PII stored or sent. *Amended at G2 review, 2026-11-28:* the webapp calls DPS same-origin through a `/v1/screener/*` behaviour of its CloudFront distribution, so there is no CORS and CSP `connect-src` is `'self'`. CloudFront sends a secret origin header that DPS checks before any other work (403 otherwise). There is no AWS WAF in v1 (pilot): WAF is deferred and stays tech debt, now as a web ACL on the CloudFront distribution (WAF cannot be attached to an HTTP API). Accepted residual risks: there is no per-IP limit, a scraper using varied query strings bypasses the shared cache, and the per-route throttle is the backstop; direct callers can still reach the Lambda (refused with 403, no database work) and use up the route throttle. |
| Compatibility | The read OpenAPI change is additive (1.1.0). Existing endpoints are unchanged. There is no contract or migration change to ingestion. |
| Browsers | Last 2 versions of Chrome, Safari (including iOS), Firefox and Edge. |
| Repo and deploy | New public repo `maverickuser/bond-screener-web`. Terraform and the deploy workflow are written and checked in CI without credentials. Deploy stays inactive until the user creates the OIDC IAM role and sets the `AWS_ROLE_TO_ASSUME` and `HOSTED_ZONE_ID` secrets. No merge deploys before then. |
| Rollout | DPS endpoints merge first (a merge to DPS `main` deploys, per its AGENTS.md). Then the webapp repo and its infrastructure. The webapp deploy goes through its own workflow, never locally. *Amended at G2 review, 2026-11-28:* DPS creates the origin secret before the webapp infrastructure PR merges. *Amended at G3 review, 2026-11-28:* every DPS merge commit carries `[skip ci]`, so no DPS merge deploys; the owner runs one bundled production deploy after D17 (see HLD section 8). |
| Tests | DPS: unit tests >95% (repo gate), integration tests on Postgres for filter, facet and sort correctness, and a latency test on a seeded ~10k dataset. Webapp: Vitest >95% coverage, plus Playwright smoke and responsive tests against a mocked API. *Amended at G2 review, 2026-11-28:* the load test measures one copy load at worst-case volume (time, database CPU, memory) and in-memory p95/p99 for bonds and facets separately; database CPU is modelled as about one load per environment per hour against the burstable instance's baseline; the copy-age boundaries at 55 and 60 minutes are tested. |

## Out of scope (v1)

- Yield (YTM) and XIRR.
- NSDL contract v5: industry, tax-free status, subscription dates, BSE security name, outstanding principal.
- Backfill or refresh of security details.
- NSE data.
- Authentication.
- Any change to ingestion jobs or data-fetch-service.
- A new snapshot or rebuild job.

## Assumptions (confirm at G1)

1. **Rating rule.** When several agencies rate a bond, the rating with the most recent rating date drives the grade and agency. `(CE)`, `(SO)` and similar suffixes are stripped for bucketing. Withdrawn and Suspended ratings count as Unrated. Agencies other than CRISIL, ICRA, India Ratings and CARE map to "Others". *Amended at G2 review, 2026-11-28:* replaced. The lead rating is chosen by agency preference, CRISIL > ICRA > CARE > India Ratings > Others: the most-preferred agency with a notched current rating (within Others, or several names of one agency, the latest rating date, then the existing tie-breaks). Withdrawn, Suspended and short-term ratings have no notch and are skipped for the next agency; a bond with no notched rating is Unrated. Grade chips, rating sort and default order use the lead rating. A bond is a recorded default when any agency's current rating is D, even if the lead rating is not. The agency filter means "rated by any selected agency" (any notched current rating), its chip counts can add up to more than the total, and grade and agency combine as "lead grade in X and rated by any of Y". Every agency's current rating is returned for the row detail.
2. **Issuer type.** Comes from `issuer_ownership_type`: PSU → Government, otherwise Non-PSU, and null → Not known. Listed or private status is left out (no source).
3. **Price.** The latest BSE close price, with face value from the same daily summary. Price in ₹ is the close price as stored. *Amended at G2 review, 2026-11-28:* before the price column ships, a read-only check of production summaries through the public read API decides whether close prices are per bond or per ₹100; if both appear, a normalisation rule is added to the DPS LLD first. *Amended at G3 review, 2026-11-28 (owner decision):* the check is dropped. `close_price` is taken as the rupee price of one bond, with no production scan and no guard. The basis is the bhavcopy contract (`bse-debt-bhavcopy-csv-v2.yaml`, lines 26 and 30) and the BSE fixture `BSE_fgroup01012026.csv`, whose 6 rows with a close price are all near their face value; see DPS LLD 20.6.
4. **Traded volume.** Measured in units (`traded_volume`), summed over calendar windows ending at the dataset's latest trade date.
5. **Data volume.** About 10⁴ securities, not verified against the live `/v1/metrics`. The design will include a seeded load test.

## Answered questions

| Question | Answer |
|---|---|
| Data path | Server-side paged API; the default page is the top 50 by highest rating |
| Facet counts | Server `/facets` endpoint |
| Tie-break | Coupon high → low, then ISIN |
| Webapp | New repo `bond-screener-web`, React + Vite |
| Rollout | Phased: v1 uses existing and derivable fields; the rest is "needs data" |
| Yield | Later; hidden entirely in v1 |
| Universe | Bonds traded on BSE in the last 12 months |
| Hosting | Public at `bonds.kagent.app` |
| Latency | p95 ≤ 300 ms at 20 rps |
| Refresh | No new job; read whatever is present at request time |
| Authentication | None (public). WAF per-IP limit as tech debt |
| New repo | Create `maverickuser/bond-screener-web`, public |
| Deploy access | Merge now, deploy later; the user sets up the OIDC role and secrets |
| Assumptions 1–5 | Accepted with G1 |
