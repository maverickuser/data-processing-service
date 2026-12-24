# Price basis validation against BSE's yields (LLD 26.10, U-YLD-26, AC-8)

An offline harness, not a CI gate. `PriceBasisValidationTest` (JUnit tag `validation`) reads `inputs.csv`, decides each bond with the real `PriceBasisDecider`, computes the version 2 XIRR with the real `BondYieldCalculator`, writes `target/price-basis-validation.md` and asserts the owner's target on population (c) (relaxed at R-VALIDATE on 2026-12-24: median at most 20 bp, at least 60% within 25 bp; first target median at most 10 bp, at least 80%) and that the decider's range step (26.4 step 5) decides exactly the bonds item 7 computes. Only `make test-validation` runs it; `make test-unit` and CI exclude the tag.

## Inputs

`inputs.csv` (about 1.6 MB, 24,208 rows) was extracted on 2026-12-23 from the owner's read-only copies R-DATA-1-20261222 (46 stored `fgroup` files and archives of 13 October to 18 December 2026, NSDL coupon and instrument JSON) and R-DATA-2-20261223 (48 stored `icdm` files of the R-ICDM-BACKFILL runs, 13 October to 22 December). Every day had a stored file, so no archive member was read; the archives' `icdm` members are byte-identical to the stored files on the 46 shared days. The `icdm` days 19 and 22 December have no `fgroup` file and give no row. The local archives of 21 September and 1 October 2026 were not available and are not included. Row kinds and columns are described in `extract_inputs.py`. On 2026-12-24 (D-2a5) a `coupon` column was added to the `B` rows (633 of 878 bonds have one): the rate `coupon_rate_value` would hold under LLD 15.3, the bhavcopy's `COUP0N (%)` on the bond's latest `fgroup` day when non-zero, else NSDL's `couponRate` read up to its first `%`; every other value is byte-identical to the previous file. The extractor writes a zero rate as blank; since step 5 treats a stored rate of 0 as no coupon rate, the blank matches production's effective rule.

Regenerate (the folders are untrusted data: run from this directory, never from inside them):

```
python3 -I extract_inputs.py inputs.csv <R-DATA-1>/runs <R-DATA-2>/runs
make test-validation
```

"Version 1" in the report is the version 1 price convention (every close clean) on the version 2 calculator, so it uses the version 2 cumulative rule; the version 1 calculator is no longer on `main`.

## Results of 2026-12-24, after D-2a5 (copy of target/price-basis-validation.md)

With the coupon condition on step 5 (decision 0030 amendment: the XIRR on `DIRTY` within 0.03 of the coupon rate, inclusive; no coupon rate, no step 5): population (c) 16.62 bp, 63.5% within 25 bp (192 of 199 compared), target **met**. Step 5 decides 7 bonds `DIRTY`/`INFERRED`; 9 meet all its conditions (2 already `DIRTY`/`SOURCE`). Of the 19 bonds step 5 decided after D-2a4, these 7 remain: `INE027E07AL1`, `INE121A07RO8`, `INE148I07WE5`, `INE530L07954`, `INE549K07FC9`, `INE549K08210`, `INE859C07220`. The coupon condition excludes the other 12, now `CLEAN`/`DEFAULT`: `INE027E07BC8`, `INE039A09OA4`, `INE039A09OM9`, `INE148I07LC2`, `INE148I07RN6`, `INE148I07VW9`, `INE413U07277`, `INE477L07AO7`, `INE530L07AF1`, `INE532F07GO8`, `INE549K07BS4`, `INE549K07EE8`. Owner spot-check bonds: `INE027E07AL1` `DIRTY`/`INFERRED` (9.01%, coupon 9.05%), `INE121A07RO8` `DIRTY`/`INFERRED` (7.50%, coupon 8.5%), `INE027E07BC8` `CLEAN`/`DEFAULT` (20.41% on `DIRTY`, coupon 8.65%), `INE549K07EE8` `CLEAN`/`DEFAULT` (−3.38% on `DIRTY`, coupon 9.65%). Holdout: 2 agreements, 0 disagreements, 10 undecided.

