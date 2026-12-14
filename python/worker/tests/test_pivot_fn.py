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

"""Python custom pivot functions (ARCHITECTURE.md section 26.5): the four steps over Arrow batches, split-and-merge equal to one
pass, states that round-trip, restricted imports and built-ins, and the worker process's frames and sandbox."""
import io
import math
import struct
import sys

import pytest

import wire
import pyarrow as pa

from drishti_engine_python import frames, pivot_fn

WRET = '''
from drishti_pivot import function, Mergeable
import math

@function(name="wavg_return", kind=Mergeable, inputs={"r": "float64", "w": "float64"})
class WeightedReturn:
    def start(self, params):
        return {"swr": 0.0, "sw": 0.0}
    def add(self, s, batch):
        r, w = batch.list("r"), batch.list("w")
        swr = math.fsum(a * b for a, b in zip(r, w) if a is not None and b is not None)
        sw = math.fsum(b for a, b in zip(r, w) if a is not None and b is not None)
        return {"swr": s["swr"] + swr, "sw": s["sw"] + sw}
    def merge(self, a, b):
        return {"swr": a["swr"] + b["swr"], "sw": a["sw"] + b["sw"]}
    def finish(self, s):
        return None if s["sw"] == 0 else s["swr"] / s["sw"]
'''

MEDIAN = '''
from drishti_pivot import function, Holistic
import statistics

@function(name="med", kind=Holistic, inputs={"x": "float64"})
class Med:
    def start(self, params):
        return []
    def add(self, s, batch):
        return s + [v for v in batch.list("x") if v is not None]
    def finish(self, s):
        return statistics.median(s) if s else None
'''


def batch(r, w):
    return frames.to_bytes(pa.table({"r": r, "w": w}))


def setup_module():
    pivot_fn._alias()


def test_four_steps_and_split_and_merge_equal_one_pass():
    f = pivot_fn.load(WRET, "WeightedReturn")
    r = [0.01 * (i % 17 - 8) for i in range(1000)]
    w = [1 + i % 13 for i in range(1000)]
    t = frames.read(batch(r, w))
    one = f.finish(f.add(f.start(), pivot_fn.Batch(t, ["r", "w"])))
    a = f.add(f.start(), pivot_fn.Batch(frames.read(batch(r[:400], w[:400])), ["r", "w"]))
    b = f.add(f.start(), pivot_fn.Batch(frames.read(batch(r[400:], w[400:])), ["r", "w"]))
    merged = f.finish(f.merge(a, b))
    assert math.isclose(one, merged, rel_tol=1e-12)
    assert math.isclose(one, math.fsum(x * y for x, y in zip(r, w)) / sum(w), rel_tol=1e-12)


def test_a_holistic_function_is_never_merged():
    f = pivot_fn.load(MEDIAN, "Med")
    s = f.add(f.start(), pivot_fn.Batch(frames.read(frames.to_bytes(pa.table({"x": pa.array([3.0, 1.0, None, 2.0])}))), ["x"]))
    assert f.finish(s) == 2.0
    with pytest.raises(pivot_fn.FunctionError):
        f.merge(s, s)


def test_states_round_trip_exactly():
    s = {"a": 0.1 + 0.2, "n": 3, "inf": math.inf, "xs": [1.5, None], "t": "x"}
    back = pivot_fn.decode_state(pivot_fn.encode_state(s))
    assert back == s
    np = pytest.importorskip("numpy")
    v = pivot_fn.decode_state(pivot_fn.encode_state({"v": np.array([1.0, 2.5])}))
    assert list(v["v"]) == [1.0, 2.5]


@pytest.mark.parametrize("code,why", [
    ("import os", "may import"),
    ("import socket", "may import"),
    ("import subprocess", "may import"),
    ("import ctypes", "may import"),
    ("x = open('/etc/passwd')", "open"),
    ("x = eval('1')", "eval"),
    ("x = __import__('os')", "may import"),
])
def test_restricted_imports_and_builtins(code, why):
    with pytest.raises((ImportError, NameError, pivot_fn.FunctionError)) as e:
        pivot_fn.load(code + "\n" + WRET, "WeightedReturn")
    assert why in str(e.value)


