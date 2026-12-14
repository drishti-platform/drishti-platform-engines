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


"""The worker's arguments: ``--threads``, ``--path`` and ``--host-site`` act before any engine or pyarrow import, in the order the host relies on."""
import json
import os
import subprocess
import sys

import pytest

import wire
from conftest import SDK

BARE = "/usr/bin/python3"


def _has_pyarrow(python: str) -> bool:
    return subprocess.run([python, "-c", "import pyarrow"], capture_output=True).returncode == 0


def _run(python, args, tmp_path, env=None):
    """Runs the worker's ``main`` with ``need`` replaced by a recorder that stops the run: prints sys.path, the thread variables and need()'s answer."""
    out = tmp_path / f"seen-{len(list(tmp_path.glob('seen-*')))}.json"
    code = ("import json, os, sys\n"
            "sys.path[:0] = [%r, %r]\n"
            "from drishti_engine_python import worker\n"
            "real = worker.frames.need\n"
            "seen = {}\n"
            "def need():\n"
            "    seen['need'] = real()\n"
            "    seen['path'] = list(sys.path)\n"
            "    seen['env'] = {k: os.environ.get(k) for k in worker.THREAD_VARIABLES}\n"
            "    return 'stop'\n"
            "worker.frames.need = need\n"
            "rc = worker.main(%r)\n"
            "open(%r, 'w').write(json.dumps(dict(seen, rc=rc)))\n" % (wire.LIB, SDK, ["--engines", "x:Y", *args], str(out)))
    r = subprocess.run([python, "-c", code], capture_output=True, text=True, timeout=60, env=env or dict(os.environ))
    assert r.returncode == 0, r.stderr
    return json.loads(out.read_text())


def test_threads_are_capped_before_any_import(tmp_path):
    env = {k: v for k, v in os.environ.items() if k not in ("OMP_NUM_THREADS", "OPENBLAS_NUM_THREADS", "MKL_NUM_THREADS", "NUMEXPR_NUM_THREADS", "POLARS_MAX_THREADS")}
    seen = _run(sys.executable, ["--threads", "3"], tmp_path, env)
    assert seen["env"] == {name: "3" for name in seen["env"]} and len(seen["env"]) == 5
    assert seen["rc"] == 3                                                 # the recorder stopped the run, as a missing pyarrow does


def test_path_folders_keep_their_order_in_front(tmp_path):
    a, b = tmp_path / "a", tmp_path / "b"
    a.mkdir()
    b.mkdir()
    seen = _run(sys.executable, ["--path", str(a), "--path", str(b)], tmp_path)
    assert seen["path"].index(str(a)) == 0 and seen["path"].index(str(b)) == 1       # the first --path is first, as the framework's worker put them


def test_host_site_comes_after_everything_else(tmp_path):
    seen = _run(sys.executable, ["--host-site"], tmp_path)
    from drishti_engine_python import worker
    folders = worker.host_site_folders()
    path = seen["path"]
    for f in folders:
        assert f in path
    assert path.index(SDK) < min((path.index(f) for f in folders), default=len(path))   # after the package's own folder


def test_pyarrow_only_on_a_path_folder_is_found(tmp_path):
    if not os.path.exists(BARE) or _has_pyarrow(BARE):
        pytest.skip(f"{BARE} is absent or has pyarrow: no bare interpreter to prove the --path order with")
    fake = tmp_path / "lib" / "pyarrow"
    fake.mkdir(parents=True)
    (fake / "__init__.py").write_text("")
    without = _run(BARE, [], tmp_path)
    assert without["need"] is not None and "pyarrow" in without["need"]
    found = _run(BARE, ["--path", str(tmp_path / "lib")], tmp_path)
    assert found["need"] is None                                           # --path is applied before frames.need()


def test_a_worker_on_a_python_without_pyarrow_exits_3_naming_pyarrow(tmp_path):
    if not os.path.exists(BARE) or _has_pyarrow(BARE):
        pytest.skip(f"{BARE} is absent or has pyarrow: no bare interpreter to run the worker with")
    code = ("import sys; sys.path[:0] = [%r, %r]\n"
            "from drishti_engine_python import worker\nsys.exit(worker.main(['--engines', 'x:Y']))" % (wire.LIB, SDK))
    r = subprocess.run([BARE, "-c", code], capture_output=True, text=True, timeout=60)
    assert r.returncode == 3 and "pyarrow" in r.stderr


