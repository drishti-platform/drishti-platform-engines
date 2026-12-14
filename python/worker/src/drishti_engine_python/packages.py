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

"""The package check of a pack's functions: run by the supervisor as a job, ``python -I -B boot.py drishti_engine_python.packages
--manifest FILE``, it prints one JSON line ``{"python", "ok", "functions": {ref: null | words}}``.

It checks the manifest's ``version-range`` against this interpreter and each ``requires`` entry with ``importlib.metadata`` (the installed
distribution's version; the package is never imported). Nothing is installed, ever: the words carry the offline ``pip`` command the
operator can run. It needs no pyarrow, so it runs on any Python 3.10 or later.
"""
from __future__ import annotations

import argparse
import importlib.metadata
import json
import re
import sys

_OPS = ("==", "!=", ">=", "<=", ">", "<")


def _release(version: str) -> tuple[int, ...]:
    """The release numbers of a version: ``1.26.0rc1+local`` is ``(1, 26, 0)``; pre-release and local tags are ignored."""
    nums = []
    for part in version.strip().split("+")[0].split("."):
        m = re.match(r"\d+", part)
        if m is None:
            break
        nums.append(int(m.group()))
        if m.end() != len(part):
            break
    return tuple(nums)


def _cmp(a: tuple[int, ...], b: tuple[int, ...]) -> int:
    n = max(len(a), len(b))
    a = a + (0,) * (n - len(a))
    b = b + (0,) * (n - len(b))
    return (a > b) - (a < b)


def satisfies(version: str, spec: str) -> bool:
    """Whether ``version`` meets ``spec``: ``>=, >, <=, <, ==, !=`` joined by commas (an empty spec is any version). Only the release
    numbers are compared (``1.26.0rc1`` is ``1.26.0``); pre and local tags are ignored."""
    have = _release(version)
    for clause in [c.strip() for c in spec.split(",") if c.strip()]:
        op = next((o for o in _OPS if clause.startswith(o)), None)
        if op is None:
            raise ValueError(f"'{clause}' is not a version clause (use one of {', '.join(_OPS)})")
        want = _release(clause[len(op):])
        c = _cmp(have, want)
        ok = {"==": c == 0, "!=": c != 0, ">=": c >= 0, "<=": c <= 0, ">": c > 0, "<": c < 0}[op]
        if not ok:
            return False
    return True


def _installed(name: str) -> str | None:
    try:
        return importlib.metadata.version(name)
    except importlib.metadata.PackageNotFoundError:
        return None


def check(manifest: dict) -> dict:
    """The answer for ``manifest``."""
    py = ".".join(str(x) for x in sys.version_info[:3])
    refs = [f["ref"] for f in manifest.get("functions", [])]
    off: dict[str, str] = {}
    vr = manifest.get("versionRange") or ""
    if vr and not satisfies(py, vr):
        for r in refs:
            off[r] = f"{r} is off: it needs Python {vr} and {sys.executable} is {py}"
    for req in manifest.get("requires", []):
        name, rng = req["name"], req.get("range") or ""
        have = _installed(name)
        ok = have is not None and satisfies(have, rng)
        if ok:
            continue
        spec = f"{name}{rng}"
        state = "is not installed in " + sys.executable if have is None else f"is not installed in {sys.executable} (it has {have})"
        for f in manifest.get("functions", []):
            if req.get("optional") and name not in (f.get("needs") or []):
                continue
            off.setdefault(f["ref"], f"{f['ref']} is off: {spec} {state}; install it: {sys.executable} -m pip install --no-index "
                                     f"--find-links <wheel folder> \"{spec}\"")
    return {"python": py, "ok": not off, "functions": {r: off.get(r) for r in refs}}


def main(argv=None) -> int:
    p = argparse.ArgumentParser(prog="drishti_engine_python.packages")
    p.add_argument("--manifest", required=True)
    args = p.parse_args(argv)
    with open(args.manifest, "r", encoding="utf-8") as f:
        manifest = json.load(f)
    sys.stdout.write(json.dumps(check(manifest), sort_keys=True, separators=(",", ":")) + "\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