Earlier, after D-2a4: Same `inputs.csv` (re-extracted from R-DATA-1-20261222 and R-DATA-2-20261223 on 2026-12-24: byte-identical). With the range step as step 5 of the rule: population (c) 16.66 bp, 63.7% within 25 bp, target **met**; the range step decides 19 bonds `DIRTY`/`INFERRED` (21 meet its conditions, 2 of them already `DIRTY`/`SOURCE`, none contradicted by a `SOURCE` decision); `INE027E07AL1` is `DIRTY`/`INFERRED` by step 5. The holdout now runs steps 2, 4 and 5 without reported prices: 2 agreements (both by step 5), 0 disagreements, 10 undecided.

The first run (2026-12-23, before the range step) gave population (c) 16.62 bp, 63.5% within 25 bp (version 1 convention 17.58 bp, 62.1%), steps 1: 196, 2: 153, 3: 12, 4: 2, 5 (default): 515, holdout 0 agreements of 12, target missed against median at most 10 bp and 80%. Owner evidence at R-VALIDATE: best basis per day 8.71 bp / 81.3%; nearest-price basis 9.73 bp / 79.3%; the |a| ≥ 1 subset 24.07 bp / 54.8%; the XIRR at BSE's own weighted price matches BSE within 0.51 bp median, so the residual is mostly the `fgroup` close against BSE's weighted price, not the basis.

# Price basis validation (U-YLD-26, LLD 26.10)

Bonds 878, fgroup days 6056, days in both files (population (a)) 798, population (c) 199.
Gaps: |version 2 XIRR on the fgroup close − BSE's weighted average yield|, bp; a day is compared when its XIRR is shown (no reason). "Version 1" is the version 1 price convention (every close clean, `CLEAN`/`DEFAULT`) on the version 2 calculator, so with the version 2 cumulative rule.

## 1. Population (c), the target

| rules | days | compared | median abs gap bp | within 25 bp |
|---|---|---|---|---|
| version 2, decided basis | 199 | 192 | 16.62 | 63.5% |
| version 1 price convention | 199 | 190 | 17.58 | 62.1% |

Target: median ≤ 20 bp and at least 60% within 25 bp: **met**.

## 2. Basis agreement on (c)

Agreeing days 106 of 199 (53.3%).

