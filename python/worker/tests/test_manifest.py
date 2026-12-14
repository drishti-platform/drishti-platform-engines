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

"""The manifest's verification in the worker, and a worker started with --functions serving a good function and a bad one."""
import json

import pyarrow as pa
import pytest

import packfixture
import wire
from drishti_engine_python import frames, manifest

ENGINE = "drishti_engine_python.function:FunctionEngine"


def _bad(tmp_path, name, entry, **kw):
    path, py = packfixture.write(tmp_path, [packfixture.fn(name, entry, **kw)])
    return manifest.verify(manifest.load(path), py)


def test_a_good_manifest_verifies(tmp_path):
    path, py = packfixture.write(tmp_path)
    assert set(manifest.verify(manifest.load(path), py).values()) == {None}


def test_each_mismatch_has_its_own_words(tmp_path):
    cases = [
        ("a", "fnpack.nomodule:f", "its module fnpack.nomodule does not import"),
        ("b", "fnpack.ops:nothing", "fnpack.ops has no function nothing"),
        ("c", "fnpack.ops:undecorated", "fnpack.ops:undecorated is not decorated with @function"),
        ("d", "fnpack.ops:mismatch", "says name 'other-name', the manifest says 'd'"),
        ("path-sum", "fnpack.ops:path_sum", "says pure True, the manifest says False"),
    ]
    for i, (name, entry, words) in enumerate(cases):
        sub = tmp_path / str(i)
        sub.mkdir()
        got = _bad(sub, name, entry)
        assert words in got[f"fnpack/{name}@1"], got


def test_a_version_mismatch_names_the_version(tmp_path):
    got = _bad(tmp_path, "path-sum", "fnpack.ops:path_sum", version=2, pure=True)
    assert "says version 1, the manifest says 2" in got["fnpack/path-sum@2"]


def test_a_worker_serves_a_good_function_and_answers_pyt_4002_for_a_bad_one(tmp_path):
    funcs = [packfixture.fn("path-sum", "fnpack.ops:path_sum", pure=True), packfixture.fn("c", "fnpack.ops:undecorated")]
    path, py = packfixture.write(tmp_path, funcs)
    body = frames.to_bytes(pa.table({"PNL": [1.0, 2.0]}))
    for mode in ("warm", "fork"):
        (tmp_path / mode).mkdir(exist_ok=True)
        h = wire.Host(tmp_path / mode, ENGINE, mode=mode, extra_path=(py,), extra_args=("--functions", path))
        try:
            assert h.ready_words()["functions"] == "1/2"
            good = h.run("function", ENGINE, files={"values": body}, function="fnpack/path-sum@1", args={})
            assert "result" in good and good["result"]["files"] == {"result.arrow": "out/result.arrow"}
            bad = h.run("function", ENGINE, files={"values": body}, function="fnpack/c@1", args={})
            assert bad["error"][0] == "PYT-4002" and "is not decorated with @function" in bad["error"][1]
            again = h.run("function", ENGINE, files={"values": body}, function="fnpack/path-sum@1", args={})
            assert "result" in again                                  # the worker stays up
        finally:
            h.close()
