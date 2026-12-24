#!/usr/bin/env python3
"""Generates golden.json and real-bonds.json for the bond-yield tests (LLD section 24.11).

Run by hand, offline, from this directory:

    python3 -I generate_golden.py golden.json

It writes the `ln` and `exp` references of U-YLD-01 (Python's `decimal` at 40
significant digits, correctly rounded, which is more than the 25 digits `DecimalMath`
returns), the street-yield fixtures of U-YLD-05 (D-1c) and the XIRR fixtures of U-YLD-04
(D-1d: QuantLib `CashFlows.yieldRate` and `pyxirr.xirr`), all to golden.json. Beside it
it writes real-bonds.json (U-YLD-06): the NSDL schedules and prices of the bonds in
calibration/icdm-01102026-inputs.csv, each with the reason or the XIRR and street-yield
oracles. Inputs are exact decimal strings, results are decimal strings. The street and
XIRR fixtures need QuantLib-Python and pyxirr (`pip install -r requirements.txt`, versions
pinned); the `ln`/`exp` part needs the standard library only. The input lists are fixed
and the one random list uses a fixed seed, so a rerun gives the same files.
"""
import csv
import json
import os
import random
import sys
from datetime import date, timedelta
from decimal import ROUND_HALF_EVEN, Decimal, getcontext, localcontext

getcontext().prec = 40
SEED = 20261221


def ln_inputs():
    """Values the solver takes the logarithm of: 1 + r over the bracket -99%..+1,000%."""
    fixed = ["0.01", "0.05", "0.5", "0.75", "0.95", "0.999999", "0.999999999999",
             "1", "1.000000000001", "1.000001", "1.05", "1.5", "2", "3", "7.5", "11",
             "1E-6", "1E+6", "1E-30", "1E+30"]
    rng = random.Random(SEED)
    randoms = [str(Decimal(rng.randrange(1, 1100001)) / Decimal(100000)) for _ in range(200)]
    return fixed + randoms


def exp_inputs():
    """Exponents `-ln(1+r)/365` takes, times the days of a gap, and beyond."""
    fixed = ["0", "1E-30", "-1E-30", "1E-12", "-1E-12", "0.01", "-0.01", "0.5", "-0.5",
             "0.693147180559945309417232121458", "-0.693147180559945309417232121458",
             "1", "-1", "2.302585092994045684017991454684", "-2.302585092994045684017991454684",
             "10", "-10", "50", "-50", "100", "-100", "300", "-300", "700", "-700",
             "1000", "-1000", "999.999999999999", "-999.999999999999",
             "0.012617", "-0.006569"]
    rng = random.Random(SEED + 1)
    randoms = [str(Decimal(rng.randrange(-800000, 800001)) / Decimal(10000)) for _ in range(200)]
    return fixed + randoms


# ---------------------------------------------------------------------------------------
# Street yield (LLD sections 24.5 and 24.11)
# ---------------------------------------------------------------------------------------

REGULAR = {12: (25, 35), 4: (85, 97), 2: (175, 190), 1: (355, 375)}


def d(text):
    return date.fromisoformat(text)


def add_months(x, n):
    """x plus n months, the day clipped to the end of the month (QuantLib's Period addition)."""
    index = x.year * 12 + (x.month - 1) + n
    year, month = divmod(index, 12)
    month += 1
    for day in (x.day, 30, 29, 28):
        try:
            return date(year, month, min(x.day, day))
        except ValueError:
            continue
    raise ValueError(x)


def series(first, count, step):
    """`count` dates, `step` months apart, counted from `first` (day clipped, not drifting)."""
    return [add_months(first, step * i) for i in range(count)]


def isma_periods(x, end, step):
    """B(x, d) of section 24.5, written independently of the Java: whole notional periods back
    from `end` while they stay after `x`, plus the share of the period containing `x`."""
    k = 0
    while add_months(end, -step * (k + 1)) > x:
        k += 1
    hi, lo = add_months(end, -step * k), add_months(end, -step * (k + 1))
    return k + Decimal((hi - x).days) / Decimal((hi - lo).days)


def hand_periods(fx, m):
    """The periods t_i of section 24.5 in Python `decimal`."""
    s = d(fx["settlement"])
    dates = [d(c[0]) for c in fx["cashFlows"]]
    step = 12 // m
    if fx["cumulative"] or fx["compounding"] == "YEARLY" and not fx["couponDates"]:
        return [isma_periods(s, x, 12) for x in dates]
    coupons = [d(c) for c in fx["couponDates"]]
    lo_w, hi_w = REGULAR[m]
    regular = lambda a, b: lo_w <= (b - a).days <= hi_w
    before = [c for c in coupons if c <= s]
    start = before[-1] if before else (d(fx["allotment"]) if fx["allotment"] else None)
    after = [c for c in coupons if c > s]
    if not after:
        return [isma_periods(s, x, step) for x in dates]
    at = {}
    for i, c in enumerate(after):
        if i == 0:
            if start and regular(start, c):
                at[c] = Decimal((c - s).days) / Decimal((c - start).days)
            else:
                at[c] = isma_periods(s, c, step)
        else:
            prev = after[i - 1]
            at[c] = at[prev] + (1 if regular(prev, c) else isma_periods(prev, c, step))
    out = []
    for x in dates:
        if x in at:
            out.append(at[x])
            continue
        prior = [c for c in after if c < x]
        later = [c for c in after if c > x]
        if prior and later:
            out.append(at[prior[-1]] + Decimal((x - prior[-1]).days) / Decimal((later[0] - prior[-1]).days))
        elif prior:
            out.append(at[prior[-1]] + isma_periods(prior[-1], x, step))
        elif start:
            out.append(at[after[0]] - Decimal((after[0] - x).days) / Decimal((after[0] - start).days))
        else:
            out.append(at[after[0]] - isma_periods(x, after[0], step))
    return out