- `INE01CYA7450` CLEAN/DEFAULT 3 days
- `INE01YL07334` CLEAN/DEFAULT 1 day
- `INE01YL07409` CLEAN/DEFAULT 2 days
- `INE01ZK08620` CLEAN/DEFAULT 2 days
- `INE020B07HS2` DIRTY/SOURCE 5 days
- `INE027E07BC8` CLEAN/DEFAULT 1 day
- `INE039A09MD2` CLEAN/DEFAULT 1 day
- `INE03K307223` CLEAN/DEFAULT 2 days
- `INE049A08022` CLEAN/DEFAULT 1 day
- `INE053F07538` CLEAN/DEFAULT 3 days
- `INE053F07835` CLEAN/DEFAULT 4 days
- `INE08E808041` CLEAN/DEFAULT 1 day
- `INE0BUS07BT3` CLEAN/DEFAULT 1 day
- `INE0BUS07CK0` CLEAN/DEFAULT 2 days
- `INE0D8F07055` CLEAN/DEFAULT 2 days
- `INE0E3P08144` CLEAN/DEFAULT 2 days
- `INE0GCN07062` CLEAN/DEFAULT 1 day
- `INE0LWH07096` CLEAN/DEFAULT 2 days
- `INE0LWH07146` CLEAN/DEFAULT 1 day
- `INE0NES07162` CLEAN/DEFAULT 1 day
- `INE0NES07253` CLEAN/DEFAULT 1 day
- `INE0P1407083` CLEAN/DEFAULT 6 days
- `INE101Q07BA9` CLEAN/DEFAULT 1 day
- `INE101Q07BH4` CLEAN/DEFAULT 1 day
- `INE101Q07BI2` CLEAN/DEFAULT 1 day
- `INE101Q07BX1` CLEAN/DEFAULT 2 days
- `INE103C07165` CLEAN/DEFAULT 1 day
- `INE103C07231` CLEAN/DEFAULT 3 days
- `INE138I07044` CLEAN/DEFAULT 1 day
- `INE146O08399` CLEAN/DEFAULT 6 days
- `INE146O08415` CLEAN/DEFAULT 1 day
- `INE14H407108` CLEAN/DEFAULT 1 day
- `INE296G07291` CLEAN/DEFAULT 1 day
- `INE296G07358` CLEAN/DEFAULT 1 day
- `INE296Q07142` CLEAN/DEFAULT 1 day
- `INE321N07772` CLEAN/DEFAULT 1 day
- `INE342T07494` CLEAN/DEFAULT 1 day
- `INE342T07759` CLEAN/DEFAULT 2 days
- `INE403Q07GE0` CLEAN/DEFAULT 1 day
- `INE413U07483` CLEAN/DEFAULT 1 day
- `INE514Q07411` CLEAN/DEFAULT 2 days
- `INE516Q07473` CLEAN/DEFAULT 1 day
- `INE530B07310` CLEAN/DEFAULT 1 day
- `INE530L07970` CLEAN/DEFAULT 1 day
- `INE549K07HR3` CLEAN/DEFAULT 1 day
- `INE549K07JQ1` CLEAN/DEFAULT 1 day
- `INE658F08318` CLEAN/DEFAULT 1 day
- `INE658F08326` CLEAN/DEFAULT 1 day
- `INE735W08079` CLEAN/DEFAULT 1 day
- `INE884Q07814` CLEAN/DEFAULT 1 day
- `INE918K07PR3` CLEAN/DEFAULT 1 day
- `INE964R07184` CLEAN/DEFAULT 4 days
- `INE964R07192` CLEAN/DEFAULT 3 days
- `INE996U07594` CLEAN/DEFAULT 1 day
- `INE998Y07212` CLEAN/DEFAULT 1 day

## 3. Inference holdout (reported prices withheld)

SOURCE decisions 12: agreements 2, disagreements 0, undecided 10.

| ISIN | decision clean:dirty | withheld | points | β | σβ | outcome |
|---|---|---|---|---|---|---|
| `INE01HV07551` | DIRTY/SOURCE 0:2 | CLEAN/DEFAULT | 0 | null | null | undecided |
| `INE01HV07627` | CLEAN/SOURCE 5:0 | CLEAN/DEFAULT | 9 | -0.1479 | 0.2665 | undecided |
| `INE01YL07466` | DIRTY/SOURCE 0:13 | CLEAN/DEFAULT | 0 | null | null | undecided |
| `INE020B07HS2` | DIRTY/SOURCE 0:7 | CLEAN/DEFAULT | 39 | 0.8054 | 0.1268 | undecided |
| `INE04VS07370` | DIRTY/SOURCE 0:2 | DIRTY/INFERRED | 0 | null | null | agrees |
| `INE180C07338` | DIRTY/SOURCE 0:5 | CLEAN/DEFAULT | 0 | null | null | undecided |
| `INE229U07160` | CLEAN/SOURCE 3:0 | CLEAN/DEFAULT | 0 | null | null | undecided |
| `INE229U07186` | CLEAN/SOURCE 2:0 | CLEAN/DEFAULT | 0 | null | null | undecided |
| `INE248U07EW8` | DIRTY/SOURCE 0:3 | DIRTY/INFERRED | 0 | null | null | agrees |
| `INE306N07LM5` | DIRTY/SOURCE 0:3 | CLEAN/DEFAULT | 0 | null | null | undecided |
| `INE549K07GQ7` | CLEAN/SOURCE 2:0 | CLEAN/DEFAULT | 0 | null | null | undecided |
| `INE549K07HJ0` | DIRTY/SOURCE 0:2 | CLEAN/DEFAULT | 0 | null | null | undecided |

