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

"""The hand-over of a float64 column into Polars copies nothing: a mapped file far larger than the growth of the process's private memory."""
import numpy as np
import pytest

import wire  # noqa: F401  (puts the supervisor's guard on the path)
import guard
from drishti_engine_python import frames

pytestmark = pytest.mark.polars

MB = 1 << 20


def test_a_mapped_float64_table_is_summed_in_polars_without_a_copy(tmp_path):
    import polars as pl
    pa = frames.pa
    n = 50 * MB                                            # 400 MB of float64
    path = tmp_path / "big.arrow"
    with pa.OSFile(str(path), "wb") as sink, pa.ipc.new_file(sink, pa.schema([("x", pa.float64())])) as w:
        for i in range(0, n, 5 * MB):
            w.write_batch(pa.RecordBatch.from_arrays([pa.array(np.arange(i, i + 5 * MB, dtype="<f8"))], names=["x"]))
    before = guard.resident_private_bytes()
    t = pa.ipc.open_file(pa.memory_map(str(path))).read_all()
    df = pl.from_arrow(t, rechunk=False)
    total = df.select(pl.col("x").sum()).item()
    grown = guard.resident_private_bytes() - before
    assert total == float(n) * (n - 1) / 2                 # exact: the sum of 0..n-1 fits a double's integers here
    assert grown < 16 * MB, f"the private memory grew by {grown / MB:.1f} MB"


def test_a_text_column_is_reported_not_limited(tmp_path):
    import polars as pl
    pa = frames.pa
    path = tmp_path / "text.arrow"
    t = pa.table({"s": pa.array(["x" * 50] * (1 * MB))})
    with pa.OSFile(str(path), "wb") as sink, pa.ipc.new_file(sink, t.schema) as w:
        w.write_table(t)
    before = guard.resident_private_bytes()
    df = pl.from_arrow(pa.ipc.open_file(pa.memory_map(str(path))).read_all(), rechunk=False)
    assert df.height == 1 * MB
    print(f"a 50 MB utf8 column: the private memory grew by {(guard.resident_private_bytes() - before) / MB:.1f} MB")      # documented, not limited
