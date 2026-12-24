#!/usr/bin/env python3
"""Offline calibration of the yield's settlement rule against BSE's icdm file (decision 0021).

Not a test and not run by CI. Two steps, standard library only:

  python3 -I calibrate_icdm.py extract ICDM_CSV OUT_INPUTS_CSV NSDL_DIR [NSDL_DIR ...]
      Reads BSE's icdm file (Weighted Average Price per 100 and Weighted Average Yield) and,
      for each of its ISINs, NSDL's coupon-details and instrument-details JSON found under the
      NSDL directories (layout raw/<kind>/<n>/<ISIN>_<kind>.json). Writes one row per cash flow.

  python3 -I calibrate_icdm.py calibrate INPUTS_CSV OUT_RESULTS_CSV
      For every bond with a reliable schedule, computes the XIRR (Actual/365 Fixed, annual
      compounding) of the dirty price (clean = WAP per 100 x outstanding face value, plus accrued
      interest) under three settlement rules, the XIRR with the price taken as already dirty
      (no accrued interest added), and the street yield (compounded at the coupon
      frequency) under T+0, and compares each with BSE's yield. Prints the summary table.

Rules follow LLD section 24 (due dates unadjusted; a payment whose record date is on or before
settlement is the seller's; accrued = next interest x elapsed / period, negative when ex-interest).
Binary floating point is acceptable here: results are compared at 0.01 percentage point.
"""
import csv
import glob
import json
import os
import statistics
import sys
from datetime import date, timedelta

TRADE_DATE = date(2026, 10, 1)  # icdm01102026: Thursday; 2 Oct 2026 is a Friday exchange holiday
RULES = {
    "T+0": TRADE_DATE,
    "next weekday": date(2026, 10, 2),
    "next business day": date(2026, 10, 5),
}
CLEAN_AS_DIRTY = "T+0, price taken as dirty"
FULL = {"Full Redemption", "Redemption"}
PRINCIPAL = {"Full Redemption", "Partial Redemption", "Redemption"}


def ddmmyyyy(text):
    if not text or text == "-":
        return None
    d, m, y = text.split("-")
    return date(int(y), int(m), int(d))


def extract(icdm_path, out_path, roots):
    lines = [l for l in open(icdm_path, encoding="utf-8").read().splitlines() if l.strip()]
    rows = {r["ISIN No."].strip(): r for r in csv.DictReader(lines) if r.get("ISIN No.")}
    found, details = {}, {}
    for root in roots:
        for f in glob.glob(os.path.join(root, "*", "raw", "coupon-details", "*", "*_coupon-details.json")):
            found.setdefault(os.path.basename(f).split("_")[0], f)
        for f in glob.glob(os.path.join(root, "*", "raw", "instrument-details", "*", "*_instrument-details.json")):
            details.setdefault(os.path.basename(f).split("_")[0], f)
    with open(out_path, "w", newline="", encoding="utf-8") as out:
        w = csv.writer(out)
        w.writerow(["isin", "coupon", "face_value", "wap", "way", "allotment_date", "redemption_date",
                    "event", "record_date", "due_date", "amount"])
        for isin in sorted(set(rows) & set(found)):
            r = rows[isin]
            detail = details.get(isin)
            allot, redemption = "", ""
            if detail:
                inst = json.load(open(detail, encoding="utf-8"))["instrumentsVo"]["instruments"]
                allot = inst.get("allotmentDate") or ""
                redemption = inst.get("redemptionDate") or ""
            cfs = (json.load(open(found[isin], encoding="utf-8")).get("coupensVo") or {}) \
                .get("cashFlowScheduleDetails", {}).get("cashFlowSchedule") or []
            base = [isin, r["Coupon (%)"], r["Face Value"], r["Weighted Average Price"],
                    r["Weighted Average Yield"], allot, redemption]
            if not cfs:
                w.writerow(base + ["", "", "", ""])
            for c in cfs:
                amt = c.get("amountPayable")
                w.writerow(base + [c.get("cashFlowsEvent") or "", c.get("recordDate") or "",
                                   c.get("dueDate") or "", "" if amt is None else amt])


