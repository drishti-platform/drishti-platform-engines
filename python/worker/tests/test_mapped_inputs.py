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

"""Mapped inputs (M8 Z2): the worker opens the host's files before its sandbox closes and maps them read-only, with no copy; a lease has no
path in the function's reach; a file that changes under the call ends it in words; the strict sandbox keeps the path closed."""
import json
import os
import threading
import struct

import pyarrow as pa
import pyarrow.compute as pc
import pytest

import packfixture
import wire
from drishti_engine_python import ComputeError, frames
from drishti_engine_python.contract import Inputs

ENGINE = "drishti_engine_python.function:FunctionEngine"
LINUX = os.name == "posix" and os.uname().sysname == "Linux"


def _lease(path, kind="ARROW_FILE", offset=0, rows=0, width=0, lo=-1, hi=-1, index=None, whole=True):
    st = os.stat(path)
    return {"kind": kind, "path": str(path), "offset": offset, "rows": rows, "width": width, "from": lo, "to": hi, "index": index,
            "dev": st.st_dev, "ino": st.st_ino, "size": st.st_size, "mtime_ns": st.st_mtime_ns, "whole": whole}


def _matrix(path, rows, width, head=0):
    """A raw FLOAT64 row-major file (the host's MappedMatrix layout), `head` bytes of padding first; value of cell (r, c) = r * width + c."""
    with open(path, "wb") as f:
        f.write(b"\0" * head)
        f.write(struct.pack(f"<{rows * width}d", *[float(i) for i in range(rows * width)]))


def _inputs(tmp_path, leases, files=None):
    from drishti_engine_python import contract  # noqa: F401
    import guard
    fds = guard.open_leases(leases)
    plain = {n: {k: v for k, v in l.items() if k != "path"} for n, l in leases.items()}
    return Inputs(str(tmp_path), files or {}, plain, fds), fds


def _within(table_col, mm):
    base = frames.pa.py_buffer(mm).address
    for chunk in table_col.chunks:
        arr = chunk.values if hasattr(chunk, "values") else chunk
        a = arr.buffers()[1].address
        assert base <= a < base + len(mm), "the numbers are not inside the map: they were copied"


def test_an_arrow_file_is_mapped_without_a_copy(tmp_path):
    t = pa.table({"A": pa.array([float(i) for i in range(2_000_000)], pa.float64())})
    f = tmp_path / "a.arrow"
    frames.write_ipc_file(t, f)
    inputs, fds = _inputs(tmp_path, {"x": _lease(f)})
    before = pa.total_allocated_bytes()
    got = inputs.table("x")
    assert got.num_rows == 2_000_000 and pc.sum(got["A"]).as_py() == pc.sum(t["A"]).as_py()
    assert pa.total_allocated_bytes() - before < (1 << 20)                       # 16 MB of numbers, nothing allocated
    _within(got["A"], inputs._open[0])
    inputs.close()


def test_a_matrix_is_mapped_with_its_offset_and_a_range_is_a_slice(tmp_path):
    f = tmp_path / "m.bin"
    _matrix(f, rows=1000, width=4, head=64)
    inputs, fds = _inputs(tmp_path, {"m": _lease(f, "MATRIX_FLOAT64", offset=64, rows=1000, width=4, lo=10, hi=20)})
    before = pa.total_allocated_bytes()
    t = inputs.table("m")
    assert t.num_rows == 10 and t["VALUES"].type == pa.list_(pa.float64(), 4)
    assert t["VALUES"].to_pylist()[0] == [40.0, 41.0, 42.0, 43.0]
    assert pa.total_allocated_bytes() - before < (1 << 16)
    _within(t["VALUES"], inputs._open[0])
    inputs.close()


