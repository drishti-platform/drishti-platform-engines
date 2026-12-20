#!/usr/bin/env python3
# Copyright (c) 2026 Ashutosh Sinha <ajsinha@gmail.com>. All rights reserved. Drishti Engines. Proprietary: see LICENSE.
"""The capacity engine's planner.yaml is a copy of Drishti's (kernel/drishti-server/src/main/resources/capacity/planner.yaml): the two must say
the same. Runs where a Drishti checkout is found (DRISHTI_HOME, else the sibling folder `drishti`); skips elsewhere. i13: one planner, not two."""
import os
from pathlib import Path

import pytest
import yaml

ROOT = Path(__file__).resolve().parents[1]
ENGINE = ROOT / "java" / "engine-capacity" / "src" / "main" / "resources" / "capacity" / "planner.yaml"
REL = Path("kernel/drishti-server/src/main/resources/capacity/planner.yaml")


def _drishti() -> Path | None:
    for c in (os.environ.get("DRISHTI_HOME"), str(ROOT.parent / "drishti")):
        if c and (Path(c) / REL).is_file():
            return Path(c) / REL
    return None


def test_the_engines_planner_says_what_drishtis_says():
    other = _drishti()
    if other is None:
        pytest.skip("no Drishti checkout (set DRISHTI_HOME)")
    a, b = (yaml.safe_load(p.read_text(encoding="utf-8")) for p in (ENGINE, other))
    assert a == b, "capacity/planner.yaml differs from Drishti's: copy it and re-record with tools/capacity_cases.py"
