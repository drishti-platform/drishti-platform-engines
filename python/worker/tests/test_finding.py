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


"""A data quality finding for ``Result.meta["findings"]``: the shape the shell reads (engine API 0.1.12), keys cut to 20, kind and rule required."""
from __future__ import annotations

import pytest

from drishti_engine_python import contract


def test_a_finding_has_the_shape_the_shell_reads():
    f = contract.finding("netting-set", "2026-12-24", "intake", 120, 3, "3 of 120 cannot be used", [f"NS-{i}" for i in range(30)], on_fail="hold")
    assert set(f) == {"kind", "date", "rule", "onFail", "checked", "failing", "words", "sampleKeys"}
    assert f["onFail"] == "hold" and f["checked"] == 120 and f["failing"] == 3
    assert len(f["sampleKeys"]) == 20


def test_on_fail_is_warn_unless_hold_and_kind_and_rule_are_required():
    assert contract.finding("k", "2026-12-24", "r", 1, 0, on_fail="stop")["onFail"] == "warn"
    with pytest.raises(contract.ComputeError):
        contract.finding("", "2026-12-24", "r", 1, 0)