def solve_decimal(amounts, periods, m, dirty):
    """Root of sum CF (1+y/m)^-t = D by bisection in `decimal` at 40 digits (the sum falls)."""
    lo, hi = Decimal("-0.9"), Decimal(10)
    for _ in range(300):
        mid = (lo + hi) / 2
        value = sum(a * (1 + mid / m) ** (-t) for a, t in zip(amounts, periods))
        if value > dirty:
            lo = mid
        else:
            hi = mid
    return (lo + hi) / 2


def quantlib_street(fx, m):
    """QuantLib CashFlows.yieldRate with ActualActual(ISMA, schedule), as section 24.11 builds it."""
    import QuantLib as ql

    def qd(x):
        return ql.Date(x.day, x.month, x.year)

    s = d(fx["settlement"])
    ql.Settings.instance().evaluationDate = qd(s)
    leg = [ql.SimpleCashFlow(float(c[1]), qd(d(c[0]))) for c in fx["cashFlows"]]
    freq = {12: ql.Monthly, 4: ql.Quarterly, 2: ql.Semiannual, 1: ql.Annual}[m]
    if fx["cumulative"] or not fx["couponDates"]:
        final = d(fx["cashFlows"][-1][0])
        k = 0
        while add_months(final, -12 * (k + 1)) > s:
            k += 1
        start = add_months(final, -12 * (k + 1))
        schedule = ql.Schedule(qd(start), qd(final), ql.Period(ql.Annual), ql.NullCalendar(),
                               ql.Unadjusted, ql.Unadjusted, ql.DateGeneration.Backward, False)
    else:
        coupons = [d(c) for c in fx["couponDates"]]
        before = [c for c in coupons if c <= s]
        start = before[-1] if before else d(fx["allotment"])
        points = [start] + [c for c in coupons if c > start]
        lo_w, hi_w = REGULAR[m]
        regular = [lo_w <= (b - a).days <= hi_w for a, b in zip(points, points[1:])]
        schedule = ql.Schedule([qd(p) for p in points], ql.NullCalendar(), ql.Unadjusted,
                               ql.Unadjusted, ql.Period(freq), ql.DateGeneration.Backward, False,
                               regular)
    counter = ql.ActualActual(ql.ActualActual.ISMA, schedule)
    rate = ql.CashFlows.yieldRate(leg, float(fx["dirty"]), counter, ql.Compounded, freq, False,
                                  qd(s), qd(s), 1e-12, 10000, 0.05)
    return repr(rate)


def fixture(name, kind, settlement, cash_flows, dirty, coupons=(), allotment=None,
            redemption=None, cumulative=False, compounding=None, note=None, quantlib=True, differs=False):
    """One street-yield case; `coupons` are all resolved coupon dates, kept or ex-interest."""
    fx = {"name": name, "kind": kind, "settlement": settlement, "allotment": allotment,
          "redemption": redemption or cash_flows[-1][0], "dirty": dirty,
          "cashFlows": [[c[0], c[1]] for c in cash_flows], "couponDates": list(coupons),
          "cumulative": cumulative, "compounding": compounding, "note": note, "differs": differs}
    if compounding is None:
        fx.update({"periods": None, "hand": None, "quantlib": None})
        return fx
    m = {"MONTHLY": 12, "QUARTERLY": 4, "HALF_YEARLY": 2, "YEARLY": 1}[compounding]
    periods = hand_periods(fx, m)
    amounts = [Decimal(c[1]) for c in fx["cashFlows"]]
    fx["periods"] = [str(t) for t in periods]
    fx["hand"] = str(solve_decimal(amounts, periods, m, Decimal(dirty)))
    fx["quantlib"] = quantlib_street(fx, m) if quantlib else None
    return fx


def coupon_bond(first, count, step, coupon, redemption_extra="100.00"):
    """Dates and amounts of a bullet bond: `count` coupons, the last with the redemption."""
    dates = series(first, count, step)
    flows = [[x.isoformat(), coupon] for x in dates]
    last = Decimal(coupon) + Decimal(redemption_extra)
    flows[-1][1] = str(last)
    return dates, flows


