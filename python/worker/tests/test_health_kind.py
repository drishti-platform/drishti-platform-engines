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

"""The worker's health call kind: the engine's own verdict, UP when it has none, DOWN when its check fails."""
from __future__ import annotations

import os

import pytest

import wire
from drishti_engine_python import contract

ENGINES = "fault_engines.health:Plain,fault_engines.health:Degraded,fault_engines.health:Broken"
MODES = ["warm"] + ([] if os.name == "nt" else ["fork"])


def test_health_of_reads_the_engine_and_never_raises():
    from fault_engines import health
    assert contract.health_of(health.Plain()) == ("UP", [])
    assert contract.health_of(health.Degraded()) == ("DEGRADED", ["the reference table is 2 days old"])
    state, reasons = contract.health_of(health.Broken())
    assert state == "DOWN" and "health() failed" in reasons[0] and "boom" not in reasons[0]


def test_a_health_answering_something_else_is_down_in_words():
    class Odd(contract.Engine):
        def health(self):
            return "FINE", []
    state, reasons = contract.health_of(Odd())
    assert state == "DOWN" and "FINE" in reasons[0]


@pytest.mark.parametrize("mode", MODES)
def test_the_worker_answers_the_health_kind_without_computing(mode, tmp_path):
    w = wire.Host(tmp_path, ENGINES, mode=mode)
    try:
        w.ready_words()
        got = {e: w.run("health", e)["result"]["meta"] for e in ENGINES.split(",")}
        assert got["fault_engines.health:Plain"] == {"state": "UP", "reasons": []}
        assert got["fault_engines.health:Degraded"] == {"state": "DEGRADED", "reasons": ["the reference table is 2 days old"]}
        assert got["fault_engines.health:Broken"]["state"] == "DOWN"
    finally:
        w.close()
