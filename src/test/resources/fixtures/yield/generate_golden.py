#!/usr/bin/env python3
"""Generates golden.json for the bond-yield tests (LLD section 24.11).

Run by hand, offline, from this directory:

    python3 -I generate_golden.py golden.json

This version writes the `ln` and `exp` references of U-YLD-01 only: Python's
`decimal` at 40 significant digits, correctly rounded, which is more than the 25
digits `DecimalMath` returns. Inputs are exact decimal strings, results are decimal
strings. Later bond-yield tasks add the XIRR and street-yield fixtures (QuantLib and
pyxirr oracles) to the same file; the script uses the standard library only until then.
The input lists are fixed and the one random list uses a fixed seed, so a rerun on
any Python 3 gives the same file.
"""
import json
import random
import sys
from decimal import Decimal, getcontext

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


def main(path):
    golden = {
        "precision": 40,
        "ln": [{"x": x, "y": str(Decimal(x).ln())} for x in ln_inputs()],
        "exp": [{"x": x, "y": str(Decimal(x).exp())} for x in exp_inputs()],
    }
    with open(path, "w") as out:
        json.dump(golden, out, indent=1)
        out.write("\n")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "golden.json")
