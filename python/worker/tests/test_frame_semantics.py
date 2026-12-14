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

"""Contract rules the fixture holds only in part, each against the Java engine's own rule: NaN in min and max, -0.0 in a sort, a null in an as-of key,
a float group key written -0.0, and many rows (so a column is more than one chunk)."""
import math

import pytest

from drishti_engine_python import ComputeError, frame

pytestmark = pytest.mark.polars


def col(n):
    return {"op": "col", "args": [], "attrs": {"name": n}}


def e(op, *args, **attrs):
    return {"op": op, "args": list(args), "attrs": attrs}


def scan(n="t"):
    return {"op": "scan", "inputs": [], "exprs": [], "attrs": {"source": n}}


def plan(op, inputs, exprs=(), **attrs):
    return {"v": 1, "root": {"op": op, "inputs": inputs, "exprs": list(exprs), "attrs": attrs}}


def run(p, **frames_):
    import polars as pl
    frame.bind()
    return frame.run(p, {k: pl.DataFrame(v) for k, v in frames_.items()})


def test_nan_is_the_maximum_and_the_minimum_only_when_there_is_no_number():
    nan = math.nan
    out = run(plan("select", [scan()], [e("alias", e("max", col("a")), name="mx"), e("alias", e("min", col("a")), name="mn"),
                                        e("alias", e("max", col("b")), name="bx"), e("alias", e("min", col("b")), name="bn")]),
              t={"a": [1.0, nan, 3.0], "b": [nan, nan, None]})
    r = out.row(0)
    assert math.isnan(r[0]) and r[1] == 1.0 and math.isnan(r[2]) and math.isnan(r[3])


def test_negative_zero_sorts_before_zero_and_groups_with_it():
    out = run(plan("sort", [scan()], by=["x"], descending=[], nulls_last=True), t={"x": [0.0, -0.0, 1.0, -1.0], "i": [0, 1, 2, 3]})
    assert out["i"].to_list() == [3, 1, 0, 2]
    out = run(plan("sort", [scan()], by=["x"], descending=["x"], nulls_last=True), t={"x": [0.0, -0.0, 1.0, -1.0], "i": [0, 1, 2, 3]})
    assert out["i"].to_list() == [2, 0, 1, 3]
    g = run(plan("group_by", [scan()], [e("alias", e("len"), name="n")], keys=["x"]), t={"x": [-0.0, 0.0, 1.0]})
    assert g.columns == ["x", "n"] and g["n"].to_list() == [2, 1] and math.copysign(1.0, g["x"][0]) == -1.0      # the first row's own key


def test_a_null_in_the_as_of_key_is_refused():
    p = plan("join_asof", [scan("l"), scan("r")], on="t", by=[])
    with pytest.raises(ComputeError, match="join_asof needs a value in every row"):
        run(p, l={"t": [1, None, 3]}, r={"t": [1, 2], "v": [1.0, 2.0]})


def test_a_median_of_nan_is_refused_and_a_quantile_is_rule_7():
    with pytest.raises(ComputeError, match="NaN"):
        run(plan("select", [scan()], [e("alias", e("median", col("a")), name="m")]), t={"a": [1.0, math.nan]})
    out = run(plan("select", [scan()], [e("alias", e("quantile", col("a"), p=0.25, rule="R7"), name="q")]), t={"a": [1.0, 2.0, 3.0, 4.0]})
    assert out["q"].to_list() == [1.75]


def test_many_rows_in_chunks_give_the_same_answer_as_one_chunk():
    import polars as pl
    frame.bind()
    n = 300_000
    one = pl.DataFrame({"k": [i % 7 for i in range(n)], "v": [float(i % 1000) for i in range(n)]})
    chunked = pl.concat([one.slice(i, 100_000) for i in range(0, n, 100_000)], rechunk=False)
    p = plan("group_by", [scan()], [e("alias", e("sum", col("v")), name="s"), e("alias", e("len"), name="n")], keys=["k"])
    assert chunked.n_chunks() > 1
    assert frame.run(p, {"t": chunked}).equals(frame.run(p, {"t": one}))
