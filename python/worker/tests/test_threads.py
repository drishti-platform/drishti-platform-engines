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


"""The worker caps the threads of native libraries from python.pool.threads and can see the node Python's own site-packages."""
from pathlib import Path

import wire  # noqa: F401  (the supervisor's channel and guard on the path)
from drishti_engine_python import worker


def test_cap_threads_sets_every_native_library_variable():
    env = {}
    worker.cap_threads(3, env)
    assert env == {name: "3" for name in ("OMP_NUM_THREADS", "OPENBLAS_NUM_THREADS", "MKL_NUM_THREADS", "NUMEXPR_NUM_THREADS", "POLARS_MAX_THREADS")}
    worker.cap_threads(0, env)                                  # never below one
    assert set(env.values()) == {"1"}


def test_host_site_folders_are_real_folders():
    assert all(Path(f).is_dir() for f in worker.host_site_folders())