def solve(f, lo=-0.99, hi=10.0):
    if f(lo) * f(hi) > 0:
        return None
    for _ in range(300):
        mid = (lo + hi) / 2
        if (f(mid) > 0) == (f(lo) > 0):
            lo = mid
        else:
            hi = mid
    return (lo + hi) / 2


def add_months(d, months):
    y, m = divmod(d.month - 1 + months, 12)
    year, month = d.year + y, m + 1
    for day in (d.day, 30, 29, 28):
        try:
            return date(year, month, min(d.day, day))
        except ValueError:
            continue
    raise ValueError(d)


def periods_back(s, d, step):
    """ISMA periods from s to d: whole notional periods counted back from d by `step` months,
    plus the share of the notional period that contains s (LLD 24.5)."""
    k, hi = 0, d
    while add_months(d, -step * (k + 1)) > s:
        k += 1
        hi = add_months(d, -step * k)
    lo = add_months(d, -step * (k + 1))
    return k + (hi - s).days / (hi - lo).days


def redemption_kind(event):
    """FULL, PARTIAL or None, as PaymentKind reads an event type."""
    if event == "Partial Redemption":
        return "PARTIAL"
    return "FULL" if event in FULL else None


def final_redemption(flows):
    """(due date, kind) of the latest full redemption, else the latest partial one, else
    (None, None) (LLD 24.3 step 2a)."""
    for kind in ("FULL", "PARTIAL"):
        dates = [x[2] for x in flows if redemption_kind(x[0]) == kind]
        if dates:
            return max(dates), kind
    return None, None


def resolve(flows):
    """LLD 24.3 step 2 over all payments: clusters of one kind under 15 days apart keep the entry
    recorded last. One NSDL file has one recording time, so a cluster here is a tie. A payment
    not of the final redemption's kind due on its date never joins a cluster (a short final
    period); the final redemption is the latest full redemption, otherwise the latest partial
    one (calculation version 3, decision 0031, LLD 24.3 step 2a)."""
    final_date, final_kind = final_redemption(flows)
    out, tie = [], False
    for kind in sorted({x[0] for x in flows}):
        same = sorted((x for x in flows if x[0] == kind), key=lambda x: x[2])
        cluster = []
        for x in same:
            exempt = x[2] == final_date and redemption_kind(x[0]) != final_kind
            joins = cluster and (x[2] - cluster[-1][2]).days < 15 and not exempt
            if joins:
                cluster.append(x)
            else:
                if len(cluster) > 1:
                    tie = True
                out.extend(cluster[-1:])
                cluster = [x]
        if len(cluster) > 1:
            tie = True
        out.extend(cluster[-1:])
    return sorted(out, key=lambda x: x[2]), tie