## 4. Vote distribution (r = (c − w) ÷ a, a ≥ 1.0, exact a)

Days with c, w above 0 and a ≥ 1.0: 119; clean votes 23, dirty votes 55, no vote 41.

| r | days |
|---|---|
| < -1.0 | 14 |
| [-1.0, -0.9) | 0 |
| [-0.9, -0.8) | 2 |
| [-0.8, -0.7) | 0 |
| [-0.7, -0.6) | 2 |
| [-0.6, -0.5) | 1 |
| [-0.5, -0.4) | 1 |
| [-0.4, -0.3) | 1 |
| [-0.3, -0.2) | 2 |
| [-0.2, -0.1) | 4 |
| [-0.1, 0.0) | 5 |
| [0.0, 0.1) | 4 |
| [0.1, 0.2) | 4 |
| [0.2, 0.3) | 2 |
| [0.3, 0.4) | 2 |
| [0.4, 0.5) | 1 |
| [0.5, 0.6) | 3 |
| [0.6, 0.7) | 4 |
| [0.7, 0.8) | 5 |
| [0.8, 0.9) | 14 |
| [0.9, 1.0) | 15 |
| [1.0, 1.1) | 11 |
| [1.1, 1.2) | 6 |
| [1.2, 1.3) | 2 |
| [1.3, 1.4) | 0 |
| [1.4, 1.5) | 4 |
| [1.5, 1.6) | 1 |
| [1.6, 1.7) | 2 |
| [1.7, 1.8) | 2 |
| [1.8, 1.9) | 0 |
| [1.9, 2.0) | 0 |
| ≥ 2.0 | 5 |

## 5. Population (a), every day in both files (not asserted)

| rules | days | compared | median abs gap bp | within 25 bp |
|---|---|---|---|---|
| version 2, decided basis | 798 | 694 | 63.17 | 24.9% |
| version 1 price convention | 798 | 689 | 70.47 | 23.4% |

## 6. Decisions per step, and bonds beyond 25 bp on (c)

| step and decision | bonds |
|---|---|
| step 1 CLEAN/DEFAULT | 196 |
| step 2 ACCRETED/INFERRED | 153 |
| step 3 CLEAN/SOURCE | 4 |
| step 3 DIRTY/SOURCE | 8 |
| step 4 CLEAN/INFERRED | 1 |
| step 4 DIRTY/INFERRED | 1 |
| step 5 DIRTY/INFERRED | 7 |
| step 6 CLEAN/DEFAULT | 508 |

Bonds of (c) with a version 2 gap above 25 bp:

