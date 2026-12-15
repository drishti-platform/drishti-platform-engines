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

"""What fails while a plan runs is worded as the contract words it (the Java engine's key phrases), with the PYT-4002 code."""
import pytest

import frameparity as fp
from drishti_engine_python import ComputeError, frame
from test_frame_translate import run_case

pytestmark = pytest.mark.polars


def test_each_run_time_error_case_of_the_fixture_gives_pyt_4002_and_its_phrase():
    n = 0
    for c in fp.cases():
        if "error" not in c or not any(p in c["error"] for p in fp.RUNTIME):
            continue
        n += 1
        with pytest.raises(ComputeError) as e:
            run_case(c)
        assert str(e.value).startswith("PYT-4002: "), c["name"]
        assert c["error"] in str(e.value), f"{c['name']}: {e.value}"
    assert n >= 5, n


def _run(plan_expr, a, b=None):
    import polars as pl
    frame.bind()
    cols = {"a": pl.Series(a, dtype=pl.Int64)}
    if b is not None:
        cols["b"] = pl.Series(b, dtype=pl.Int64)
    src = {"t": pl.DataFrame(cols)}
    return frame.run({"v": 1, "root": {"op": "select", "inputs": [{"op": "scan", "inputs": [], "exprs": [], "attrs": {"source": "t"}}],
                                       "exprs": [plan_expr], "attrs": {}}}, src)


def col(n):
    return {"op": "col", "args": [], "attrs": {"name": n}}


def e(op, *args, **attrs):
    return {"op": op, "args": list(args), "attrs": attrs}


M = 2 ** 63 - 1


@pytest.mark.parametrize("name,expr,a,b", [
    ("add", e("alias", e("add", col("a"), col("b")), name="x"), [M], [1]),
    ("sub", e("alias", e("sub", col("a"), col("b")), name="x"), [-M - 1], [1]),
    ("mul", e("alias", e("mul", col("a"), col("b")), name="x"), [M], [2]),
    ("neg", e("alias", e("neg", col("a")), name="x"), [-M - 1], None),
    ("abs", e("alias", e("abs", col("a")), name="x"), [-M - 1], None),
    ("sum", e("alias", e("sum", col("a")), name="x"), [M, 1], None),
    ("cum_sum", e("alias", e("cum_sum", col("a")), name="x"), [M, 1], None),
    ("rolling_sum", e("alias", e("rolling_sum", col("a"), window=2), name="x"), [M, 1], None),
])
def test_int64_overflow_is_an_error_never_a_wrap(name, expr, a, b):
    with pytest.raises(ComputeError) as err:
        _run(expr, a, b)
    assert str(err.value).startswith("PYT-4002: integer overflow"), (name, err.value)


def test_the_largest_values_that_fit_do_not_raise():
    t = _run(e("alias", e("add", col("a"), col("b")), name="x"), [M - 1], [1])
    assert t["x"].to_list() == [M]


def test_the_probe_says_128_bit_arithmetic_works_here():
    cap = frame.capabilities()
    assert cap["int128"] is True and cap["unsupported"] == []
    assert cap["polars"] and cap["polars"].split(".")[0] == "2"


def test_an_unmapped_polars_error_keeps_its_words_after_the_fixed_lead():
    import polars as pl
    frame.bind()
    with pytest.raises(ComputeError, match=r"^PYT-4002: the Polars engine refused the plan: "):
        frame.run({"v": 1, "root": {"op": "select", "inputs": [{"op": "scan", "inputs": [], "exprs": [], "attrs": {"source": "t"}}],
                                    "exprs": [col("missing")], "attrs": {}}}, {"t": pl.DataFrame({"a": [1]})})
