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

"""The streaming engine (``streaming`` param, for inputs past the host's threshold) gives the contract's answers: the whole fixture, plus a pivot."""
import pytest

import frameparity as fp
from drishti_engine_python import frame

pytestmark = pytest.mark.polars


def run_streaming(case):
    import polars as pl
    sources = {k: pl.from_arrow(fp.table(v), rechunk=False) for k, v in case["sources"].items()}
    return frame.to_contract_arrow(frame.run(case["plan"], sources, True))


def test_every_supported_case_gives_the_same_answer_when_streamed():
    differ, ran = [], 0
    for c in fp.cases():
        if fp.other_quantile_rule(c["plan"]) or "error" in c:
            continue
        ran += 1
        try:
            d = fp.difference(fp.table(c["expect"]), run_streaming(c), c.get("tol", 1e-12))
        except Exception as e:      # noqa: BLE001 - reported with the case
            d = f"failed: {e}"
        if d:
            differ.append(f"{c['name']}: {d}")
    assert not differ, "\n".join(differ)
    assert ran >= 54, ran


def test_a_pivot_is_collected_eagerly_under_streaming():
    pivots = [c for c in fp.cases() if '"op":"pivot"' in str(c["plan"]).replace("'", '"').replace(" ", "") and "error" not in c]
    assert pivots, "the fixture has pivot cases"
    for c in pivots:
        assert fp.difference(fp.table(c["expect"]), run_streaming(c), c.get("tol", 1e-12)) is None, c["name"]
