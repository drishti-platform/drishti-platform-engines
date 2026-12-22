#!/usr/bin/env python3
# Copyright (c) 2026 Ashutosh Sinha <ajsinha@gmail.com>. All rights reserved. Drishti Engines. Proprietary: see LICENSE.
"""Every engine descriptor (META-INF/drishti-engine/*.engine.yaml) is strict YAML, as any YAML reader takes it: a plain value holding ': ' is
quoted. The production profile and the kit read the descriptors with a standard reader, not only the engine host's."""
from pathlib import Path

import pytest
import yaml

ROOT = Path(__file__).resolve().parents[1]
DESCRIPTORS = sorted(p for p in ROOT.glob("**/META-INF/drishti-engine/*.engine.yaml") if "target" not in p.parts)


def test_there_are_descriptors():
    assert DESCRIPTORS


@pytest.mark.parametrize("path", DESCRIPTORS, ids=lambda p: p.name)
def test_a_descriptor_is_strict_yaml(path):
    d = yaml.safe_load(path.read_text(encoding="utf-8"))
    assert isinstance(d, dict) and d.get("id") and d.get("version"), path
