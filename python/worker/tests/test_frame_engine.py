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

"""The engine as the host drives it: a ``frame`` call over the wire with the sources as table files, the answer one record batch."""
import json
import os
import subprocess
import sys

import pytest

import frameparity as fp
import wire
from drishti_engine_python import frames

ENGINE = "drishti_engine_python.frame:PolarsFrameEngine"


def stream(case_frame: dict) -> bytes:
    pa = frames.pa
    sink = pa.BufferOutputStream()
    t = fp.table(case_frame)
    with pa.ipc.new_stream(sink, t.schema) as w:
        w.write_table(t)
    return sink.getvalue().to_pybytes()


def case(name_start: str):
    return next(c for c in fp.cases() if c["name"].startswith(name_start))


@pytest.mark.polars
@pytest.mark.parametrize("mode", ["warm", "fork"])
def test_a_frame_call_answers_one_record_batch(tmp_path, mode):
    c = case("group_by: groups in order of first appearance")
    w = wire.Host(tmp_path, ENGINE, mode=mode)
    try:
        out = w.run("frame", ENGINE, files={n: stream(f) for n, f in c["sources"].items()}, plan=json.dumps(c["plan"], separators=(",", ":")))
        assert "result" in out, out
        assert out["result"]["meta"]["rows"] == fp.table(c["expect"]).num_rows
        pa = frames.pa
        f = pa.ipc.open_file(pa.memory_map(str(out["scratch"] / "out" / "result.arrow")))
        assert f.num_record_batches == 1
        assert fp.difference(fp.table(c["expect"]), f.read_all(), 1e-12) is None
    finally:
        w.close()


@pytest.mark.polars
def test_a_runtime_refusal_reaches_the_host_in_the_contracts_words(tmp_path):
    c = case("error: int64 overflow")
    w = wire.Host(tmp_path, ENGINE)
    try:
        out = w.run("frame", ENGINE, files={n: stream(f) for n, f in c["sources"].items()}, plan=json.dumps(c["plan"]))
        assert out["error"][0] == "PYT-4002" or out["error"][1].startswith("PYT-4002"), out
        assert "integer overflow" in out["error"][1]
        again = w.run("frame", ENGINE, files={n: stream(f) for n, f in case("scan returns")["sources"].items()}, plan=json.dumps(case("scan returns")["plan"]))
        assert "result" in again                       # the worker lives on
    finally:
        w.close()


def test_without_polars_the_call_answers_the_install_words_and_the_worker_stays_up(tmp_path):
    c = case("scan returns")
    block = tmp_path / "blocker"
    block.mkdir()
    (block / "polars.py").write_text("raise ImportError('polars is blocked in this test')\n")
    w = wire.Host(tmp_path, ENGINE, extra_path=(str(block),))
    try:
        out = w.run("frame", ENGINE, files={n: stream(f) for n, f in c["sources"].items()}, plan=json.dumps(c["plan"]))
        text = out["error"][1] if "error" in out else json.dumps(out)
        assert "PYT-4002" in text and "the frame engine needs polars>=2.0,<3 in " in text, out
        assert "-m pip install --no-index --find-links <wheel folder> \"polars>=2.0,<3\"" in text, out
        again = w.run("frame", ENGINE, files={}, plan="{}", probe=True)
        assert "error" in again and "eof" not in again      # still answering
    finally:
        w.close()


@pytest.mark.polars
def test_importing_the_frame_engine_and_running_a_plan_imports_no_pandas():
    from conftest import SDK
    code = """
import sys, json
sys.path[:0] = [%r, %r]
from drishti_engine_python import frame, frames
import frameparity as fp
frames.prime()
frame.bind()
c = fp.cases()[0]
import polars as pl
src = {n: pl.from_arrow(fp.table(f), rechunk=False) for n, f in c["sources"].items()}
frame.to_contract_arrow(frame.run(c["plan"], src))
assert "pandas" not in sys.modules, "pandas was imported"
print("OK")
""" % (SDK, os.path.dirname(os.path.abspath(__file__)))
    r = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True, timeout=120)
    assert r.returncode == 0 and r.stdout.strip() == "OK", r.stderr