def test_a_class_without_the_decorator_or_a_step_is_refused():
    with pytest.raises(pivot_fn.FunctionError):
        pivot_fn.load("class X:\n    pass\n", "X")
    with pytest.raises(pivot_fn.FunctionError):
        pivot_fn.load(WRET.replace("def merge", "def merged"), "WeightedReturn")


def test_the_worker_handles_frames_in_process():
    w = pivot_fn.Worker()
    h, _ = w.handle({"op": "load", "fn": "abc", "code": WRET, "entry": "WeightedReturn"}, b"")
    assert h["ok"] and h["kind"] == "mergeable"
    _, s = w.handle({"op": "start", "fn": "abc"}, b"")
    body = struct.pack(">I", len(s)) + s + batch([0.1, 0.2], [1.0, 3.0])
    h, s2 = w.handle({"op": "add", "fn": "abc", "inputs": ["r", "w"]}, body)
    assert h["ok"]
    h, _ = w.handle({"op": "finish", "fn": "abc"}, s2)
    assert math.isclose(h["value"], (0.1 + 0.6) / 4)
    h, _ = w.handle({"op": "finish", "fn": "nope"}, s2)
    assert not h["ok"] and h["code"] == "unloaded"


def _frame(header, body=b""):
    out = io.BytesIO()
    pivot_fn.write_frame(out, header, body)
    return out.getvalue()


class _Channel:
    """The supervisor's channel as the worker sees it, in memory: the calls it is given, the results and errors it is sent."""

    class Call:
        def __init__(self, i, body):
            self.id, self.body = i, body

    def __init__(self, bodies):
        self._calls = [self.Call(i + 1, b) for i, b in enumerate(bodies)]
        self.results, self.errors, self.events = {}, {}, []

    def ready(self):
        self.events.append("ready")

    def calls(self):
        return iter(self._calls)

    def running(self, call):
        self.events.append("running" if call else "idle")

    def result(self, i, body):
        self.results[i] = body

    def error(self, i, code, words):
        self.errors[i] = (code, words)


def test_the_worker_serves_the_channels_calls_loading_the_code_each_call_carries_once():
    f1 = {"fn": "f1", "code": WRET, "entry": "WeightedReturn", "inputs": ["r", "w"]}
    bad = {"op": "start", "fn": "f2", "code": "import os\n" + WRET, "entry": "WeightedReturn"}
    w = pivot_fn.Worker()
    ans = io.BytesIO(w.answer(_frame({"op": "start", **f1})))
    h, s = pivot_fn.read_frame(ans)
    assert h["ok"]
    body = struct.pack(">I", len(s)) + s + batch([1.0, 3.0], [1.0, 1.0])
    h, s = pivot_fn.read_frame(io.BytesIO(w.answer(_frame({"op": "add", **f1}, body))))
    assert h["ok"]
    h, _ = pivot_fn.read_frame(io.BytesIO(w.answer(_frame({"op": "finish", "fn": "f1"}, s))))
    assert h["value"] == 2.0
    h, _ = pivot_fn.read_frame(io.BytesIO(w.answer(_frame(bad))))
    assert not h["ok"] and "may import" in h["message"]
    # the loop: ready, one answer a call, a body that is no frame is an error in words and the loop goes on
    ch2 = _Channel([_frame({"op": "ping"}), b"not a frame", _frame({"op": "ping"})])
    assert pivot_fn.Worker().serve(ch2) == 0
    assert ch2.events[0] == "ready" and sorted(ch2.results) == [1, 3]
    assert ch2.errors[2][0] == "ENG-9000" and "failed" in ch2.errors[2][1]