def street_fixtures():
    """The U-YLD-05 cases. `differs` marks a case where LLD 24.11 says the two methods differ: only `hand` applies."""
    out = []
    dates, flows = coupon_bond(d("2026-11-15"), 12, 1, "0.75")
    out.append(fixture("monthly regular", "regular", "2026-10-02", flows, "99.40",
                       [x.isoformat() for x in series(d("2026-10-15"), 13, 1)], "2026-04-15",
                       compounding="MONTHLY"))
    dates, flows = coupon_bond(d("2026-12-31"), 8, 3, "2.25")
    out.append(fixture("quarterly month-end", "regular", "2026-10-02", flows, "97.85",
                       ["2026-09-30"] + [x[0] for x in flows], "2026-03-31",
                       compounding="QUARTERLY", note="Dates clip to the end of the month"))
    dates, flows = coupon_bond(d("2027-01-10"), 6, 6, "4.50")
    out.append(fixture("half-yearly mid-period", "regular", "2026-10-02", flows, "98.10",
                       [x.isoformat() for x in series(d("2026-07-10"), 7, 6)], "2026-01-10",
                       compounding="HALF_YEARLY"))
    dates, flows = coupon_bond(d("2027-03-20"), 4, 12, "9.00")
    out.append(fixture("yearly", "regular", "2026-10-02", flows, "104.30",
                       [x.isoformat() for x in series(d("2026-03-20"), 5, 12)], "2025-03-20",
                       compounding="YEARLY"))
    dates, flows = coupon_bond(d("2027-03-15"), 6, 6, "5.00")
    out.append(fixture("half-yearly ex-interest", "regular", "2026-10-02", flows[1:], "101.20",
                       [x.isoformat() for x in series(d("2026-03-15"), 8, 6)], "2025-09-15",
                       compounding="HALF_YEARLY",
                       note="The coupon due 15 Mar 2027 is the seller's; periods count from 15 Mar 2026"))
    # long first coupon: allotment 5 Jan 2026, first coupon 15 Dec 2026 (344 days), then half-yearly
    dates = [d("2026-12-15")] + series(d("2027-06-15"), 4, 6)
    flows = [[x.isoformat(), "5.00"] for x in dates]
    flows[0][1] = "9.50"
    flows[-1][1] = "105.00"
    out.append(fixture("long first coupon", "long-first", "2026-10-02", flows, "99.10",
                       [x.isoformat() for x in dates], "2026-01-05", compounding="HALF_YEARLY",
                       note="Allotment off the cycle, so t(Q) = B(S, Q)", quantlib=True))
    # short final stub: half-yearly, final coupon 3 months after the previous one
    dates = series(d("2027-01-31"), 4, 6) + [d("2028-10-31")]
    flows = [[x.isoformat(), "5.00"] for x in dates]
    flows[-1][1] = "102.50"
    out.append(fixture("short final stub", "short-stub", "2026-10-02", flows, "98.75",
                       [x.isoformat() for x in [d("2026-07-31")] + dates], "2026-01-31",
                       compounding="HALF_YEARLY", note="Final period of 3 months",
                       quantlib=True))
    # zero-coupon: one payment on the anniversary of nothing special
    out.append(fixture("zero-coupon three years", "zero-coupon", "2026-10-02",
                       [["2029-08-20", "100.00"]], "72.40", compounding="YEARLY", cumulative=True))
    out.append(fixture("paid at maturity", "at-maturity", "2026-10-02", [["2028-03-31", "142.50"]],
                       "101.00", [ "2028-03-31"], "2025-03-31", compounding="YEARLY",
                       cumulative=True))
    out.append(fixture("zero-coupon with a partial redemption off the anniversaries", "zero-coupon",
                       "2026-10-02", [["2027-09-10", "30.00"], ["2029-08-20", "80.00"]], "85.00",
                       compounding="YEARLY", cumulative=True, differs=True,
                       note="QuantLib measures the first payment inside the backward annual schedule of the final date; section 24.5 by anniversaries of the payment itself, so only the hand value applies"))
    # amortising with a partial redemption off the cycle and one before the first coupon
    coupons = [x.isoformat() for x in series(d("2026-07-15"), 6, 6)]
    flows = [["2026-12-01", "20.00"], ["2027-01-15", "4.00"], ["2027-07-15", "3.50"],
             ["2028-01-15", "3.00"], ["2028-07-15", "52.00"], ["2029-01-15", "26.60"]]
    out.append(fixture("partial redemption off the cycle", "partial-off-cycle", "2026-10-02", flows,
                       "100.50", coupons, "2026-01-15", compounding="HALF_YEARLY",
                       redemption="2029-01-15",
                       note="A partial redemption on 1 Dec 2026 falls before the first coupon after settlement",
                       quantlib=True))
    flows = [["2027-01-15", "4.00"], ["2027-07-15", "3.50"], ["2027-09-01", "30.00"],
             ["2028-01-15", "3.00"], ["2028-07-15", "52.00"], ["2029-01-15", "26.60"]]
    out.append(fixture("partial redemption inside a period", "partial-off-cycle", "2026-10-02", flows,
                       "100.50", coupons, "2026-01-15", compounding="HALF_YEARLY",
                       redemption="2029-01-15", quantlib=True,
                       note="A partial redemption on 1 Sep 2027 inside the period 15 Jul 2027 to 15 Jan 2028"))
    # NSDL drift: dates a day or two off the cycle inside a long first period
    dates = [d("2026-12-17")] + series(d("2027-06-15"), 3, 6)
    flows = [[x.isoformat(), "5.00"] for x in dates]
    flows[-1][1] = "105.00"
    out.append(fixture("first coupon two days off the cycle", "drift", "2026-10-02", flows, "99.00",
                       [x.isoformat() for x in dates], "2026-06-17", compounding="HALF_YEARLY",
                       quantlib=True, note="The first coupon date is two days off the 6-month cycle; the gaps after it are regular"))
    dates, flows = coupon_bond(d("2027-01-01"), 8, 3, "1.00", "100.00")
    out.append(fixture("deep discount quarterly", "regular", "2026-10-02", flows, "55.00",
                       [x.isoformat() for x in series(d("2026-10-01"), 9, 3)], "2025-10-01",
                       compounding="QUARTERLY"))
    out.append(fixture("irregular schedule", "other", "2026-10-02",
                       [["2026-12-01", "2.00"], ["2027-01-20", "2.00"], ["2027-09-05", "102.00"]],
                       "99.00", ["2026-12-01", "2027-01-20", "2027-09-05"], "2026-06-01",
                       compounding=None, note="Gaps 50 and 228 days fit no frequency"))
    return out