def test_a_row_index_copies_only_the_selected_rows(tmp_path):
    f = tmp_path / "m.bin"
    _matrix(f, rows=1000, width=4)
    idx = tmp_path / "in"
    idx.mkdir()
    (idx / "m.idx").write_bytes(struct.pack("<3i", 1, 5, 999))
    inputs, fds = _inputs(tmp_path, {"m": _lease(f, "MATRIX_FLOAT64", rows=1000, width=4, index="in/m.idx")})
    t = inputs.table("m")
    assert [r[0] for r in t["VALUES"].to_pylist()] == [4.0, 20.0, 3996.0]
    assert inputs.mapped("m").num_rows == 1000                                   # Ctx.mapped is the whole table
    assert inputs.rows("m").to_pylist() == [1, 5, 999]
    inputs.close()


def test_a_matrix_that_does_not_fit_its_file_is_refused_in_words(tmp_path):
    f = tmp_path / "m.bin"
    _matrix(f, rows=10, width=4)
    inputs, fds = _inputs(tmp_path, {"m": _lease(f, "MATRIX_FLOAT64", offset=8, rows=10, width=4)})
    with pytest.raises(ComputeError, match="does not fit its file"):
        inputs.table("m")
    inputs.close()


def test_a_bad_row_index_is_refused_in_words(tmp_path):
    f = tmp_path / "m.bin"
    _matrix(f, rows=10, width=4)
    (tmp_path / "in").mkdir()
    (tmp_path / "in" / "m.idx").write_bytes(b"abcde")
    inputs, fds = _inputs(tmp_path, {"m": _lease(f, "MATRIX_FLOAT64", rows=10, width=4, index="in/m.idx")})
    with pytest.raises(ComputeError, match="not a whole number of rows"):
        inputs.table("m")
    (tmp_path / "in" / "m.idx").write_bytes(struct.pack("<1i", 99))
    with pytest.raises(ComputeError, match="does not fit its table"):
        inputs.table("m")
    inputs.close()


def test_a_mapped_input_has_no_path_and_a_row_subset_is_not_handed_over_whole(tmp_path):
    f = tmp_path / "m.bin"
    _matrix(f, rows=10, width=4)
    inputs, fds = _inputs(tmp_path, {"m": _lease(f, "MATRIX_FLOAT64", rows=10, width=4, whole=False)})
    with pytest.raises(ComputeError, match="a mapped input has no path"):
        inputs.path("m")
    with pytest.raises(ComputeError, match="m is this viewer's row subset; the whole table is not handed over"):
        inputs.mapped("m")
    assert inputs.table("m").num_rows == 10                                      # the function's own argument is allowed
    assert all("path" not in v for v in inputs._mapped.values())
    inputs.close()


def test_close_closes_the_descriptors(tmp_path):
    f = tmp_path / "m.bin"
    _matrix(f, rows=10, width=4)
    inputs, fds = _inputs(tmp_path, {"m": _lease(f, "MATRIX_FLOAT64", rows=10, width=4)})
    inputs.table("m")
    inputs.close()
    for fd in fds.values():
        with pytest.raises(OSError):
            os.fstat(fd)


# ---- through a real worker: a pack function over a lease, fork + strict and warm ---------------------------------------------------------

def _host(tmp_path, mode, isolation="standard"):
    path, py = packfixture.write(tmp_path)
    (tmp_path / mode).mkdir(exist_ok=True)
    return wire.Host(tmp_path / mode, ENGINE, mode=mode, isolation=isolation, extra_path=(py,), extra_args=("--functions", path))


MODES = [pytest.param("fork", "strict", id="fork-strict", marks=pytest.mark.skipif(not LINUX, reason="the strict sandbox is Linux only")),
         pytest.param("fork", "standard", id="fork", marks=pytest.mark.skipif(os.name != "posix", reason="fork is POSIX only")),
         pytest.param("warm", "standard", id="warm")]


