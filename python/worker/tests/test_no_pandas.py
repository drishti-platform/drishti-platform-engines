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


"""pyarrow's priming leaves pandas out of the worker, and an engine that wants pandas still gets a working one."""
import subprocess
import sys

import pytest

import wire
from conftest import SDK

pytest.importorskip("pyarrow")

CODE = """
import sys
sys.path[:0] = [%r, %r]
from drishti_engine_python import frames
assert frames.load() is None
frames.prime()
import pyarrow as pa
pa.array([1.5, 2.5]); pa.table({"A": [1, 2]})
assert "pandas" not in sys.modules, "pandas was imported"
try:
    import pandas
except ImportError:
    print("NO-PANDAS-INSTALLED"); raise SystemExit(0)
assert pa.table({"A": [1, 2]}).to_pandas()["A"].tolist() == [1, 2]
print("OK")
""" % (wire.LIB, SDK)


def test_priming_keeps_pandas_out_and_to_pandas_still_works():
    r = subprocess.run([sys.executable, "-c", CODE], capture_output=True, text=True, timeout=120)
    assert r.returncode == 0, r.stderr
    assert r.stdout.strip() in ("OK", "NO-PANDAS-INSTALLED")
