# Bond trading chart

Status: complete, except the owner's alarm check (T6). Design approved at G2 on 2027-01-02; task plan approved at G3 on 2027-01-02. Decision record: [0045](../../decisions/0045-trading-chart-in-volume-series.md). Lead repository: data-processing-service.

Goal: one "Price, yield and trading" view on the bond page and list popup, with every value from the `/volumes` route.

- [Approved requirement](bond-trading-chart/requirement.md) and [high-level design](../../specs/bond-trading-chart-hld.md)
- This repository's design: [LLD](../../specs/structured-file-processing-lld.md) sections 20.11 and 20.13; tests U-SCR-80 to U-SCR-85, I-SCR-32 and I-READ-23 in [testing-strategy.md](../../engineering/testing-strategy.md)
- Web part: bond-screener-web `docs/plans/completed/bond-trading-chart.md` and its decision 0045

## Gates

| Gate | State |
|---|---|
| G1 requirements | approved 2027-01-01 |
| G2 design | approved 2027-01-02 |
| G3 plan | approved 2027-01-02 (in advance, on the condition that the critique is clean) |

## Merge triggers

Both repositories' `deploy.yml` runs on every push to `main`, with no path filter, so every merge deploys. No merge uses `[skip ci]`, design PRs (D-0, W-0) included, following the owner's last decision (Q-B, 2026-12-22, [yield-price-basis plan](../active/yield-price-basis.md)); confirmed at G2. `ci.yml` runs on pull requests; the other workflows of this repository are not started by a merge, except `smoke.yml` after a successful deployment.

## Tasks, in merge order

T1 and T7 may run in parallel, and so may T6 and T8 after T5; T14 follows T6 and T13; the rest follow in the order listed.

