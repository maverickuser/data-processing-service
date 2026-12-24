"""Extracts the inputs of the price basis validation (LLD section 26.10, U-YLD-26) from read-only
copies of the fetch service's runs. The folders are untrusted data: pass them as arguments and run
this from its own directory with `python3 -I`, never from inside them.

    python3 -I extract_inputs.py <out inputs.csv> <runs folder> [<runs folder> ...]

Reads, under every `<runs folder>`:
- `*/raw/debt-bhavcopy/*/BSE_fgroup<DDMMYYYY>.csv`, the stored fgroup file of each day, or the
  fgroup member of `*/downloads/debt-bhavcopy/*/DEBTBHAVCOPY<DDMMYYYY>.zip` for a day without one;
- `*/raw/icdm-trades/*/BSE_icdm<DDMMYYYY>.csv`, the stored icdm file of each day, or the icdm member
  of that day's archive for a day without one;
- `*/raw/coupon-details/*/<ISIN>_coupon-details.json` and `*/raw/instrument-details/*/<ISIN>_
  instrument-details.json`, the NSDL files (copies of one ISIN must be identical, else it stops; a
  "No Record Found" answer counts as no file).

Writes one CSV, a row per record, its `kind` naming the columns it fills:
- `B` (bond): isin, allotment, redemption, coupon (percent): the rate `coupon_rate_value` would
  hold under the precedence of LLD section 15.3 (decision 0004): the `COUP0N (%)` of the bond's
  latest fgroup day with a non-zero plain decimal there, else NSDL's
  `$.coupensVo.couponDetails.couponRate` read up to its first `%`; blank when neither gives one;
- `F` (NSDL SCHEDULE cash flow, in file order `order`): isin, order, event, record_date, due_date,
  amount, new_face_value;
- `D` (fgroup day): isin, date, close, face_value, volume, trades, turnover, and that day's icdm
  wap (weighted average price), way (weighted average yield, percent) and ltp, blank without one.
Only bonds with an fgroup day and NSDL files are written. Numbers are copied as text, never parsed
into binary floating point. Standard library only; prints a summary to stderr."""
import csv
import glob
import io
import json
import os
import re
import sys
import zipfile

MAX_MEMBER_BYTES = 50 * 1024 * 1024
COLUMNS = ["kind", "isin", "date", "close", "face_value", "volume", "trades", "turnover", "wap", "way",
           "ltp", "order", "event", "record_date", "due_date", "amount", "new_face_value", "allotment",
           "redemption", "coupon"]


def iso(stamp):
    """DDMMYYYY to YYYY-MM-DD."""
    return f"{stamp[4:8]}-{stamp[2:4]}-{stamp[0:2]}"


def dashed(text):
    """NSDL's DD-MM-YYYY to YYYY-MM-DD; blank for '-' or nothing."""
    if not text or text == "-":
        return ""
    if len(text) != 10 or text[2] != "-" or text[5] != "-":
        raise ValueError("unexpected NSDL date " + repr(text))
    return f"{text[6:10]}-{text[3:5]}-{text[0:2]}"


def number(value):
    return "" if value in (None, "-", "") else str(value).strip()


def percent(value):
    """A rate in percent read up to its first '%' ('9.05% p.a.' is '9.05'); blank unless a plain
    non-negative decimal or when zero (the bhavcopy writes zero for no coupon)."""
    text = "" if value is None else str(value).split("%")[0].strip()
    if not re.fullmatch(r"\d+(\.\d+)?", text) or not text.strip("0."):
        return ""
    return text


def files(roots, pattern):
    found = []
    for root in roots:
        found.extend(glob.glob(os.path.join(root, *pattern.split("/"))))
    return sorted(found)


def stamp_of(path, prefix, suffix):
    name = os.path.basename(path)
    stamp = name[len(prefix):-len(suffix)]
    if not (name.startswith(prefix) and name.endswith(suffix) and len(stamp) == 8 and stamp.isdigit()):
        raise ValueError("unexpected file name " + name)
    return stamp


def member(archive, name):
    """One member of an archive as text, bounded; never extracted to disk."""
    with zipfile.ZipFile(archive) as z:
        info = z.getinfo(name)
        if info.file_size > MAX_MEMBER_BYTES:
            raise ValueError("member too large: " + archive + "!" + name)
        return z.read(info).decode("utf-8", "replace")


