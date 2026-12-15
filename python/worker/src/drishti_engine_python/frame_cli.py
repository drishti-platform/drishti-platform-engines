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

"""A plan run on files, in process, with the time of the collect and of the write told apart: the benchmark's way to measure the frame engine
without the hop to a worker (docs/admin/BENCHMARK.md, "Frame engines"). Not a product command.

    python -I -B boot.py drishti_engine_python.frame_cli --plan FILE --source NAME=FILE ... --out FILE [--streaming]

It prints one JSON line: ``{"collect_ms": .., "write_ms": .., "rows": ..}``. The sources are Arrow IPC files (or streams); the answer is the
engine's own: one record batch in an Arrow IPC file."""
from __future__ import annotations

import argparse
import json
import sys
import time

from . import frame, frames


def read_source(path: str):
    pa = frames.pa
    try:
        return pa.ipc.open_file(pa.memory_map(path)).read_all()
    except pa.ArrowInvalid:
        return frames.read(path)


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="frame_cli")
    ap.add_argument("--plan", required=True)
    ap.add_argument("--source", action="append", default=[], metavar="NAME=FILE")
    ap.add_argument("--out", required=True)
    ap.add_argument("--streaming", action="store_true")
    a = ap.parse_args(argv)
    frame.bind()
    pl = frame.fe.pl
    plan = json.load(open(a.plan, encoding="utf-8"))
    sources = {}
    for s in a.source:
        name, _, path = s.partition("=")
        sources[name] = pl.from_arrow(read_source(path), rechunk=False)
    t0 = time.perf_counter()
    df = frame.run(plan, sources, a.streaming)
    t1 = time.perf_counter()
    frames.write_ipc_file(frame.to_contract_arrow(df), a.out, one_batch=True)
    t2 = time.perf_counter()
    print(json.dumps({"collect_ms": round((t1 - t0) * 1000, 3), "write_ms": round((t2 - t1) * 1000, 3), "rows": df.height}))
    return 0


if __name__ == "__main__":
    sys.exit(main())