| ISIN | decision | days above / compared | largest gap bp |
|---|---|---|---|
| `INE01CYA7450` | CLEAN/DEFAULT | 1 / 5 | 36.17 |
| `INE01HV07551` | DIRTY/SOURCE | 1 / 2 | 28.97 |
| `INE01YL07334` | CLEAN/DEFAULT | 2 / 2 | 388.27 |
| `INE01YL07409` | CLEAN/DEFAULT | 3 / 4 | 40.64 |
| `INE01ZK08620` | CLEAN/DEFAULT | 2 / 2 | 430.24 |
| `INE020B07HS2` | DIRTY/SOURCE | 8 / 8 | 133.55 |
| `INE039A09MD2` | CLEAN/DEFAULT | 1 / 1 | 106.37 |
| `INE03K307223` | CLEAN/DEFAULT | 2 / 5 | 75.10 |
| `INE049A08022` | CLEAN/DEFAULT | 1 / 1 | 28.29 |
| `INE04VS07370` | DIRTY/SOURCE | 1 / 2 | 71.84 |
| `INE053F07538` | CLEAN/DEFAULT | 4 / 4 | 181.18 |
| `INE053F07835` | CLEAN/DEFAULT | 1 / 5 | 30.16 |
| `INE0BUS07BT3` | CLEAN/DEFAULT | 1 / 1 | 29.77 |
| `INE0BUS07CK0` | CLEAN/DEFAULT | 1 / 3 | 31.39 |
| `INE0D8F07055` | CLEAN/DEFAULT | 2 / 3 | 30.89 |
| `INE0GCN07062` | CLEAN/DEFAULT | 1 / 1 | 56.68 |
| `INE0LWH07096` | CLEAN/DEFAULT | 2 / 2 | 78.59 |
| `INE0LWH07146` | CLEAN/DEFAULT | 1 / 1 | 132.70 |
| `INE0NES07162` | CLEAN/DEFAULT | 1 / 2 | 60.54 |
| `INE0NES07253` | CLEAN/DEFAULT | 2 / 2 | 62.16 |
| `INE0P1407083` | CLEAN/DEFAULT | 3 / 9 | 41.28 |
| `INE101Q07BA9` | CLEAN/DEFAULT | 1 / 1 | 32.11 |
| `INE101Q07BX1` | CLEAN/DEFAULT | 1 / 6 | 44.33 |
| `INE103C07165` | CLEAN/DEFAULT | 1 / 2 | 40.26 |
| `INE103C07231` | CLEAN/DEFAULT | 3 / 8 | 34.45 |
| `INE138I07044` | CLEAN/DEFAULT | 4 / 5 | 32.64 |
| `INE296Q07142` | CLEAN/DEFAULT | 1 / 1 | 40.48 |
| `INE321N07772` | CLEAN/DEFAULT | 1 / 1 | 80.31 |
| `INE342T07494` | CLEAN/DEFAULT | 2 / 3 | 67.17 |
| `INE385W07075` | CLEAN/DEFAULT | 1 / 1 | 51.02 |
| `INE403Q07GE0` | CLEAN/DEFAULT | 1 / 2 | 33.51 |
| `INE514Q07411` | CLEAN/DEFAULT | 2 / 6 | 92.41 |
| `INE516Q07473` | CLEAN/DEFAULT | 1 / 1 | 39.94 |
| `INE530L07970` | CLEAN/DEFAULT | 1 / 2 | 53.00 |
| `INE549K07HR3` | CLEAN/DEFAULT | 1 / 1 | 37.93 |
| `INE658F08326` | CLEAN/DEFAULT | 1 / 1 | 41.52 |
| `INE735W08079` | CLEAN/DEFAULT | 1 / 1 | 30.49 |
| `INE884Q07814` | CLEAN/DEFAULT | 1 / 1 | 45.49 |
| `INE918K07PR3` | CLEAN/DEFAULT | 1 / 1 | 836.06 |
| `INE964R07184` | CLEAN/DEFAULT | 2 / 8 | 58.98 |
| `INE964R07192` | CLEAN/DEFAULT | 1 / 6 | 30.24 |
| `INE998Y07212` | CLEAN/DEFAULT | 1 / 1 | 30.43 |

## 7. Range step (plan Q3 (B), step 5 of the rule since D-2a4)

The rule's step 5 decides 7 bonds `DIRTY`/`INFERRED` (the bonds below that no earlier step decided). Would decide `DIRTY`: 9 bonds. Bonds meeting the price conditions that a `SOURCE` `CLEAN` decision contradicts (so excluded by the no-opposing-vote condition): 0.