@pytest.mark.parametrize("mode,isolation", MODES)
def test_a_pack_function_sums_a_leased_matrix_and_its_result_is_an_ipc_file(tmp_path, mode, isolation):
    f = tmp_path / "m.bin"
    _matrix(f, rows=5000, width=4)
    h = _host(tmp_path, mode, isolation)
    try:
        out = h.run("function", ENGINE, mapped={"m": _lease(f, "MATRIX_FLOAT64", rows=5000, width=4)}, function="fnpack/matrix-sum@1", args={})
        assert "result" in out, out
        assert out["result"]["files"] == {"result.arrow": "out/result.arrow"}
        res = pa.ipc.open_file(pa.memory_map(str(out["scratch"] / "out" / "result.arrow"))).read_all()
        assert res.to_pydict() == {"SUM": [float(sum(range(20000)))], "WORST": [0.0]}
        again = h.run("function", ENGINE, mapped={"m": _lease(f, "MATRIX_FLOAT64", rows=5000, width=4, lo=1, hi=2)}, function="fnpack/matrix-sum@1", args={})
        res = pa.ipc.open_file(pa.memory_map(str(again["scratch"] / "out" / "result.arrow"))).read_all()
        assert res.to_pydict() == {"SUM": [4.0 + 5.0 + 6.0 + 7.0], "WORST": [4.0]}
    finally:
        h.close()


@pytest.mark.parametrize("mode,isolation", MODES)
def test_a_changed_file_is_refused_before_the_call_and_a_row_subset_is_refused_by_ctx_mapped(tmp_path, mode, isolation):
    f = tmp_path / "m.bin"
    _matrix(f, rows=100, width=4)
    lease = _lease(f, "MATRIX_FLOAT64", rows=100, width=4)
    h = _host(tmp_path, mode, isolation)
    try:
        subset = dict(lease, whole=False)
        out = h.run("function", ENGINE, mapped={"m": subset}, function="fnpack/whole-sum@1", args={})
        assert out["error"] == ("PYT-4002", "input m is this viewer's row subset; the whole table is not handed over")
        os.utime(f, ns=(1, 1))                                                    # the file is not the one the host looked at
        out = h.run("function", ENGINE, mapped={"m": lease}, function="fnpack/matrix-sum@1", args={})
        assert out["error"][0] == "PYT-4002" and "the leased file m changed after the host checked it" in out["error"][1]
    finally:
        h.close()


@pytest.mark.skipif(not LINUX, reason="the strict sandbox is Linux only")
def test_the_strict_sandbox_keeps_the_leased_path_closed(tmp_path):
    f = tmp_path / "m.bin"
    _matrix(f, rows=100, width=4)
    h = _host(tmp_path, "fork", "strict")
    try:
        out = h.run("function", ENGINE, mapped={"m": _lease(f, "MATRIX_FLOAT64", rows=100, width=4)}, function="fnpack/open-path@1", args={"path": str(f)})
        assert "result" in out, out
        res = pa.ipc.open_file(pa.memory_map(str(out["scratch"] / "out" / "result.arrow"))).read_all()
        assert res["SUM"].to_pylist() == [0.0]                                    # open(path) was refused: the descriptor was the only way
    finally:
        h.close()


@pytest.mark.parametrize("mode", ["fork", "warm"])
def test_a_file_changed_while_the_answer_is_written_is_refused(tmp_path, mode):
    f = tmp_path / "m.bin"
    _matrix(f, rows=10, width=4)
    h = wire.Host(tmp_path / ("h" + mode), "fault_engines.faults:FaultEngine", mode=mode) if (tmp_path / ("h" + mode)).mkdir() is None else None
    threading.Timer(0.7, os.utime, (str(f),), {"ns": (1, 1)}).start()
    try:
        out = h.run("rewrite-during-answer", "fault_engines.faults:FaultEngine", mapped={"m": _lease(f, "MATRIX_FLOAT64", rows=10, width=4)}, file=str(f))
        assert out.get("error", ("", ""))[0] == "PYT-4002" and "changed while it was read" in out["error"][1], out
    finally:
        h.close()