| Task | Repository | Scope | Tests |
|---|---|---|---|
| T1 (D-0) | data-processing-service | Design documents | - |
| T7 (W-0) | bond-screener-web | Design documents | - |
| T2 (D-1a) | data-processing-service | `TradingChart` domain: days, volume scale and tiles, size filter, labels; not yet called | U-SCR-80, U-SCR-82, U-SCR-83 |
| T3 (D-1b) | data-processing-service | `TradingChart` domain: price and yield days, panes, ticks, changes; not yet called | U-SCR-80, U-SCR-81, U-SCR-83 |
| T4 (D-2a) | data-processing-service | Read of trades and yields; the use case builds the chart, not yet in the response; the PR records the 12-month read latency | U-SCR-84, I-SCR-32 |
| T5 (D-2b) | data-processing-service | Response and read OpenAPI 1.18.0 (YAML and JSON); the PR records the size and end-to-end latency of a 12-month bond answer against the 300 ms p95 alarm | U-SCR-85, I-READ-23 |
| T6 | data-processing-service | Owner release check, no PR: after T5 deploys, the volumes alarms (needs AWS credentials); blocks only T14 | - |
| T8 (W-1) | bond-screener-web | Re-sync to 1.18.0, view types, shape check, fixtures; starts once a public GET through `https://bonds.kagent.app` answers `chart` | U-WEB-68, C-WEB-01, C-WEB-02 |
| T9 (W-2a) | bond-screener-web | Chart text, lint rule, tiles, table and the price-basis line (`priceBasisText`, which the web's yield-price-basis W-2 then reuses); not yet used | U-WEB-47, U-WEB-69, U-WEB-74 |
| T10 (W-2b) | bond-screener-web | Panes, date labels and styles; not yet used | U-WEB-20, U-WEB-70 |
| T11 (W-2c) | bond-screener-web | Chart container: day selection, readout, periods, filters, states; not yet used | U-WEB-71 to U-WEB-73 |
| T12 (W-3) | bond-screener-web | Switch bond page and popup; remove the period table and the old chart's Playwright spec and cases | U-WEB-25, U-WEB-26, U-WEB-35, U-WEB-73, U-WEB-75, I-WEB-16, I-WEB-19, I-WEB-20, I-WEB-38 to I-WEB-40 |
| T13 (W-4) | bond-screener-web | Delete the old chart, its text, styles and unit tests; close the web plan and status | U-WEB-26, U-WEB-31, U-WEB-35 |
| T14 (D-3) | data-processing-service | Close this plan and the status file, after T6 and T13 | - |

## PRs

| Task | Branch | PR | State |
|---|---|---|---|
| T1 | `docs/bond-trading-chart` | [#198](https://github.com/maverickuser/data-processing-service/pull/198) | merged (53bd00d) |
| T7 | `docs/bond-trading-chart-web` | [bond-screener-web#75](https://github.com/maverickuser/bond-screener-web/pull/75) | merged (ebcb56d) |
| T2 (D-1a) | `feat/bond-trading-chart-domain-volume` | [#199](https://github.com/maverickuser/data-processing-service/pull/199) | merged (d5b8108) |
| T3 (D-1b) | `feat/bond-trading-chart-domain-price-yield` | [#200](https://github.com/maverickuser/data-processing-service/pull/200) | merged (3160024) |
| T4 (D-2a) | `feat/bond-trading-chart-read` | [#201](https://github.com/maverickuser/data-processing-service/pull/201) | merged (a6bf4b1) |
| T5 (D-2b) | `feat/bond-trading-chart-response` | [#202](https://github.com/maverickuser/data-processing-service/pull/202) | merged (e023d3a) |
| T8 (W-1) | `feat/bond-trading-chart-contract` | [bond-screener-web#76](https://github.com/maverickuser/bond-screener-web/pull/76) | merged |
| T9 (W-2a) | `feat/bond-trading-chart-text` | [bond-screener-web#77](https://github.com/maverickuser/bond-screener-web/pull/77) | merged |
| T10 (W-2b) | `feat/bond-trading-chart-panes` | [bond-screener-web#78](https://github.com/maverickuser/bond-screener-web/pull/78) | merged |
| T11 (W-2c) | `feat/bond-trading-chart-interaction` | [bond-screener-web#79](https://github.com/maverickuser/bond-screener-web/pull/79) | merged |
| T12 (W-3) | `feat/bond-trading-chart-switch` | [bond-screener-web#80](https://github.com/maverickuser/bond-screener-web/pull/80) | merged |
| T13 (W-4) | `feat/bond-trading-chart-remove-old` | [bond-screener-web#81](https://github.com/maverickuser/bond-screener-web/pull/81) | merged |
| T6 | none | none | open: the owner checks the alarms later ([tech debt](../tech-debt.md)) |
| T14 (D-3) | `docs/bond-trading-chart-close` | [#203](https://github.com/maverickuser/data-processing-service/pull/203) | in review |

## Task DAG

Source: [tasks.json](bond-trading-chart/tasks.json). Solid arrows are dependencies; dotted arrows are stack order.

```mermaid
flowchart TD
  subgraph S1["S1 · data-processing-service"]
    T1["T1: D-0 design documents (data service)<br/>design · merged"]
    T2["T2: D-1a TradingChart domain: days, volume scale, volume tiles, size filter and labels (not called)<br/>code · merged"]
    T3["T3: D-1b TradingChart domain: price and yield days, panes, ticks, changes and tiles (not called)<br/>code · merged"]
    T4["T4: D-2a Read the bond's trades and yields in the volumes snapshot and build the chart (not yet in the response)<br/>code · merged"]
    T5["T5: D-2b Volumes response gains chart; read OpenAPI 1.18.0 (YAML and JSON)<br/>contract · merged"]
    T14["T14: D-3 Close the lead plan and status file<br/>docs · pr_open"]
  end
  subgraph S2["S2 · data-processing-service"]
    T6["T6: Owner checks the volumes latency and 5xx alarms after the D-2b deploy<br/>release · planned"]
  end
  subgraph S3["S3 · bond-screener-web"]
    T7["T7: W-0 design documents (web)<br/>design · merged"]
    T8["T8: W-1 Re-sync to read OpenAPI 1.18.0: view types, shape check, fixtures<br/>contract · merged"]
    T9["T9: W-2a Chart text, arithmetic lint rule, tiles and table (not used)<br/>code · merged"]
    T10["T10: W-2b Price, yield and volume panes with date labels and styles (not used)<br/>code · merged"]
    T11["T11: W-2c TradingChart container: day selection, readout, periods, issuer choice, More filters and states (not used)<br/>code · merged"]
    T12["T12: W-3 Switch the bond page and list popup to the new chart; remove the period table; Playwright specs<br/>code · merged"]
    T13["T13: W-4 Delete the old liquidity chart, its text and styles; close the web plan and status<br/>code · merged"]
  end
  T1 --> T2
  T2 --> T3
  T3 --> T4
  T4 --> T5
  T5 --> T6
  T7 --> T8
  T5 --> T8
  T8 --> T9
  T9 --> T10
  T10 --> T11
  T11 --> T12
  T12 --> T13
  T6 --> T14
  T13 --> T14
  T5 -.-> T14
  class T1,T2,T3,T4,T5,T7,T8,T9,T10,T11,T12,T13 merged
  class T14 pr_open
  classDef merged fill:#d3f9d8,stroke:#2b8a3e
  classDef approved fill:#e7f5ff,stroke:#1971c2
  classDef pr_open fill:#fff9db,stroke:#e67700
  classDef blocked fill:#ffe3e3,stroke:#c92a2a
```

Waves (`dag.py waves`):

```text
wave 1: T1 (data-processing-service), T7 (bond-screener-web)
wave 2: T2 (data-processing-service)
wave 3: T3 (data-processing-service)
wave 4: T4 (data-processing-service)
wave 5: T5 (data-processing-service)
wave 6: T6 (data-processing-service), T8 (bond-screener-web)
wave 7: T9 (bond-screener-web)
wave 8: T10 (bond-screener-web)
wave 9: T11 (bond-screener-web)
wave 10: T12 (bond-screener-web)
wave 11: T13 (bond-screener-web)
wave 12: T14 (data-processing-service)
```

## Progress log

- 2027-01-01: design written for G2.
- 2027-01-02: G2 approved; task plan written for G3 and revised after critique round 1; critique round 2 clean and G3 approved.
- 2027-01-02: T1 and T7 opened; the review found that the price-basis line was never built, so T9 builds it.
- 2027-01-02: T2 built: `TradingChart.of(volumes, range)` with days, volume scale, volume tiles, size filter and labels (U-SCR-80, U-SCR-82, U-SCR-83), not called. T3 adds the `trades` and `scope` arguments with the values that need them.
- 2027-01-02: T3 built: `TradingChart.of(volumes, trades, scope, range)` adds each day's price and yield, the panes with their ticks, the changes, their tiles and the price basis (U-SCR-80, U-SCR-81, U-SCR-83), not called. `DailyTrade` was committed first, so that T4 could start in parallel.
- 2027-01-02: T4 built: the volumes read gains the bond's trades and stored yields for `BOND` with `DAY`, and `GetScreenerVolumes` builds the chart (U-SCR-84, I-SCR-32), not in the response. Latency of the 12-month read (250 rows, 2.5 million summaries stored, PostgreSQL 16 with 2 CPUs and 1 GiB, 200 warm reads on a busy developer machine): median 7.8 ms and p95 20.5 ms with the trades, 4.2 ms and 5.5 ms without them.
- 2027-01-02: T4 review (#201): a calculation version 1 record gives the chart no price basis even with a stale stored pair (LLD 26.7), and an unknown stored value is no longer quoted in the log. Latency measured again with trades, turnover and schedule repairs seeded, on a quieter machine: first read of each of 20 bonds, median 16.7 ms and maximum 63.7 ms (part of the blocks were in the database's buffers and the operating system may have held the rest, so not a cold disk); 200 repeated reads of one bond, median 5.1 ms and p95 6.6 ms with the trades, 4.0 ms and 4.7 ms without them.
- 2027-01-02: T5 built: the volumes response sends `chart` and the read API is at 1.18.0 (U-SCR-85, I-READ-23). A 12-month bond answer with all 261 weekdays traded is 137,849 bytes (16,045 gzipped). Its latency through the application's filters, controller and JSON writing, without network, API Gateway or Lambda (200 warm requests, 261,000 summaries stored, PostgreSQL 16 in Docker on a busy developer machine): median 9.7 ms and p95 11.3 ms, against the 300 ms p95 alarm. The first request, which also loads the screener copy, took 779 ms.
- 2027-01-02: T4 and T5 merged and deployed; a public GET of a bond's volumes answered 200 with `chart`.
- 2027-01-02: T8 to T13 merged in bond-screener-web. After seeing the chart, the owner also asked for tiles two in a row on a phone, lakh and crore, percentage points and whole rupees from ₹1 lakh; bond-screener-web records them.
- 2027-01-02: T14 closes this plan before T6 at the owner's request: they check the two alarms later. Later ideas (controls on one row, a clearer chosen day, interest payment markers, which need dates in `chart`) are in bond-screener-web's tech debt.