# ---------------------------------------------------------------------------------------
# XIRR (LLD sections 24.5 and 24.11), oracles QuantLib and pyxirr
# ---------------------------------------------------------------------------------------

def xirr_oracles(settlement, cash_flows, dirty):
    """XIRR by QuantLib CashFlows.yieldRate (Actual365Fixed, Compounded, Annual, npv date S) and
    by pyxirr.xirr (-D on S first); each is the repr of a float, or None when it finds no root."""
    import QuantLib as ql
    import pyxirr

    def qd(x):
        return ql.Date(x.day, x.month, x.year)

    s = d(settlement)
    ql.Settings.instance().evaluationDate = qd(s)
    leg = [ql.SimpleCashFlow(float(c[1]), qd(d(c[0]))) for c in cash_flows]
    try:
        quantlib = repr(ql.CashFlows.yieldRate(leg, float(dirty), ql.Actual365Fixed(),
                                               ql.Compounded, ql.Annual, False, qd(s), qd(s),
                                               1e-12, 10000, 0.05))
    except RuntimeError:
        quantlib = None
    found = pyxirr.xirr([s] + [d(c[0]) for c in cash_flows],
                        [-float(dirty)] + [float(c[1]) for c in cash_flows])
    return quantlib, None if found is None else repr(found)


def xirr_case(name, kind, settlement, cash_flows, dirty):
    quantlib, pyxirr_rate = xirr_oracles(settlement, cash_flows, dirty)
    return {"name": name, "kind": kind, "settlement": settlement, "dirty": dirty,
            "cashFlows": [[c[0], c[1]] for c in cash_flows], "quantlib": quantlib,
            "pyxirr": pyxirr_rate}


def xirr_fixtures(street):
    """Every street case's cash flows and dirty price, and the cases only the XIRR class adds."""
    out = [xirr_case(fx["name"], fx["kind"], fx["settlement"], fx["cashFlows"], fx["dirty"])
           for fx in street]
    dates, flows = coupon_bond(d("2027-02-15"), 6, 6, "5.00")
    flows[1][1] = "30.00"
    flows[3][1] = "35.00"
    flows[5][1] = "60.00"
    out.append(xirr_case("partial redemptions on the coupon dates", "partial-on-cycle",
                         "2026-10-02", flows, "99.50"))
    out.append(xirr_case("zero-coupon at a premium", "zero-coupon", "2026-10-02",
                         [["2028-03-15", "100.00"]], "104.00"))
    out.append(xirr_case("zero-coupon at a discount", "zero-coupon", "2026-10-02",
                         [["2031-10-02", "100.00"]], "68.00"))
    out.append(xirr_case("deep discount at 0.59 times face", "deep-discount", "2026-10-02",
                         [["2029-09-30", "100.00"]], "59.00"))
    out.append(xirr_case("premium at 3.5 times face", "premium", "2026-10-02",
                         [["2028-09-30", "400.00"]], "350.00"))
    out.append(xirr_case("short first period", "short-first", "2026-10-02",
                         [["2026-11-15", "2.50"], ["2027-05-15", "5.00"], ["2027-11-15", "105.00"]],
                         "100.20"))
    out.append(xirr_case("a payment the day after settlement", "next-day", "2026-10-02",
                         [["2026-10-03", "100.01"]], "100.00"))
    return out


# ---------------------------------------------------------------------------------------
# Real bonds (U-YLD-06): the NSDL schedules of calibration/icdm-01102026-inputs.csv
# ---------------------------------------------------------------------------------------

REAL_TRADE_DATE = date(2026, 10, 1)
REAL_SETTLEMENT = date(2026, 10, 2)
FREQUENCY_NAMES = {12: "MONTHLY", 4: "QUARTERLY", 2: "HALF_YEARLY", 1: "YEARLY"}
PAISE = Decimal("0.01")


def iso(x):
    return None if x is None else x.isoformat()


