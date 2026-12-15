# Drishti Engines · first-party engines by contract.
#
# Copyright (c) 2026 Ashutosh Sinha <ajsinha@gmail.com>.
# All rights reserved.
#
# PROPRIETARY AND CONFIDENTIAL.
#
# This file is the confidential and proprietary property of Ashutosh Sinha.
# Unauthorised copying, use, modification, distribution or disclosure of this
# file, via any medium, is strictly prohibited except with the express prior
# written permission of the copyright holder.
#
# See the LICENSE file in the root of this repository for the full terms.

"""The frame contract's parity fixture in Python: the cases (``data/frame-core.jsonl``, a copy of drishti-math's ``parity/core.jsonl``), the frames
of its JSON form and the comparison of section 3.2 of docs/FRAME-CONTRACT.md (a port of ``FrameParity.difference``)."""
import json
import math
import os

import pyarrow as pa

HERE = os.path.dirname(os.path.abspath(__file__))
FIXTURE = os.path.join(HERE, "data", "frame-core.jsonl")
TYPES = {"float64": pa.float64(), "int64": pa.int64(), "bool": pa.bool_(), "string": pa.string()}
SPECIAL = {"NaN": math.nan, "Infinity": math.inf, "-Infinity": -math.inf}
RUNTIME = ("integer overflow", "cannot cast", "sorted ascending", "NaN")      # the error cases that fail while the plan runs (the rest fail at build time, in Java)


def cases():
    with open(FIXTURE, encoding="utf-8") as f:
        return [json.loads(line) for line in f if line.strip() and not line.startswith("#")]


def table(frame: dict) -> pa.Table:
    cols, names = [], []
    for c in frame["columns"]:
        vals = [SPECIAL.get(v, v) if isinstance(v, str) and c["type"] == "float64" else v for v in c["values"]]
        cols.append(pa.array(vals, type=TYPES[c["type"]]))
        names.append(c["name"])
    return pa.table(cols, names=names)


def difference(expect: pa.Table, got: pa.Table, tol: float):
    """What differs, in words, or None."""
    if expect.column_names != got.column_names:
        return f"columns {got.column_names}, expected {expect.column_names}"
    if expect.num_rows != got.num_rows:
        return f"{got.num_rows} rows, expected {expect.num_rows}"
    for name in expect.column_names:
        x, y = expect[name], got[name]
        if x.type != y.type:
            return f"column '{name}' is {y.type}, expected {x.type}"
        for i, (a, b) in enumerate(zip(x.to_pylist(), y.to_pylist())):
            if (a is None) != (b is None):
                return f"column '{name}' row {i}: {b}, expected {a}"
            if a is None:
                continue
            if isinstance(a, float):
                ok = math.isnan(b) if math.isnan(a) else a == b or abs(a - b) <= tol * max(1.0, abs(a), abs(b))
            else:
                ok = a == b
            if not ok:
                return f"column '{name}' row {i}: {b}, expected {a}"
    return None


def other_quantile_rule(plan: dict) -> bool:
    """True when the plan holds a quantile rule other than R7 (the translator lists those as unsupported: the Java engine runs them)."""
    return '"rule": "R' in json.dumps(plan) and any(r in json.dumps(plan) for r in ('"rule": "R%d"' % i for i in (1, 2, 3, 4, 5, 6, 8, 9)))
