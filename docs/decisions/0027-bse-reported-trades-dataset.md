# 0027 — Ingest BSE's reported trades (`icdm`) as a dataset

Date: 2026-12-22
Status: accepted (G2 approved 2026-12-22; [design](../specs/yield-price-basis-hld.md))

## Context

The daily `DEBTBHAVCOPY{DDMMYYYY}.zip` holds three members: `fgroup`, `icdm` and `wdm`. The fetch service extracts only `fgroup` (its LLD section 5) and this service reads only that (section 2.2). `icdm` lists BSE's reported over-the-counter corporate bond trades, about 420 to 440 ISINs a day, with a weighted average price per ₹100 of face value that the calibration of decision 0021 showed to be clean, and BSE's weighted average yield. About 89 of its ISINs are also in `fgroup` each day. Comparing the two on the same day is the only direct evidence of whether a bond's `fgroup` close includes accrued interest (decision 0028). The owner chose on 2026-12-22 to ingest it as a new dataset.

## Decision

- A new dataset `urn:bond-platform:dataset:bse-icdm-trades`, fetch event `daily-icdm`, file `{exchangeName}_icdm{DDMMYYYY}.csv`, with the bhavcopy's inputs, subject and ordering group `trade-date:{date}` (LLD 26.1). Contracts `bse-icdm-csv-v1` and `bse-icdm-mapping-v1` (LLD 26.3), with a new normalizer `slashDateToDash` for BSE's `DD/MM/YYYY` maturity date and a new contract footer rule `bseNote` (`file.footer`, LLD 5.1): BSE ends the file with blank lines and the one-cell record `NOTE:-"Trading price indicates price in per 100 basis"`, which the CSV reader would otherwise refuse as `MALFORMED_CSV`.
- Accepted rows go to `securities_data.security_reported_trade_summaries` (V17), keyed like the daily summaries, only for ISINs that already have a security. The dataset never creates a security or asks NSDL for details; other rows stay in the canonical file only.
- The submission OpenAPI becomes 1.1.0, additively (`daily-icdm` and the URN); data-fetch-service re-syncs its copy.
- A missing or malformed `icdm` file never affects the bhavcopy: the two are separate jobs.
- Job counts are the four CSV counts of LLD 20.3 (footer excluded); untracked and footer records are logged, not counted, so the read schema does not change.
- The reprocess command of decision 0026 selects jobs by dataset (LLD 25.2, amended here): steps 1 and 4 read only the selected dataset's jobs, `BSE` means the bhavcopy dataset, and reported-trades jobs are never candidates, never block a bhavcopy, and are not reprocessed.
- A bond new on a day has no reported price stored for that day when the `icdm` job runs before the bhavcopy (it is untracked then); a forced rerun of that `icdm` job stores it. This is accepted rather than storing rows without a security.

## Consequences

- LLD sections 2.1, 5.1, 17, 20.3, 22.1, 23.5, 23.8, 25.2 and 26.1 to 26.3; decision 0026's selection (amended, see its status line); contracts (six files instead of four), `check_contracts.rb`, AGENTS.md's purpose and contract count; submission OpenAPI 1.1.0 (YAML and JSON).
- The fetch service adds the event (fetch decision 0006) and is released by the owner after this service accepts the URN; a submission sent earlier would be refused with `400`.
- Tests U-CSV-15, U-CON-07, U-ADM-10, I-CSV-11, I-ADM-09, I-DB-09; U-ADM-07 and I-ADM-08 extended.
- Kept like every business table; about 100 to 200 rows a trade day.
