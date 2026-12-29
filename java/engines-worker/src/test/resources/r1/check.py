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


"""Compares the engine's answer with Java's sums: ``python check.py answer.json java-sums.txt``."""
import json
import sys

answer = json.load(open(sys.argv[1], encoding="utf-8"))["tables"][0]
names = [c if isinstance(c, str) else c["name"] for c in answer["columns"]]
got = {int(r["SCENARIO"]): float(r["SUM"]) for r in (dict(zip(names, row)) for row in answer["rows"])}
want = {int(s): float(v) for s, v in (line.split() for line in open(sys.argv[2], encoding="utf-8"))}
differ = sorted(s for s in set(got) | set(want) if got.get(s) != want.get(s))
if not want or differ:
    sys.exit(f"{len(differ)} of {len(want)} scenarios differ, first {differ[:5]}")
print(f"{len(want)} scenarios equal")
