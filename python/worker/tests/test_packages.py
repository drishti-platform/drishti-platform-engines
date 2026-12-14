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

"""The package check: version ranges, the missing/wrong/optional cases with their exact words, and never importing the package."""
import json
import os
import subprocess
import sys

import pytest

import packfixture
from drishti_engine_python import packages

CASES = [
    ("1.26.0", ">=1.26", True), ("1.25.9", ">=1.26", False), ("2.0", ">=1.26", True), ("1.26", ">=1.26.0", True),
    ("2.0", "<3,>=1", True), ("3.0.0", "<3,>=1", False), ("0.9", "<3,>=1", False), ("1.2", "!=1.2", False), ("1.3", "!=1.2", True),
    ("1.2.0", "==1.2", True), ("1.2.1", "==1.2.0", False), ("1.26.0rc1", ">=1.26", True), ("2.1.0+cpu", ">=2", True),
    ("15.0.2", ">=15", True), ("14.9", ">=15", False), ("1.0", ">1.0", False), ("1.0.1", ">1.0", True), ("1.0", "<=1.0", True),
    ("1.0", "", True), ("3.13.15", ">=3.10", True),
]


@pytest.mark.parametrize("version,spec,ok", CASES)
def test_satisfies(version, spec, ok):
    assert packages.satisfies(version, spec) is ok


def test_a_clause_without_an_operator_is_refused():
    with pytest.raises(ValueError):
        packages.satisfies("1.0", "1.0")


def _check(manifest):
    return packages.check(manifest)


def _m(requires, functions=None, version_range=""):
    return {"versionRange": version_range, "requires": requires,
            "functions": functions or [{"ref": "p/a@1", "needs": []}, {"ref": "p/b@1", "needs": ["opt"]}]}


def test_a_missing_distribution_gives_the_offline_pip_command():
    got = _check(_m([{"name": "no-such-dist-xyz", "range": ">=1", "optional": False}]))
    words = got["functions"]["p/a@1"]
    assert words == (f"p/a@1 is off: no-such-dist-xyz>=1 is not installed in {sys.executable}; install it: {sys.executable} -m pip install "
                     f"--no-index --find-links <wheel folder> \"no-such-dist-xyz>=1\"")
    assert got["ok"] is False


def test_a_wrong_version_says_what_it_has():
    got = _check(_m([{"name": "pyarrow", "range": ">=9999", "optional": False}]))
    import importlib.metadata as md
    assert f"pyarrow>=9999 is not installed in {sys.executable} (it has {md.version("pyarrow")})" in got["functions"]["p/a@1"]


def test_a_wrong_python_turns_every_function_off():
    got = _check(_m([], version_range=">=99"))
    assert "needs Python >=99" in got["functions"]["p/a@1"] and "needs Python >=99" in got["functions"]["p/b@1"]


def test_optional_turns_off_only_the_functions_that_need_it():
    got = _check(_m([{"name": "no-such-dist-xyz", "range": "", "optional": True}], [{"ref": "p/a@1", "needs": []}, {"ref": "p/b@1", "needs": ["no-such-dist-xyz"]}]))
    assert got["functions"]["p/a@1"] is None and "p/b@1 is off" in got["functions"]["p/b@1"]


def test_the_package_is_never_imported(tmp_path):
    dist = tmp_path / "boom-1.0.dist-info"
    dist.mkdir()
    (dist / "METADATA").write_text("Metadata-Version: 2.1\nName: boom\nVersion: 1.0\n")
    (tmp_path / "boom").mkdir()
    (tmp_path / "boom" / "__init__.py").write_text("raise RuntimeError('imported')\n")
    sys.path.insert(0, str(tmp_path))
    try:
        got = _check(_m([{"name": "boom", "range": ">=1", "optional": False}]))
    finally:
        sys.path.remove(str(tmp_path))
    assert got["ok"] is True


def _run_main(python, path):
    env = {"PATH": os.environ.get("PATH", ""), "PYTHONPATH": os.path.join(os.path.dirname(__file__), "..", "src")}
    r = subprocess.run([python, "-I", "-B", "-c", "import sys; sys.path.insert(0, %r); from drishti_engine_python import packages; sys.exit(packages.main(['--manifest', %r]))"
                        % (env["PYTHONPATH"], path)], capture_output=True, text=True, timeout=60)
    assert r.returncode == 0, r.stderr
    return json.loads(r.stdout)


def test_it_runs_on_a_bare_interpreter_without_pyarrow(tmp_path):
    bare = "/usr/bin/python3"
    if subprocess.run([bare, "-c", "import pyarrow"], capture_output=True).returncode == 0:
        pytest.fail("the bare interpreter has pyarrow: this test needs one without it")
    path, _ = packfixture.write(tmp_path, requires=[{"name": "no-such-dist-xyz", "range": ">=1", "optional": False}])
    got = _run_main(bare, path)
    assert got["ok"] is False and got["python"].startswith("3.")