def real_bonds(here):
    """Reads the calibration inputs: one dict per bond, flows as (event, record, due, amount)."""
    sys.path.insert(0, os.path.join(here, "calibration"))
    import calibrate_icdm as cal
    cal.RULES = {"S": REAL_SETTLEMENT}
    bonds = {}
    with open(os.path.join(here, "calibration", "icdm-01102026-inputs.csv"), encoding="utf-8") as f:
        for r in csv.DictReader(f):
            b = bonds.setdefault(r["isin"], {"isin": r["isin"], "face": Decimal(r["face_value"]),
                                             "wap": Decimal(r["wap"]),
                                             "allotment": cal.ddmmyyyy(r["allotment_date"]),
                                             "redemption": cal.ddmmyyyy(r["redemption_date"]),
                                             "flows": []})
            if r["due_date"] and r["event"]:
                b["flows"].append((r["event"], cal.ddmmyyyy(r["record_date"]),
                                   cal.ddmmyyyy(r["due_date"]),
                                   Decimal(r["amount"]) if r["amount"] else None))
    return cal, [bonds[k] for k in sorted(bonds)]


def street_compounding(coupons, cumulative):
    """The frequency by the median gap of the coupon dates (the calibration's rule)."""
    if cumulative:
        return 1
    gaps = sorted((y - x).days for x, y in zip(coupons, coupons[1:]))
    if not gaps:
        return None
    g = gaps[len(gaps) // 2]
    return 12 if 25 <= g <= 35 else 4 if 85 <= g <= 97 else 2 if 175 <= g <= 190 \
        else 1 if 355 <= g <= 375 else None


def cumulative_at(cal, resolved, coupons, kept, s):
    """The cumulative rule (LLD 24.3 step 3, decision 0029): every coupon date after S is the due
    date of the final redemption (step 2a: the latest full redemption, otherwise the latest
    partial one, calculation version 3), there is one, and the final period is not a regular one
    (no earlier coupon date, one more than 375 days before, or a final interest above 0.50 a year
    of the kept redemptions over the final period). A bond with no coupon date at all is
    zero-coupon and also compounds yearly."""
    if not coupons:
        return True
    last_full, _ = cal.final_redemption(resolved)
    if last_full is None:
        return False
    after = [c for c in coupons if c > s]
    if not after or any(c != last_full for c in after):
        return False
    earlier = [c for c in coupons if c < last_full]
    if not earlier:
        return True
    p = earlier[-1]
    days = (last_full - p).days
    if days > 375:
        return True
    interest = [x[3] for x in resolved if x[0] == "Interest" and x[2] == last_full]
    redeemed = [x[3] for x in kept if x[0] in cal.PRINCIPAL and p < x[2] <= last_full]
    if not interest or any(a is None for a in interest) or any(a is None for a in redeemed) or sum(redeemed) <= 0:
        return False
    return sum(interest) * 365 / (sum(redeemed) * days) > Decimal("0.50")


TOLERANCE_PER_PARTIAL = Decimal("0.01")
SCALE_DIGITS = 25


def scale_amount(amount, k):
    """LLD 24.3 step 5.0: exact for a whole number of paise divisible by k, otherwise the quotient
    at 25 significant digits, half-even; a missing amount stays missing."""
    if amount is None:
        return None
    paise = amount.scaleb(2)
    if paise == paise.to_integral_value() and paise % k == 0:
        return (paise / k).scaleb(-2)
    with localcontext() as ctx:
        ctx.prec, ctx.rounding = SCALE_DIGITS, ROUND_HALF_EVEN
        return amount / k


def ex_interest_redemption(cal, resolved, s):
    """Whether any principal is repaid or ex-interest at S: a resolved redemption due on or
    before S, or with a record date on or before S (review R1, R7 and R8 of D-1b)."""
    return any(x[0] in cal.PRINCIPAL and (x[2] <= s or (x[1] and x[1] <= s)) for x in resolved)


def issue_level_factor(cal, kept, face, rate, coupons, cumulative):
    """LLD 24.3 step 5.0: the whole factor k when the kept payments are proven issue-level, else
    None. A kept full redemption, every kept redemption amount known, face above 0, a coupon bond
    not cumulative at S with a regular frequency m and a coupon rate c above 0, R a whole multiple
    k above 5 of face, every redemption a whole number of paise divisible by k, and the first
    kept interest with an amount above 0, i, within |i x m - k x face x c| <= 0.05 x k x face x c.
    No test divides."""
    m = street_compounding(coupons, False) if coupons else None
    redemptions = [x for x in kept if x[0] in cal.PRINCIPAL]
    if (cumulative or not m or face is None or face <= 0 or rate is None or rate <= 0
            or not any(x[0] in cal.FULL for x in kept) or any(x[3] is None for x in redemptions)):
        return None
    interest = [x[3] for x in kept if x[0] == "Interest" and x[3] is not None and x[3] > 0]
    total = sum((x[3] for x in redemptions), Decimal(0))
    if not interest or total % face != 0:
        return None
    k = total // face
    if k <= 5:
        return None
    for x in redemptions:
        paise = x[3].scaleb(2)
        if paise != paise.to_integral_value() or paise % k != 0:
            return None
    expected = k * face * rate
    if abs(interest[0] * m - expected) > Decimal("0.05") * expected:
        return None
    return k


def partial_confirmed(cal, final, step_one_final, kept, face):
    """LLD 24.3 step 5.3, conditions (a) to (d): the running total of the kept partial
    redemptions, by due date, first reaches face - t on the final date and is there at most
    face + t, t = 0.01 per kept partial, every amount known, no kept full redemption, and the
    step 1 final redemption equal to the resolved one."""
    if final[1] != "PARTIAL" or final != step_one_final or face is None or face <= 0:
        return False
    if any(x[0] in cal.FULL for x in kept):
        return False
    partials = [x for x in kept if x[0] == "Partial Redemption"]
    if any(x[3] is None for x in partials):
        return False
    t = TOLERANCE_PER_PARTIAL * len(partials)
    totals = {}
    for x in partials:
        totals[x[2]] = totals.get(x[2], Decimal(0)) + x[3]
    running = Decimal(0)
    for due in sorted(totals):
        running += totals[due]
        if running >= face - t:
            return due == final[0] and running <= face + t
    return False


def version3(cal, b, s):
    """LLD 24.3 in calculation version 3 (decision 0031), in exact decimals: resolution with the
    final-redemption exemption, the step 2a final redemption, the issue-level scaling of step
    5.0, the reasons of step 5 in order with the promotion of step 5.3 and the low total of step
    5.5. Returns (reason, resolved, coupons, kept, cumulative, k, promoted)."""
    face, rate = b["face"], b.get("couponRate")
    latest = {}
    for e, rec, due, amt in b["flows"]:
        latest[(e, due)] = (e, rec, due, amt)
    step_one = list(latest.values())
    if not step_one:
        return "NO_CASH_FLOWS", [], [], [], False, None, False
    resolved, tie = cal.resolve(step_one)
    due_after = [x for x in resolved if x[2] > s]
    kept = [x for x in due_after if not (x[1] and x[1] <= s)]
    redemption = b["redemption"]
    refused = lambda reason: (reason, resolved, [], kept, False, None, False)
    if (redemption and redemption <= s) or (due_after and not kept):
        return refused("MATURED")
    coupons = sorted({x[2] for x in resolved if x[0] == "Interest" and (x[3] is None or x[3] > 0)})
    cumulative = cumulative_at(cal, resolved, coupons, kept, s)
    k = None if ex_interest_redemption(cal, resolved, s) else issue_level_factor(
        cal, kept, face, rate, coupons, cumulative)
    if k is not None:
        resolved = [(e, rec, due, scale_amount(amt, k)) for e, rec, due, amt in resolved]
        kept = [x for x in resolved if x[2] > s and not (x[1] and x[1] <= s)]
    if tie or not due_after:
        return refused("INCONSISTENT_SCHEDULE")
    fulls = [x for x in kept if x[0] in cal.FULL]
    final = cal.final_redemption(resolved)
    promoted = not fulls and partial_confirmed(cal, final, cal.final_redemption(step_one), kept, face)
    if not fulls and not promoted:
        return refused("INCONSISTENT_SCHEDULE")
    last = fulls[-1][2] if fulls else final[0]
    if any(x[2] > last for x in kept) or (redemption and abs((last - redemption).days) >= 15):
        return refused("INCONSISTENT_SCHEDULE")
    nexts = [c for c in coupons if any(x[2] == c for x in kept)]
    if nexts and not cumulative:
        earlier = [c for c in coupons if c < nexts[0]]
        start = earlier[-1] if earlier else b["allotment"]
        if start is None or start >= nexts[0]:
            return refused("INCONSISTENT_SCHEDULE")
    if any(x[3] is None for x in kept):
        return refused("MISSING_FUTURE_AMOUNTS")
    if any(x[3] < 0 for x in kept):
        return refused("INCONSISTENT_SCHEDULE")
    total = sum((x[3] for x in kept if x[0] in cal.PRINCIPAL), Decimal(0))
    if face is not None and face > 0 and total < face / 2:
        # an ex-interest redemption: published, not missing; refused as in version 2 (review R4)
        return refused("INCONSISTENT_SCHEDULE" if ex_interest_redemption(cal, resolved, s)
                       else "MISSING_FUTURE_AMOUNTS")
    if face is not None and face > 0 and total > 5 * face:
        return refused("INCONSISTENT_SCHEDULE")
    if len(fulls) > 1 and (face is None or face <= 0 or total > Decimal("1.25") * face
                           or any(x[3] >= face for x in fulls[:-1])):
        return refused("INCONSISTENT_SCHEDULE")
    return None, resolved, coupons, kept, cumulative, k, promoted


def real_fixture(cal, b, trade=REAL_TRADE_DATE, s=REAL_SETTLEMENT):
    """One real bond: the inputs as stored, and the reason or the oracles of every figure on the
    bond's price basis (LLD 24.4): CLEAN solves on close + A, DIRTY and ACCRETED on the close."""
    basis = b.get("basis", "CLEAN")
    close = b["close"] if "close" in b else (b["wap"] / 100 * b["face"]).quantize(PAISE, ROUND_HALF_EVEN)
    out = {"isin": b["isin"], "tradeDate": iso(trade), "closePrice": str(close),
           "faceValue": str(b["face"]), "allotment": iso(b["allotment"]),
           "redemption": iso(b["redemption"]),
           "cashFlows": [[e, iso(r), iso(due), None if a is None else str(a)]
                         for e, r, due, a in b["flows"]], "basis": basis}
    if "couponRate" in b:
        rate = b["couponRate"]
        out["couponRate"] = None if rate is None else str(rate)
    reason, resolved, coupons, kept, cumulative, k, promoted = version3(cal, b, s)
    if reason:
        out["reason"] = reason
        return out
    out["reason"] = None
    if k is not None or promoted:
        out["scaledBy" if k is not None else "partialAsFinal"] = str(k) if k is not None else True
    accrued = Decimal(0)
    nexts = [c for c in coupons if any(x[2] == c for x in kept)]
    if nexts and not cumulative:
        earlier = [c for c in coupons if c < nexts[0]]
        start = earlier[-1] if earlier else b["allotment"]
        coupon = sum(x[3] for x in kept if x[2] == nexts[0] and x[0] == "Interest")
        accrued = (coupon * (s - start).days / Decimal((nexts[0] - start).days)).quantize(
            PAISE, ROUND_HALF_EVEN)
    flows = {}
    for _, _, due, amt in kept:
        flows[due] = flows.get(due, Decimal(0)) + amt
    cash_flows = [[iso(due), str(amt)] for due, amt in sorted(flows.items())]
    dirty = close + accrued if basis == "CLEAN" else close
    clean = dirty - accrued
    quantlib, pyxirr_rate = xirr_oracles(iso(s), cash_flows, str(dirty))
    out.update({"accrued": str(accrued), "dirty": str(dirty), "xirrQuantlib": quantlib,
                "xirrPyxirr": pyxirr_rate})
    if basis != "CLEAN":
        out["clean"] = None if clean < 0 else str(clean)
    m = street_compounding(coupons, cumulative)
    out["street"] = None
    if m:
        args = (b["isin"], "real", iso(s), cash_flows, str(dirty), [iso(c) for c in coupons],
                iso(b["allotment"]), iso(b["redemption"]), cumulative, FREQUENCY_NAMES[m])
        try:
            fx = fixture(*args)
        except RuntimeError:  # a payment after the last coupon date is outside QuantLib's schedule
            fx = fixture(*args, quantlib=False)
        gap = None if fx["quantlib"] is None else abs(Decimal(fx["quantlib"]) - Decimal(fx["hand"]))
        out["street"] = {"compounding": fx["compounding"], "hand": fx["hand"],
                         "quantlib": fx["quantlib"], "differs": gap is not None and gap > Decimal("1E-6")}
    return out


# The bonds of the yield-price-basis requirement (AC-4, AC-5), traded on 2026-12-17. INE027E07AL1's
# schedule is NSDL's complete one. INE039A09OG1's future payments are NSDL's, as the service's public
# details route served them on 2026-12-23; its past interest entry is reconstructed, see README.md.
BASIS_TRADE_DATE = date(2026, 12, 17)
BASIS_SETTLEMENT = date(2026, 12, 18)


def basis_bonds():
    ifci = [("Interest", None, date(2013, 2, 15), Decimal("458.00")),
            ("Interest", None, date(2027, 2, 15), Decimal("13618.00")),
            ("Full Redemption", None, date(2027, 2, 15), Decimal("5000.00"))]
    # INE027E07AL1: NSDL's full schedule as stored by R-DATA-1 (2026-12-22), record dates included
    ireda = [("Interest", date(y, 3, 31), date(y, 4, 15), Decimal("90.5")) for y in range(2020, 2028)]
    ireda[3] = ("Interest", date(2023, 4, 2), date(2023, 4, 17), Decimal("90.5"))
    ireda.append(("Full Redemption", date(2027, 3, 31), date(2027, 4, 15), Decimal("1000.0")))
    return [
        # cumulative: 15 years of interest in the 2027 payment, one stale past interest entry
        {"isin": "INE039A09OG1", "face": Decimal("5000.00"), "close": Decimal("18199.00"),
         "allotment": date(2012, 2, 15), "redemption": date(2027, 2, 15), "flows": ifci,
         "basis": "ACCRETED"},
        # 9.05% annual; the close holds about 8 months of accrued interest
        {"isin": "INE027E07AL1", "face": Decimal("1000.00"), "close": Decimal("1060.50"),
         "allotment": date(2019, 4, 15), "redemption": date(2027, 4, 15), "flows": ireda,
         "basis": "DIRTY"},
    ]


def basis_cases():
    """Synthetic calculator cases of calculation version 2 (U-YLD-17, U-YLD-19), in the schema of
    real-bonds.json, all traded on 2026-12-17 (settlement 2026-12-18)."""
    half = [("Interest", None, date(y, m, 1), Decimal("40.00")) for y in range(2024, 2029)
            for m in (3, 9)]
    half.append(("Full Redemption", None, date(2028, 9, 1), Decimal("1000.00")))
    annual = [("Interest", None, date(y, 3, 1), Decimal("85.00")) for y in range(2023, 2028)]
    annual.append(("Full Redemption", None, date(2027, 3, 1), Decimal("1000.00")))
    stale = [("Interest", None, date(2019, 6, 30), Decimal("90.00")),
             ("Interest", None, date(2027, 6, 30), Decimal("1100.00")),
             ("Full Redemption", None, date(2027, 6, 30), Decimal("1000.00"))]
    large = [("Interest", None, date(2026, 6, 30), Decimal("50.00")),
             ("Interest", None, date(2027, 6, 30), Decimal("600.00")),
             ("Full Redemption", None, date(2027, 6, 30), Decimal("1000.00"))]
    def case(name, flows, close, basis, allotment):
        return {"isin": name, "face": Decimal("1000.00"), "close": Decimal(close),
                "allotment": allotment, "redemption": flows[-1][2], "flows": flows, "basis": basis}
    return [
        case("INE000B00011", half, "1012.40", "CLEAN", date(2023, 9, 1)),
        case("INE000B00029", half, "1012.40", "DIRTY", date(2023, 9, 1)),
        case("INE000B00037", annual, "1004.10", "CLEAN", date(2022, 3, 1)),
        case("INE000B00045", annual, "1004.10", "DIRTY", date(2022, 3, 1)),
        case("INE000B00052", stale, "1890.00", "ACCRETED", date(2019, 6, 30)),
        case("INE000B00060", stale, "1890.00", "CLEAN", date(2019, 6, 30)),
        case("INE000B00078", large, "1540.00", "ACCRETED", date(2025, 6, 30)),
    ]


# Bonds of the decider histories (D-2a3, decider/histories.json), at their latest stored day, on the
# basis PriceBasisDecider gives their whole history (DeciderHistoriesTest). INE229U07186 is already
# a calibration bond (CLEAN, as decided), so it is not repeated.
DECIDER_BASES = {"INE020B07GX4": "DIRTY", "INE549K07EQ2": "CLEAN", "INE733E07JI1": "CLEAN",
                 "INE964R07192": "CLEAN"}


def settlement_of(trade):
    return trade + timedelta(days={4: 3, 5: 2}.get(trade.weekday(), 1))


def decider_bonds(here):
    with open(os.path.join(here, "decider", "histories.json"), encoding="utf-8") as f:
        histories = json.load(f)
    bonds = []
    for isin, basis in sorted(DECIDER_BASES.items()):
        h = histories[isin]
        last = h["days"][-1]
        trade = date.fromisoformat(last[0])
        bonds.append(({"isin": isin, "face": Decimal(last[2]), "close": Decimal(last[1]),
                       "allotment": date.fromisoformat(h["allotment"]),
                       "redemption": date.fromisoformat(h["redemption"]),
                       "flows": [(e, r and date.fromisoformat(r), date.fromisoformat(due),
                                  None if a is None else Decimal(a)) for e, r, due, a, _ in h["cashFlows"]],
                       "basis": basis}, trade, settlement_of(trade)))
    return bonds


def version3_inputs(here):
    """version3/bonds.json (extract_bonds.py, D-1b): the stored coupon rate of every real bond, in
    percent, and the bonds calculation version 3 adds, each on its latest stored BSE day."""
    with open(os.path.join(here, "version3", "bonds.json"), encoding="utf-8") as f:
        return json.load(f)


def with_coupon_rate(rates, b):
    """The bond with `couponRate`, its stored coupon_rate_value / 100, or None without one."""
    rate = rates[b["isin"]]
    return dict(b, couponRate=None if rate is None else Decimal(rate).scaleb(-2))


def version3_bonds(stored):
    """The bonds of U-YLD-06 that calculation version 3 adds (decision 0031), on CLEAN."""
    bonds = []
    for x in stored["bonds"]:
        trade = date.fromisoformat(x["tradeDate"])
        bonds.append(({"isin": x["isin"], "face": Decimal(x["faceValue"]),
                       "close": Decimal(x["closePrice"]),
                       "allotment": x["allotment"] and date.fromisoformat(x["allotment"]),
                       "redemption": x["redemption"] and date.fromisoformat(x["redemption"]),
                       "flows": [(e, r and date.fromisoformat(r), date.fromisoformat(due),
                                  None if a is None else Decimal(a))
                                 for e, r, due, a in x["cashFlows"]],
                       "basis": "CLEAN"}, trade, settlement_of(trade)))
    return bonds


def real_fixtures(here):
    cal, bonds = real_bonds(here)
    stored = version3_inputs(here)
    rates = stored["couponRates"]
    return [real_fixture(cal, with_coupon_rate(rates, b)) for b in bonds] + [
        real_fixture(cal, with_coupon_rate(rates, b), BASIS_TRADE_DATE, BASIS_SETTLEMENT)
        for b in basis_bonds()] + [
        real_fixture(cal, with_coupon_rate(rates, b), trade, s)
        for b, trade, s in decider_bonds(here) + version3_bonds(stored)]


def main(path):
    street = street_fixtures()
    golden = {
        "precision": 40,
        "ln": [{"x": x, "y": str(Decimal(x).ln())} for x in ln_inputs()],
        "exp": [{"x": x, "y": str(Decimal(x).exp())} for x in exp_inputs()],
        "street": street,
        "xirr": xirr_fixtures(street),
    }
    here = os.path.dirname(os.path.abspath(__file__))
    cal, _ = real_bonds(here)
    golden["basis"] = [real_fixture(cal, b, BASIS_TRADE_DATE, BASIS_SETTLEMENT)
                       for b in basis_cases()]
    with open(path, "w") as out:
        json.dump(golden, out, indent=1)
        out.write("\n")
    with open(os.path.join(os.path.dirname(os.path.abspath(path)), "real-bonds.json"), "w") as out:
        json.dump(real_fixtures(here), out, indent=1)
        out.write("\n")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "golden.json")
