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

"""A pack's functions on disk for the tests: the manifest as the host writes it, and the python folder with its package."""
import json
import os

OPS = '''
import pyarrow as pa
import pyarrow.compute as pc
from drishti_engine_python import function


@function(name="path-sum", version=1, pure=True)
def path_sum(ctx, values, scale=1.0):
    ctx.progress(0.5, "halfway")
    s = pc.sum(values["PNL"]).as_py() * scale
    return pa.table({"SUM": pa.array([s], pa.float64()), "WORST": pa.array([pc.min(values["PNL"]).as_py()], pa.float64()), "EXTRA": pa.array([1], pa.int64())})


@function(name="wrong-type", version=1)
def wrong_type(ctx, values):
    return pa.table({"SUM": pa.array([1], pa.int64()), "WORST": pa.array([1.0], pa.float64())})


@function(name="missing-col", version=1)
def missing_col(ctx, values):
    return pa.table({"SUM": pa.array([1.0], pa.float64())})


@function(name="asks-host", version=1)
def asks_host(ctx, values):
    t = ctx.call("vector-stats/row-mad@1.0", {"values": values}, k=2)
    return pa.table({"SUM": pa.array([float(t.num_rows)], pa.float64()), "WORST": pa.array([0.0], pa.float64())})


@function(name="matrix-sum", version=1)
def matrix_sum(ctx, m):
    flat = pc.list_flatten(m["VALUES"])
    return pa.table({"SUM": pa.array([pc.sum(flat).as_py()], pa.float64()), "WORST": pa.array([pc.min(flat).as_py()], pa.float64())})


@function(name="whole-sum", version=1)
def whole_sum(ctx, m):
    flat = pc.list_flatten(ctx.mapped("m")["VALUES"])
    return pa.table({"SUM": pa.array([pc.sum(flat).as_py()], pa.float64()), "WORST": pa.array([0.0], pa.float64())})


@function(name="open-path", version=1)
def open_path(ctx, m, path=""):
    try:
        open(path, "rb").close()
        opened = 1.0
    except OSError:
        opened = 0.0
    return pa.table({"SUM": pa.array([opened], pa.float64()), "WORST": pa.array([0.0], pa.float64())})


def undecorated(ctx, values):
    return None


@function(name="other-name", version=2, pure=True)
def mismatch(ctx, values):
    return None
'''

MATRIX = {"m": {"columns": {"VALUES": "list_float64[4]"}, "maxRows": 1000000}}
OUT = {"SUM": "float64", "WORST": "float64"}


def fn(name, entry, version=1, pure=False, needs=(), inputs=None, params=None):
    return {"ref": f"fnpack/{name}@{version}", "name": name, "version": version, "entry": entry, "title": name, "kind": "table",
            "pure": pure, "mergeable": False, "pool": "functions", "needs": list(needs),
            "inputs": inputs or {"values": {"columns": {"PNL": "float64"}, "maxRows": 50000}}, "params": params or {}, "output": OUT}


def write(tmp_path, functions=None, requires=(), version_range=""):
    """Writes <tmp>/py/fnpack/__init__.py + ops.py and <tmp>/fnpack.json; returns (manifest path, python folder)."""
    py = tmp_path / "py"
    (py / "fnpack").mkdir(parents=True, exist_ok=True)
    (py / "fnpack" / "__init__.py").write_text("")
    (py / "fnpack" / "ops.py").write_text(OPS)
    functions = functions if functions is not None else [
        fn("path-sum", "fnpack.ops:path_sum", pure=True), fn("wrong-type", "fnpack.ops:wrong_type"),
        fn("missing-col", "fnpack.ops:missing_col"), fn("asks-host", "fnpack.ops:asks_host"),
        fn("matrix-sum", "fnpack.ops:matrix_sum", inputs=MATRIX), fn("whole-sum", "fnpack.ops:whole_sum", inputs=MATRIX),
        fn("open-path", "fnpack.ops:open_path", inputs=MATRIX, params={"path": {"type": "utf8"}})]
    m = {"pack": "fnpack", "dir": str(py), "versionRange": version_range, "requires": list(requires), "functions": functions}
    path = tmp_path / "fnpack.json"
    path.write_text(json.dumps(m, sort_keys=True))
    return str(path), str(py)
