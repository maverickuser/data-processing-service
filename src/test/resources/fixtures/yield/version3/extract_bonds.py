#!/usr/bin/env python3
"""Extracts the calculation version 3 inputs of generate_golden.py (decision 0031, D-1b).

Not a test and not run by CI. Standard library only:

    python3 -I extract_bonds.py API_DIR bonds.json

API_DIR holds, per ISIN, the service's public read API responses
`<ISIN>.sec.json` (GET /v1/securities/{isin}) and `<ISIN>.sum.json`
(GET /v1/securities/{isin}/daily-market-summaries). It writes:

- `couponRates`: every ISIN's stored coupon rate in percent (`couponRate.value`, the stored
  `coupon_rate_value`), or null; generate_golden.py divides it by 100 for `couponRate`;
- `bonds`: the bonds of U-YLD-06 that version 3 adds (NEW below), each with its stored
  `SCHEDULE` cash flows (event type, record date, due date, amount), allotment and redemption
  dates, and its latest BSE summary's trade date, close price and face value.
"""
import glob
import json
import os
import sys
from decimal import Decimal

NEW = ["INE148I07WM8", "INE148I07TG6", "INE148I07NV8", "INE939X07267", "INE06WU07064",
       "INE0NES07287", "INE148I07QX7", "INE148I07TQ5",
       "INE540P07475", "INE658F08458", "INE848E07567", "INE134E07562",
       "INE039A09OX6", "INE530B08110", "INE538L07528", "INE526R07017",
       "INE05F407EK1", "INE0IID07801", "INE296Q07100",
       # too close to maturity (decision 0032, U-YLD-37), fetched 2026-12-24
       "INE08XP07449", "INE681R08125"]


def text(x):
    return None if x is None else str(x)


def main(api, out_path):
    rates, bonds = {}, []
    for f in sorted(glob.glob(os.path.join(api, "*.sec.json"))):
        sec = json.load(open(f, encoding="utf-8"), parse_float=Decimal)
        rate = sec.get("couponRate")
        rates[sec["isin"]] = None if rate is None else text(rate["value"])
    for isin in NEW:
        sec = json.load(open(os.path.join(api, isin + ".sec.json"), encoding="utf-8"),
                        parse_float=Decimal)
        days = json.load(open(os.path.join(api, isin + ".sum.json"), encoding="utf-8"),
                         parse_float=Decimal)["items"]
        last = max((x for x in days if x["exchangeName"] == "BSE"), key=lambda x: x["tradeDate"])
        flows = [[c["eventType"], c["recordDate"], c["dueDate"], text(c["amountPayable"])]
                 for c in sec["cashFlows"] if c["sourceCategory"] == "SCHEDULE" and c["dueDate"]]
        bonds.append({"isin": isin, "tradeDate": last["tradeDate"],
                      "closePrice": text(last["closePrice"]), "faceValue": text(last["faceValue"]),
                      "allotment": sec["allotmentDate"], "redemption": sec["redemptionDate"],
                      "cashFlows": flows})
    with open(out_path, "w", encoding="utf-8") as out:
        json.dump({"couponRates": rates, "bonds": bonds}, out, indent=1)
        out.write("\n")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
