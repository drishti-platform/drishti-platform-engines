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

"""Every case of the parity fixture through the translator, in process: the Polars engine must give the Java engine's answers."""
import pytest

import frameparity as fp
from drishti_engine_python import frame

pytestmark = pytest.mark.polars


def run_case(case):
    import polars as pl
    sources = {k: pl.from_arrow(fp.table(v), rechunk=False) for k, v in case["sources"].items()}
    return frame.to_contract_arrow(frame.run(case["plan"], sources))


def test_every_supported_case_gives_the_contracts_answer():
    differ, ran, unsupported, build_time = [], 0, [], 0
    for c in fp.cases():
        if fp.other_quantile_rule(c["plan"]):
            unsupported.append(c["name"])
            continue
        if "error" in c:
            build_time += 0 if any(p in c["error"] for p in fp.RUNTIME) else 1
            continue
        ran += 1
        try:
            d = fp.difference(fp.table(c["expect"]), run_case(c), c.get("tol", 1e-12))
        except Exception as e:      # noqa: BLE001 - reported with the case
            d = f"failed: {e}"
        if d:
            differ.append(f"{c['name']}: {d}")
    assert not differ, "\n".join(differ)
    assert ran >= 54, ran
    assert len(unsupported) <= 5, f"the translator leaves {len(unsupported)} cases unsupported (stop rule 4): {unsupported}"
    assert build_time >= 10      # the build-time refusals are the Java side's (Plan.check), counted so they stay in view


def test_the_unsupported_cases_are_named():
    names = [c["name"] for c in fp.cases() if fp.other_quantile_rule(c["plan"])]
    assert names and all("quantile" in n or "R" in n for n in names), names
