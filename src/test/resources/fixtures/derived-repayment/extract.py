"""Writes bonds.json and stored-schedules.json from the analysis data of 2026-12-25 (decision 0040).

Usage: python3 -I extract.py <analysis directory holding scripts/lib.py>. The period lines are
computed here, independently of the Java rule, and were checked against the stored files.
"""
import calendar, json, os, sys
from datetime import date, timedelta

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = sys.argv[1]
exec(open(DATA + '/scripts/lib.py').read())

FREQUENCY = {'MONTHLY': 12, 'QUARTERLY': 4, 'HALF_YEARLY': 2, 'ANNUAL': 1, 'YEARLY': 1}
TEXT_FREQUENCY = {'Twelve times a year': 12, 'Four times a year': 4, 'Twice a year': 2, 'Once a year': 1}
BONDS = ['INE549K07DN1', 'INE05F407EK1', 'INE05F407EJ3', 'INE05F407EI5', 'INE134E07CH9',
         'INE05F407DY4', 'INE519Q08178', 'INE342T07536', 'INE939X07275', 'INE03K307140',
         'INE511C07706']


def text(value):
    value = None if value is None else str(value).strip()
    return None if value in (None, '', '-', 'N.A.') else value


def split_year(start, end):
    parts, at = [], start
    while at < end:
        year = (at + timedelta(1)).year
        stop = min(end, date(year, 12, 31))
        parts.append(((stop - at).days, 366 if calendar.isleap(year) else 365))
        at = stop
    return parts


def period(face, rate, m, start, end, amount):
    days = (end - start).days
    options = [('days/365', [(days, 365)]), ('days/366', [(days, 366)]),
               ('split (from, to]', split_year(start, end)),
               ('split (from+1, to+1]', split_year(start + timedelta(1), end + timedelta(1)))]
    if m and abs(days - 365 / m) <= 5:
        options.append(('1/frequency', [(1, m)]))
    values = [(name, parts, face * rate / 100 * sum(n / d for n, d in parts))
              for name, parts in options]
    name, parts, value = min(values, key=lambda o: min(abs(amount - o[2]), abs(amount - face - o[2])))
    fraction = ' + '.join(f'{n}/{d}' for n, d in parts)
    plus = f'{face:g} + ' if abs(amount - face - value) < abs(amount - value) else ''
    return f'{start}..{end} {days}d {plus}{face:g} x {rate}% x {fraction} = {value + (face if plus else 0):.2f}; published {amount:g}'


def bond(isin):
    listed, shown = L[isin], api(isin)
    details = shown.get('yieldToMaturity')
    settlement = details['settlementDate'] if details else '2026-12-21'
    cpn = raw(isin, 'coupon-details')['coupensVo']
    t, step = cpn['couponDetails'], cpn.get('stepStatus') or {}
    red = raw(isin, 'redemptions') or {}
    x = inst(isin)
    face = shown['outstandingFaceValue']['value']
    rate = listed['couponRate']['value']
    allotment = shown.get('issueDate') or str(D(x.get('allotmentDate') or ''))
    events = {}
    for due, event, amount, record, _, _ in rows(isin):
        events[(str(due), event)] = [event.title(), str(due), record and str(record),
                                     None if amount is None else f'{amount:.2f}']
    payments = [events[key] for key in sorted(events)]
    past = [p[1] for p in payments if p[0].startswith('Int') and p[1] <= settlement]
    start = date.fromisoformat(past[-1] if past else allotment)
    last = max(p[1] for p in payments if p[0].startswith('Int'))
    due = [p for p in payments if p[1] > settlement and p[3] is not None
           and (p[0].startswith('Int') or p[1] > last)]
    m = TEXT_FREQUENCY.get(t.get('interestPaymentFrequency'))
    periods = []
    for p in due:
        end = date.fromisoformat(p[1])
        periods.append(period(face, rate, m, start, end, float(p[3])))
        start = end
    return {
        'isin': isin, 'settlement': settlement, 'faceValue': f'{face:.2f}',
        'couponRate': f'{rate / 100:.6f}', 'redemptionDate': listed['redemptionDate'],
        'allotmentDate': allotment,
        'terms': {
            'couponBasis': text(t.get('couponBasis')), 'rateText': text(t.get('couponRate')),
            'resetText': text(t.get('couponResetProcess')),
            'frequencyText': text(t.get('interestPaymentFrequency')),
            'dayCount': text(t.get('dayCountConvention')),
            'stepUp': text(step.get('stepUpAvail')), 'stepDown': text(step.get('stepDownAvail')),
            'redemptionPremium': text(red.get('redemptionPremiumDetails')),
            'perpetual': text(x.get('perpetualInNature')),
            'description': text(x.get('instrumentDesc')), 'couponType': text(t.get('couponType')),
            'redemptionType': text(red.get('redemptionType')),
            'originalFaceValue': text(x.get('issuePrice'))},
        'payments': payments, 'periods': periods}


def stored_schedules():
    """Every computing fixed-interest bond with one published repayment of its face value."""
    out = []
    for isin in sorted({key[0] for key in files}):
        if isin not in L:
            continue
        listed = L[isin]
        coupon = raw(isin, 'coupon-details')
        t = ((coupon or {}).get('coupensVo') or {}).get('couponDetails') or {}
        if (listed['ytm'].get('reason') or t.get('couponBasis') != 'Fixed Interest'
                or t.get('couponType') == 'Compounding'):
            continue
        events = {(due, event): amount for due, event, amount, *_ in rows(isin) or []}
        settlement = date(2026, 12, 21)
        repaid = sorted((due, v) for (due, event), v in events.items()
                        if 'REDEMPTION' in event and due > settlement and v)
        redemption = listed['redemptionDate'] and date.fromisoformat(listed['redemptionDate'])
        if not repaid or not redemption or not listed['lastTrade']:
            continue
        total = sum(v for _, v in repaid)
        face = listed['lastTrade']['faceValue']
        if total > 2e5 or abs(total - face) > 1:
            continue
        m = TEXT_FREQUENCY.get(t.get('interestPaymentFrequency')) or FREQUENCY.get(listed['interestFrequency'])
        past = [due for due, event in sorted(events) if event.startswith('INT') and due <= settlement]
        kept = [f'{event},{due},{"" if v is None else format(v, ".10g")}'
                for (due, event), v in sorted(events.items())
                if due > settlement or 'REDEMPTION' in event
                or (past and due == past[-1] and event.startswith('INT'))]
        allotment = D(inst(isin).get('allotmentDate') or '')
        out.append({'isin': isin, 'face': f'{face:.2f}', 'rate': str(listed['couponRate']['value']),
                    'frequency': m, 'redemptionDate': str(redemption),
                    'allotmentDate': allotment and str(allotment), 'rows': ';'.join(kept)})
    return out


def dump(name, items):
    with open(os.path.join(HERE, name), 'w') as out:
        out.write('[\n' + ',\n'.join(json.dumps(i, separators=(',', ':')) for i in items) + '\n]\n')


dump('bonds.json', [bond(i) for i in BONDS])
dump('stored-schedules.json', stored_schedules())
