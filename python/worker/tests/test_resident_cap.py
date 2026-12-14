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

"""The memory limit is resident private memory (M8 Z1): a fork child over it is killed by the worker's parent and answers PYT-2072 in words;
a warm worker over it exits 86; a mapped file far larger than the limit is no memory."""
import os

import pytest

import wire

FAULTS = "fault_engines.faults:FaultEngine"


@pytest.mark.skipif(os.name == "nt", reason="fork mode is POSIX only")
def test_a_fork_child_over_the_limit_answers_pyt_2072_in_words(tmp_path):
    w = wire.Host(tmp_path, FAULTS, mode="fork", memory=128 << 20)
    try:
        assert w.ready_words()["cgroup"] in ("yes", "no")
        out = w.run("memory", FAULTS, bytes=300 << 20)
        assert out["error"] == ("PYT-2072", "resident memory above the limit of 128 MB")
        again = w.run("who", FAULTS)
        assert "result" in again                                   # the worker lives on
    finally:
        w.close()


def test_a_warm_worker_over_the_limit_exits_86(tmp_path):
    w = wire.Host(tmp_path, FAULTS, mode="warm", memory=128 << 20)
    try:
        out = w.run("memory", FAULTS, bytes=300 << 20)
        assert out.get("eof") is True
        assert w.p.wait(timeout=10) == 86
    finally:
        w.close()