def bond_yields(flows, allot, face, wap, redemption_date=None):
    """flows: [(event, record, due, amount)]. Returns ({rule: xirr}, (street, m), reason).

    Mirrors LLD 24.3 to 24.5: last recorded per event and due date; moved payments resolved over
    all payments; kept = due after settlement and record date after it or missing; reasons in the
    LLD's order; coupon dates are Interest payments above 0 (or without an amount); accrued
    interest is the next kept coupon's interest x elapsed / period, rounded to paise.
    """
    if not flows:
        return None, None, "NO_CASH_FLOWS"
    last = {}
    for e, rec, due, amt in flows:
        last[(e, due)] = (e, rec, due, amt)
    flows, tie = resolve(list(last.values()))
    coupon_dates = sorted({x[2] for x in flows if x[0] == "Interest" and (x[3] is None or x[3] > 0)})
    out, street = {}, None
    for rule, s in RULES.items():
        due_after = [x for x in flows if x[2] > s]
        kept = [x for x in due_after if not (x[1] and x[1] <= s)]
        if (redemption_date and redemption_date <= s) or (due_after and not kept):
            return None, None, "MATURED"
        full = [x for x in kept if x[0] in FULL]
        if tie:
            return None, None, "INCONSISTENT_SCHEDULE (near-duplicates)"
        if not due_after:
            return None, None, "INCONSISTENT_SCHEDULE (schedule ends early)"
        if not full or any(x[2] > full[-1][2] for x in kept):
            return None, None, "INCONSISTENT_SCHEDULE (full redemption)"
        if redemption_date and abs((full[-1][2] - redemption_date).days) >= 15:
            return None, None, "INCONSISTENT_SCHEDULE (redemption date)"
        redemption = full[-1][2]
        kept_coupons = [d for d in coupon_dates if any(x[2] == d for x in kept)]
        n = kept_coupons[0] if kept_coupons else None
        paid_at_maturity = coupon_dates == [redemption]
        l = None
        if n is not None and not paid_at_maturity:
            earlier = [d for d in coupon_dates if d < n]
            l = earlier[-1] if earlier else allot
            if l is None:
                return None, None, "INCONSISTENT_SCHEDULE (no accrual start)"
        if any(x[3] is None for x in kept):
            return None, None, "MISSING_FUTURE_AMOUNTS"
        if any(x[3] < 0 for x in kept):
            return None, None, "INCONSISTENT_SCHEDULE (negative amount)"
        r_total = sum(x[3] for x in kept if x[0] in PRINCIPAL)
        if not 0.5 <= r_total / face <= 5:
            return None, None, "INCONSISTENT_SCHEDULE (face value)"
        if len(full) > 1 and (any(x[3] >= face for x in full[:-1]) or r_total > 1.25 * face):
            return None, None, "INCONSISTENT_SCHEDULE (several full redemptions)"
        accrued = 0.0
        if l is not None:
            i_n = sum(x[3] for x in kept if x[2] == n and x[0] == "Interest")
            accrued = round(i_n * (s - l).days / (n - l).days, 2)
        outstanding = min(face, r_total)
        clean = wap / 100 * outstanding
        dirty = clean + accrued
        cf = {}
        for e, _, due, amt in kept:
            cf[due] = cf.get(due, 0.0) + amt
        items = sorted(cf.items())
        out[rule] = solve(lambda r: sum(a / (1 + r) ** ((d - s).days / 365) for d, a in items) - dirty)
        if rule == "T+0":  # the price taken as already dirty
            out[CLEAN_AS_DIRTY] = solve(lambda r: sum(a / (1 + r) ** ((d - s).days / 365)
                                                      for d, a in items) - clean)
            m = None
            if not coupon_dates or paid_at_maturity:
                m = 1
            elif len(coupon_dates) >= 2:
                gaps = sorted((b - a).days for a, b in zip(coupon_dates, coupon_dates[1:]))
                g = gaps[len(gaps) // 2]
                m = 12 if 25 <= g <= 35 else 4 if 85 <= g <= 97 else 2 if 175 <= g <= 190 \
                    else 1 if 355 <= g <= 375 else None
            if m:
                step = 12 // m
                window = {12: (25, 35), 4: (85, 97), 2: (175, 190), 1: (355, 375)}[m]
                regular = lambda a, b: window[0] <= (b - a).days <= window[1]
                if coupon_dates and not paid_at_maturity:
                    before = [d for d in coupon_dates if d <= s]
                    p0 = before[-1] if before else allot
                    after = [d for d in coupon_dates if d > s]
                    times, prev = {}, None
                    for c in after:
                        if prev is None:
                            times[c] = (c - s).days / (c - p0).days if p0 and regular(p0, c) \
                                else periods_back(s, c, step)
                        else:
                            times[c] = times[prev] + (1 if regular(prev, c) else periods_back(prev, c, step))
                        prev = c
                    for d, _ in items:
                        if d in times:
                            continue
                        prior = [c for c in after if c < d]
                        nxt = [c for c in after if c > d]
                        if prior and nxt:
                            times[d] = times[prior[-1]] + (d - prior[-1]).days / (nxt[0] - prior[-1]).days
                        elif prior:
                            times[d] = times[prior[-1]] + periods_back(prior[-1], d, step)
                        else:
                            q = after[0]
                            times[d] = times[q] - (q - d).days / (q - p0).days
                else:
                    times = {d: periods_back(s, d, step) for d, _ in items}
                y = solve(lambda y: sum(a / (1 + y / m) ** times[d] for d, a in items) - dirty)
                street = (y, m)
    return out, street, None


def calibrate(inputs, out_path):
    bonds = {}
    for r in csv.DictReader(open(inputs, encoding="utf-8")):
        b = bonds.setdefault(r["isin"], {"face": float(r["face_value"]), "wap": float(r["wap"]),
                                         "way": float(r["way"]), "coupon": r["coupon"],
                                         "allot": ddmmyyyy(r["allotment_date"]),
                                         "redemption": ddmmyyyy(r["redemption_date"]), "flows": []})
        if r["due_date"] and r["event"]:
            b["flows"].append((r["event"], ddmmyyyy(r["record_date"]), ddmmyyyy(r["due_date"]),
                               float(r["amount"]) if r["amount"] else None))
    results, excluded = [], []
    for isin, b in sorted(bonds.items()):
        ys, street, reason = bond_yields(b["flows"], b["allot"], b["face"], b["wap"], b["redemption"])
        if reason or any(v is None for v in ys.values()):
            excluded.append((isin, reason or "NOT_CONVERGED"))
            continue
        row = {"isin": isin, "coupon": b["coupon"], "wap": b["wap"], "bse_way": b["way"]}
        for rule, v in ys.items():
            row[rule] = round(v * 100, 4)
            row[rule + " err_bp"] = round((v * 100 - b["way"]) * 100, 2)
        if street and street[0] is not None:
            row["street T+0"] = round(street[0] * 100, 4)
            row["street T+0 err_bp"] = round((street[0] * 100 - b["way"]) * 100, 2)
            row["frequency"] = street[1]
        results.append(row)
    cols = ["isin", "coupon", "wap", "bse_way", "frequency"]
    for rule in list(RULES) + [CLEAN_AS_DIRTY, "street T+0"]:
        cols += [rule, rule + " err_bp"]
    with open(out_path, "w", newline="", encoding="utf-8") as out:
        w = csv.DictWriter(out, fieldnames=cols)
        w.writeheader()
        w.writerows(results)
    print(f"bonds in inputs {len(bonds)}, compared {len(results)}, excluded {len(excluded)}")
    for isin, why in excluded:
        print(f"  excluded {isin}: {why}")
    core = [r for r in results if min(abs(r[k + " err_bp"]) for k in RULES) <= 5]
    for title, rows in (("All compared bonds", results),
                        ("Core: bonds within 5 bp of BSE under at least one settlement rule", core)):
        print(f"\n{title}\n")
        print("| Method | n | Mean abs error (bp) | Median abs error (bp) | Within 1 bp | Within 5 bp |")
        print("|---|---|---|---|---|---|")
        for rule in list(RULES) + [CLEAN_AS_DIRTY, "street T+0"]:
            errs = [abs(r[rule + " err_bp"]) for r in rows if rule + " err_bp" in r]
            if errs:
                print(f"| XIRR, {rule} | {len(errs)} | {statistics.mean(errs):.2f} | {statistics.median(errs):.2f} | "
                      f"{sum(e <= 1 for e in errs) / len(errs):.0%} | {sum(e <= 5 for e in errs) / len(errs):.0%} |"
                      .replace("XIRR, street T+0", "Street yield, T+0"))
    print("\nPairwise on the core (bonds where the first rule is closer : the second is closer)")
    names = list(RULES)
    for i, a in enumerate(names):
        for b in names[i + 1:]:
            wa = sum(abs(r[a + " err_bp"]) < abs(r[b + " err_bp"]) for r in core)
            wb = sum(abs(r[a + " err_bp"]) > abs(r[b + " err_bp"]) for r in core)
            print(f"  {a} vs {b}: {wa} : {wb}")
    diffs = sorted(abs(r["T+0"] - r["next weekday"]) * 100 for r in results)
    print(f"\nT+0 against next weekday, |difference| in bp: median {statistics.median(diffs):.2f}, max {diffs[-1]:.2f}")
    print("\nOutliers (more than 5 bp from BSE under every settlement rule)")
    for r in results:
        if r not in core:
            print(f"  {r['isin']} coupon {r['coupon']} WAP {r['wap']} BSE {r['bse_way']} "
                  f"XIRR T+0 {r['T+0']} ({r['T+0 err_bp']:+.1f} bp)")


if __name__ == "__main__":
    if len(sys.argv) >= 5 and sys.argv[1] == "extract":
        extract(sys.argv[2], sys.argv[3], sys.argv[4:])
    elif len(sys.argv) == 4 and sys.argv[1] == "calibrate":
        calibrate(sys.argv[2], sys.argv[3])
    else:
        sys.exit(__doc__)
