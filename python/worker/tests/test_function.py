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

"""The decorator, the engine's dispatch by reference, and the output check."""
import pyarrow as pa
import pytest

import packfixture
from drishti_engine_python import ComputeError, frames, function, manifest
from drishti_engine_python.contract import Inputs, Progress, Request
from drishti_engine_python.function import Ctx, FunctionEngine


def test_the_decorator_keeps_the_function_callable_and_sets_the_metadata():
    @function(name="x", version=3, mergeable=True, pure=True)
    def f(ctx, a):
        return a + 1

    assert f(None, 1) == 2
    assert f.__drishti_function__ == {"name": "x", "version": 3, "mergeable": True, "pure": True, "kind": "table"}


def _run(tmp_path, ref, rows=(1.0, 2.0, 4.0), **args):
    path, py = packfixture.write(tmp_path)
    manifest.activate(path, [py])
    scratch = tmp_path / "r1"
    (scratch / "in").mkdir(parents=True)
    frames.write_file(pa.table({"PNL": list(rows)}), str(scratch / "in" / "values.arrows"))
    req = Request(id="r1", kind="function", params={"function": ref, "args": args}, user="u", roles=(), view_signature="", cls="interactive",
                  seed=0, scratch=str(scratch))
    seen = []
    return FunctionEngine().compute(req, Inputs(str(scratch), {"values": "in/values.arrows"}), Progress(seen.append)), seen


def test_the_engine_dispatches_by_reference_and_cuts_to_the_declared_columns(tmp_path):
    result, seen = _run(tmp_path, "fnpack/path-sum@1", scale=2.0)
    assert result.files == ["result.arrow"] and not result.tables      # one Arrow IPC file, which the host maps
    t = pa.ipc.open_file(pa.memory_map(str(tmp_path / "r1" / "out" / "result.arrow"))).read_all()
    assert t.column_names == ["SUM", "WORST"]                       # EXTRA is dropped
    assert t.to_pydict() == {"SUM": [14.0], "WORST": [1.0]}
    assert seen == [{"done": 500, "of": 1000, "words": "halfway"}]


def test_an_unknown_reference_is_refused_in_words(tmp_path):
    with pytest.raises(ComputeError, match="this pool has no function fnpack/nope@1"):
        _run(tmp_path, "fnpack/nope@1")


def test_a_wrong_column_type_is_pyt_4003_naming_the_column(tmp_path):
    with pytest.raises(ComputeError, match=r"^PYT-4003: the column SUM is int64, the function declares float64"):
        _run(tmp_path, "fnpack/wrong-type@1")


def test_a_missing_column_is_pyt_4003_naming_the_column(tmp_path):
    with pytest.raises(ComputeError, match=r"^PYT-4003: the function's table has no column WORST"):
        _run(tmp_path, "fnpack/missing-col@1")


def test_ctx_params_are_read_only():
    ctx = Ctx(Request(id="r", kind="function", params={}, user="", roles=(), view_signature="", cls="interactive", seed=0, scratch="/x"),
              "p/f@1", {"a": 1}, Progress(lambda d: None), "p", "f")
    with pytest.raises(TypeError):
        ctx.params["a"] = 2
    assert ctx.params["a"] == 1 and ctx.request_id == "r" and ctx.function == "p/f@1"


def test_ctx_log_writes_the_tagged_line_the_host_routes_by_pack(capsys):
    ctx = Ctx(Request(id="req9", kind="function", params={}, user="", roles=(), view_signature="", cls="interactive", seed=0, scratch="/x"),
              "logpack/f@1", {}, Progress(lambda d: None), "logpack", "f")
    ctx.log.info("hello world")
    assert capsys.readouterr().err.strip() == "fn|drishti.fn.logpack|f|req9|hello world"
