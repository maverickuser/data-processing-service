#!/usr/bin/env python3
"""Offline check of BSE's FACE VALUE convention against NSDL partial redemptions (decision 0021).

Not a test. Usage: python3 -I face_value_check.py <raw dir> [<raw dir> ...], where each raw
directory holds run_*/raw/{coupon-details,instrument-details,debt-bhavcopy}/<n>/ files as the
worker fetched them. Prints, for traded bonds whose NSDL schedule shows a partial redemption
before their first trade in the files, the NSDL face value and issue price and the bhavcopy face
values; then the ratio of the redemption total still due (record date after the trade date) to
the bhavcopy face value over every traded bond-day.
"""
import csv, glob, json, os, sys
from datetime import date
roots = sys.argv[1:]
def d(s):
    if not s or s == '-': return None
    a, b, c = s.split('-'); return date(int(c), int(b), int(a))
cf, inst = {}, {}
for r in roots:
    for f in glob.glob(os.path.join(r, '*', 'raw', 'coupon-details', '*', '*_coupon-details.json')):
        cf.setdefault(os.path.basename(f).split('_')[0], f)
    for f in glob.glob(os.path.join(r, '*', 'raw', 'instrument-details', '*', '*_instrument-details.json')):
        inst.setdefault(os.path.basename(f).split('_')[0], f)
bhav = {}
for r in roots:
    for f in glob.glob(os.path.join(r, '*', 'raw', 'debt-bhavcopy', '*', 'BSE_fgroup*.csv')):
        day = os.path.basename(f)[len('BSE_fgroup'):-4]
        td = date(int(day[4:]), int(day[2:4]), int(day[:2]))
        for row in csv.DictReader(open(f, encoding='utf-8', errors='replace')):
            isin = (row.get('ISIN No.') or '').strip()
            if isin:
                bhav.setdefault(isin, []).append((td, row.get('FACE VALUE', '').strip(), row.get('Close Price', '').strip()))
n = 0
for isin, f in sorted(cf.items()):
    if isin not in bhav: continue
    sched = (json.load(open(f)).get('coupensVo') or {}).get('cashFlowScheduleDetails', {}).get('cashFlowSchedule') or []
    partial = [(d(c['dueDate']), c.get('amountPayable'), c.get('newFaceVal')) for c in sched
               if (c.get('cashFlowsEvent') or '').strip() == 'Partial Redemption' and d(c['dueDate'])]
    first_trade = min(t for t, _, _ in bhav[isin])
    past = [p for p in partial if p[0] < first_trade]
    if not past: continue
    fv = None
    if isin in inst:
        i = json.load(open(inst[isin]))['instrumentsVo']['instruments']; fv = (i.get('faceValue'), i.get('issuePrice'))
    faces = sorted({x for _, x, _ in bhav[isin]})
    total_red = sum((c.get('amountPayable') or 0) for c in sched if 'Redemption' in (c.get('cashFlowsEvent') or ''))
    last_new = sorted(past)[-1][2]
    n += 1
    print(isin, 'nsdl face/issue', fv, 'past partials', len(past), 'last newFaceVal', last_new,
          'bhav FACE', faces, 'sample close', sorted(bhav[isin])[-1][2], 'redemption total', total_red)
print('bonds with a partial redemption before their first trade in the files:', n)

print('\nRatio of the redemption total due after the trade date (record date after it) to the bhavcopy face value, per traded bond and day')
import statistics
ratios = []
bad = []
for isin, f in sorted(cf.items()):
    if isin not in bhav: continue
    sched = (json.load(open(f)).get('coupensVo') or {}).get('cashFlowScheduleDetails', {}).get('cashFlowSchedule') or []
    last = {}
    for c in sched:
        if d(c.get('dueDate')): last[((c.get('cashFlowsEvent') or '').strip().upper(), d(c['dueDate']))] = c
    for td, face, close in bhav[isin]:
        try: fvv = float(face)
        except ValueError: continue
        if fvv <= 0: continue
        red = [c for (e, due), c in last.items() if 'REDEMPTION' in e and due > td and not (d(c.get('recordDate')) and d(c.get('recordDate')) <= td)]
        if any(c.get('amountPayable') is None for c in red) or not red: continue
        r = sum(c['amountPayable'] for c in red) / fvv
        ratios.append(r)
        if not 0.5 <= r <= 5: bad.append((isin, td.isoformat(), face, round(r, 3)))
print('bond-days', len(ratios), 'median', round(statistics.median(ratios), 4),
      'share within 0.99-1.01', round(sum(0.99 <= r <= 1.01 for r in ratios) / len(ratios), 4),
      'share within 0.5-5', round(sum(0.5 <= r <= 5 for r in ratios) / len(ratios), 4))
seen = set()
for isin, td, face, r in bad:
    if isin in seen: continue
    seen.add(isin); print('  outside band', isin, td, 'face', face, 'ratio', r)