| ISIN | latest building day | a | decision | XIRR on CLEAN | XIRR on DIRTY |
|---|---|---|---|---|---|
| `INE027E07AL1` | 2026-12-17 | 6.1240 | DIRTY/INFERRED | -0.0837 | 0.0901 |
| `INE04VS07370` | 2026-12-08 | 7.0788 | DIRTY/SOURCE | -0.1268 | 0.1037 |
| `INE121A07RO8` | 2026-11-09 | 7.6850 | DIRTY/INFERRED | -0.4759 | 0.0750 |
| `INE148I07WE5` | 2026-12-07 | 6.9800 | DIRTY/INFERRED | -0.1282 | 0.0956 |
| `INE248U07EW8` | 2026-12-04 | 8.5040 | DIRTY/SOURCE | -0.4184 | 0.1227 |
| `INE530L07954` | 2026-11-05 | 7.9120 | DIRTY/INFERRED | -0.2654 | 0.1241 |
| `INE549K07FC9` | 2026-12-18 | 8.8850 | DIRTY/INFERRED | -0.7361 | 0.1056 |
| `INE549K08210` | 2026-11-23 | 6.5410 | DIRTY/INFERRED | -0.0862 | 0.1128 |
| `INE859C07220` | 2026-12-11 | 1.4913 | DIRTY/INFERRED | -0.0519 | 0.0947 |

Meeting the price conditions but excluded because the XIRR on DIRTY is more than 0.03 from the coupon rate, or the bond has none (D-2a5): 12.

| ISIN | latest building day | XIRR on DIRTY | coupon rate |
|---|---|---|---|
| `INE027E07BC8` | 2026-12-04 | 0.2041 | 0.0865 |
| `INE039A09OA4` | 2026-11-17 | 0.1762 | 0.0875 |
| `INE039A09OM9` | 2026-10-30 | 0.0173 | 0.1070 |
| `INE148I07LC2` | 2026-10-23 | 0.1434 | 0.0925 |
| `INE148I07RN6` | 2026-12-08 | 0.1817 | 0.0990 |
| `INE148I07VW9` | 2026-10-14 | 0.1301 | 0.0965 |
| `INE413U07277` | 2026-10-23 | 0.2107 | 0.10 |
| `INE477L07AO7` | 2026-12-04 | 0.1692 | 0.0850 |
| `INE530L07AF1` | 2026-12-08 | 0.1288 | 0.095 |
| `INE532F07GO8` | 2026-12-14 | 0.0409 | 0.0950 |
| `INE549K07BS4` | 2026-12-17 | 0.1384 | 0.0870 |
| `INE549K07EE8` | 2026-12-17 | -0.0338 | 0.0965 |

## 8. The AC-5 bond, `INE027E07AL1`

Decision DIRTY/INFERRED, step 5, clean:dirty votes 0:0, points 0, β null, σβ null, evidence through 2026-12-17.

| trade date | builds | c | a | w (icdm) | r | vote | gap v2 bp |
|---|---|---|---|---|---|---|---|
| 2026-10-19 | true | 105.2000 | 4.6610 | none | none | none | none |
| 2026-10-21 | true | 104.6000 | 4.7110 | none | none | none | none |
| 2026-11-02 | true | 104.6000 | 5.0080 | none | none | none | none |
| 2026-11-09 | true | 105.3010 | 5.1820 | none | none | none | none |
| 2026-11-23 | true | 106.0000 | 5.5290 | none | none | none | none |
| 2026-12-07 | true | 105.8030 | 5.8760 | none | none | none | none |
| 2026-12-08 | true | 105.4080 | 5.9010 | none | none | none | none |
| 2026-12-09 | true | 106.0800 | 5.9260 | none | none | none | none |
| 2026-12-11 | true | 106.7000 | 6.0250 | none | none | none | none |
| 2026-12-15 | true | 106.9000 | 6.0750 | none | none | none | none |
| 2026-12-16 | true | 106.8000 | 6.0990 | none | none | none | none |
| 2026-12-17 | true | 106.0500 | 6.1240 | none | none | none | none |

