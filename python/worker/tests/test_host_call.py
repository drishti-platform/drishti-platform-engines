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

"""ctx.call in fork and warm mode against the wire helper acting as the host."""
import json

import pyarrow as pa
import pytest

import packfixture
import wire
from drishti_engine_python import frames

ENGINE = "drishti_engine_python.function:FunctionEngine"


def _host(tmp_path, mode, on_host):
    path, py = packfixture.write(tmp_path)
    (tmp_path / mode).mkdir(exist_ok=True)
    return wire.Host(tmp_path / mode, ENGINE, mode=mode, extra_path=(py,), extra_args=("--functions", path), on_host=on_host)


@pytest.mark.parametrize("mode", ["fork", "warm"])
def test_the_answer_table_round_trips(tmp_path, mode):
    seen = {}

    def on_host(name, body):
        req = json.loads(body)
        seen.update(name=name, req=req)
        return "", json.dumps({"table": "cb/answer.arrows"}).encode()

    h = _host(tmp_path, mode, on_host)
    try:
        # the host writes its answer where the function will read it: the call's scratch is known from the request id (r1)
        scratch = tmp_path / mode / "r1"
        (scratch / "cb").mkdir(parents=True)
        frames.write_file(pa.table({"A": [1.0, 2.0, 3.0]}), str(scratch / "cb" / "answer.arrows"))
        out = h.run("function", ENGINE, files={"values": frames.to_bytes(pa.table({"PNL": [1.0, 2.0]}))}, function="fnpack/asks-host@1", args={})
        assert "result" in out, out
        assert seen["name"] == "function" and seen["req"]["ref"] == "vector-stats/row-mad@1.0" and seen["req"]["params"] == {"k": 2}
        assert seen["req"]["inputs"] == {"values": "cb/1/in/values.arrows"}
        assert (scratch / seen["req"]["inputs"]["values"]).is_file()
    finally:
        h.close()


@pytest.mark.parametrize("mode", ["fork", "warm"])
def test_an_error_answer_raises_compute_error_with_the_hosts_words(tmp_path, mode):
    h = _host(tmp_path, mode, lambda name, body: ("ENG-3008", b"asha may not call vector-stats/row-mad@1.0"))
    try:
        out = h.run("function", ENGINE, files={"values": frames.to_bytes(pa.table({"PNL": [1.0]}))}, function="fnpack/asks-host@1", args={})
        assert out["error"] == ("PYT-4002", "ENG-3008: asha may not call vector-stats/row-mad@1.0")
    finally:
        h.close()
