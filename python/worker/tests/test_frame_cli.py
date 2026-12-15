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

"""frame_cli answers the engine's own file bytes and prints the timing line."""
import json
import subprocess
import sys

import pytest

import frameparity as fp
from drishti_engine_python import frame, frames
from conftest import SDK

pytestmark = pytest.mark.polars


@pytest.mark.parametrize("name", ["group_by: groups in order of first appearance", "inner join: left order", "sort by two keys"])
def test_the_cli_writes_the_bytes_the_engine_writes(tmp_path, name):
    pa = frames.pa
    c = next(c for c in fp.cases() if c["name"].startswith(name))
    plan = tmp_path / "plan.json"
    plan.write_text(json.dumps(c["plan"]))
    args = []
    sources = {}
    for n, f in c["sources"].items():
        p = tmp_path / f"{n}.arrow"
        t = fp.table(f)
        with pa.OSFile(str(p), "wb") as sink, pa.ipc.new_file(sink, t.schema) as w:
            w.write_table(t)
        args += ["--source", f"{n}={p}"]
        import polars as pl
        sources[n] = pl.from_arrow(t, rechunk=False)
    out = tmp_path / "out.arrow"
    r = subprocess.run([sys.executable, "-I", "-B", "-c", f"import sys; sys.path.insert(0, {SDK!r}); from drishti_engine_python.frame_cli import main; sys.exit(main())",
                        "--plan", str(plan), *args, "--out", str(out)], capture_output=True, text=True, timeout=120)
    assert r.returncode == 0, r.stderr
    line = json.loads(r.stdout.strip().splitlines()[-1])
    assert set(line) == {"collect_ms", "write_ms", "rows"} and line["rows"] == fp.table(c["expect"]).num_rows
    frame.bind()
    mine = tmp_path / "mine.arrow"
    frames.write_ipc_file(frame.to_contract_arrow(frame.run(c["plan"], sources)), str(mine), one_batch=True)
    assert out.read_bytes() == mine.read_bytes()
