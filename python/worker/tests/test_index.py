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


"""index.txt is the one list of the package's files: both hosts extract exactly these, so it is checked against the sources without Maven."""
from pathlib import Path

SRC = Path(__file__).resolve().parents[1] / "src"


def test_the_index_is_the_sorted_python_files_of_the_package():
    found = sorted(p.relative_to(SRC).as_posix() for p in (SRC / "drishti_engine_python").rglob("*.py") if "__pycache__" not in p.parts)
    listed = (SRC / "index.txt").read_text(encoding="utf-8").splitlines()
    assert listed == found
    assert len(set(listed)) == len(listed)