def by_day(roots, stored_pattern, prefix, archive_member):
    """Per DDMMYYYY stamp: (source, text), the stored file first, else the archive's member."""
    days = {}
    for path in files(roots, stored_pattern):
        with open(path, encoding="utf-8", errors="replace", newline="") as f:
            days.setdefault(stamp_of(path, prefix, ".csv"), ("stored", f.read()))
    for archive in files(roots, "*/downloads/debt-bhavcopy/*/DEBTBHAVCOPY*.zip"):
        stamp = stamp_of(archive, "DEBTBHAVCOPY", ".zip")
        if stamp not in days:
            days[stamp] = ("archive", member(archive, archive_member + stamp + ".csv"))
    return days


def nsdl(roots, kind):
    """Per ISIN the parsed JSON, numbers kept as text; copies must be identical."""
    found = {}
    for path in files(roots, "*/raw/" + kind + "/*/*_" + kind + ".json"):
        isin = os.path.basename(path)[:-len("_" + kind + ".json")]
        with open(path, "rb") as f:
            raw = f.read()
        if isin in found and found[isin][0] != raw:
            raise ValueError("differing NSDL copies of " + isin + " " + kind)
        found.setdefault(isin, (raw, json.loads(raw, parse_float=str, parse_int=str)))
    return {isin: parsed for isin, (_, parsed) in found.items() if isinstance(parsed, dict)
            and isinstance(parsed.get("instrumentsVo" if kind == "instrument-details" else "coupensVo"), dict)}


def main(out, roots):
    fgroup = by_day(roots, "*/raw/debt-bhavcopy/*/BSE_fgroup*.csv", "BSE_fgroup", "fgroup")
    icdm = by_day(roots, "*/raw/icdm-trades/*/BSE_icdm*.csv", "BSE_icdm", "icdm")
    coupons = nsdl(roots, "coupon-details")
    instruments = nsdl(roots, "instrument-details")
    reported = {}
    for stamp, (_, text) in icdm.items():
        rows = {}
        for row in csv.DictReader(io.StringIO(text)):
            isin = (row.get("ISIN No.") or "").strip()
            if isin.startswith("IN") and len(isin) == 12:
                rows[isin] = row
        reported[stamp] = rows
    days, bonds, bse_coupon = [], set(), {}
    for stamp, (_, text) in sorted(fgroup.items(), key=lambda item: iso(item[0])):
        for row in csv.DictReader(io.StringIO(text)):
            isin = (row.get("ISIN No.") or "").strip()
            if isin not in coupons or isin not in instruments:
                continue
            bonds.add(isin)
            if percent(row.get("COUP0N (%)")):
                bse_coupon[isin] = percent(row.get("COUP0N (%)"))
            icdm_row = reported.get(stamp, {}).get(isin, {})
            days.append({"kind": "D", "isin": isin, "date": iso(stamp),
                         "close": number(row.get("Close Price")),
                         "face_value": number(row.get("FACE VALUE")),
                         "volume": number(row.get("Total Traded Volume")).split(".")[0],
                         "trades": number(row.get("Number of Trades ")),
                         "turnover": number(row.get("Total Turnover")),
                         "wap": number(icdm_row.get("Weighted Average Price")),
                         "way": number(icdm_row.get("Weighted Average Yield")),
                         "ltp": number(icdm_row.get("LTP"))})
    with open(out, "w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=COLUMNS, lineterminator="\n")
        writer.writeheader()
        for isin in sorted(bonds):
            instrument = instruments[isin]["instrumentsVo"]["instruments"]
            writer.writerow({"kind": "B", "isin": isin, "allotment": dashed(instrument.get("allotmentDate")),
                             "redemption": dashed(instrument.get("redemptionDate")),
                             "coupon": bse_coupon.get(isin) or percent(((coupons[isin].get("coupensVo") or {}).get("couponDetails")
                                                or {}).get("couponRate"))})
            schedule = ((coupons[isin].get("coupensVo") or {}).get("cashFlowScheduleDetails") or {})
            for order, flow in enumerate(schedule.get("cashFlowSchedule") or []):
                writer.writerow({"kind": "F", "isin": isin, "order": order, "event": flow.get("cashFlowsEvent") or "",
                                 "record_date": dashed(flow.get("recordDate")), "due_date": dashed(flow.get("dueDate")),
                                 "amount": number(flow.get("amountPayable")),
                                 "new_face_value": number(flow.get("newFaceVal"))})
        for day in days:
            writer.writerow(day)
    sources = lambda d: {s: sum(1 for v in d.values() if v[0] == s) for s in ("stored", "archive")}
    print(f"fgroup days {len(fgroup)} {sources(fgroup)}, icdm days {len(icdm)} {sources(icdm)}, "
          f"bonds {len(bonds)}, fgroup rows {len(days)}, with icdm price "
          f"{sum(1 for d in days if d['wap'])}", file=sys.stderr)


if __name__ == "__main__":
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2:])
