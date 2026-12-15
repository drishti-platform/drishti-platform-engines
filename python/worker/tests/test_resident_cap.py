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


@pytest.mark.skipif(os.name == "nt", reason="fork mode is POSIX only")
def test_a_functions_own_memory_is_the_limit_of_its_call_never_above_the_pools(tmp_path):
    w = wire.Host(tmp_path, FAULTS, mode="fork", memory=256 << 20)
    try:
        own = w.run("memory", FAULTS, bytes=150 << 20, **{"memory-bytes": 64 << 20})
        assert own["error"] == ("PYT-2072", "resident memory above the limit of 64 MB")
        assert "result" in w.run("memory", FAULTS, bytes=100 << 20)                       # the same call without its own limit: the pool's 256 MB holds
        higher = w.run("memory", FAULTS, bytes=400 << 20, **{"memory-bytes": 1 << 30})    # an own limit above the pool's changes nothing
        assert higher["error"] == ("PYT-2072", "resident memory above the limit of 256 MB")
    finally:
        w.close()


def test_a_warm_worker_over_a_functions_own_memory_exits_86(tmp_path):
    w = wire.Host(tmp_path, FAULTS, mode="warm", memory=512 << 20)
    try:
        assert "result" in w.run("memory", FAULTS, bytes=20 << 20, **{"memory-bytes": 400 << 20})
        out = w.run("memory", FAULTS, bytes=150 << 20, **{"memory-bytes": 100 << 20})
        assert out.get("eof") is True
        assert w.p.wait(timeout=10) == 86
    finally:
        w.close()
