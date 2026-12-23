"""Extracts the price basis decider histories (task D-2a3, U-YLD-06 and U-YLD-21) from a read-only
copy of the fetch service's runs: per bond, the NSDL SCHEDULE cash flows in file order, the
allotment and redemption dates, and per stored fgroup day the close, face value, volume and trades
with that day's icdm weighted average price from the same DEBTBHAVCOPY archive.

    python3 -I extract_histories.py <runs-directory> histories.json ISIN...

Standard library only; it reads the folder passed as an argument and writes one file."""
import csv
import glob
import io
import json
import os
import sys
import zipfile


def ddmmyyyy(text):
    return None if not text or text == "-" else f"{text[6:10]}-{text[3:5]}-{text[0:2]}"


def amount(value):
    return None if value in (None, "-", "") else str(value)


def main(runs, out, isins):
    bonds = {}
    for isin in isins:
        coupon = sorted(glob.glob(os.path.join(runs, "*", "raw", "coupon-details", "*", isin + "_coupon-details.json")))[-1]
        detail = sorted(glob.glob(os.path.join(runs, "*", "raw", "instrument-details", "*", isin + "_instrument-details.json")))[-1]
        flows = json.load(open(coupon, encoding="utf-8"))["coupensVo"]["cashFlowScheduleDetails"]["cashFlowSchedule"]
        instrument = json.load(open(detail, encoding="utf-8"))["instrumentsVo"]["instruments"]
        bonds[isin] = {"allotment": ddmmyyyy(instrument["allotmentDate"]),
                       "redemption": ddmmyyyy(instrument["redemptionDate"]),
                       "cashFlows": [[f["cashFlowsEvent"], ddmmyyyy(f["recordDate"]), ddmmyyyy(f["dueDate"]),
                                      amount(f["amountPayable"]), amount(f.get("newFaceVal"))] for f in flows],
                       "days": []}
    for path in sorted(glob.glob(os.path.join(runs, "*", "raw", "debt-bhavcopy", "*", "BSE_fgroup*.csv"))):
        stamp = os.path.basename(path)[len("BSE_fgroup"):-len(".csv")]
        day = f"{stamp[4:8]}-{stamp[2:4]}-{stamp[0:2]}"
        reported = {}
        for archive in glob.glob(os.path.join(runs, "*", "downloads", "debt-bhavcopy", "*", "DEBTBHAVCOPY" + stamp + ".zip")):
            with zipfile.ZipFile(archive) as z:
                text = z.read("icdm" + stamp + ".csv").decode("utf-8", "replace")
            for row in csv.DictReader(io.StringIO(text)):
                if row.get("ISIN No.") and row.get("Weighted Average Price"):
                    reported[row["ISIN No."].strip()] = row["Weighted Average Price"].strip()
        with open(path, encoding="utf-8", newline="") as f:
            for row in csv.DictReader(f):
                isin = (row.get("ISIN No.") or "").strip()
                if isin in bonds:
                    bonds[isin]["days"].append([day, row["Close Price"].strip(), row["FACE VALUE"].strip(),
                                                row["Total Traded Volume"].strip().split(".")[0],
                                                row["Number of Trades "].strip(), reported.get(isin)])
    for bond in bonds.values():
        bond["days"].sort()
    with open(out, "w", encoding="utf-8") as f:
        json.dump(bonds, f, indent=1, sort_keys=True)
        f.write("\n")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], sys.argv[3:])
