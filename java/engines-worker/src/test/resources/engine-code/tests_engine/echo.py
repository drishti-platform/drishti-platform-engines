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

"""Echo: the sum and the count of X for each K, from the input table the host handed over; refuses in words when asked to."""
from drishti_engine_python.contract import ComputeError, Engine, Result


class Echo(Engine):
    kinds = ("total",)
    version = "0.5.0"

    def compute(self, req, inputs, progress):
        if req.param("fail"):
            raise ComputeError("the scope is empty")
        sums, counts = {}, {}
        for row in inputs.table("values").to_pylist():
            sums[row["K"]] = sums.get(row["K"], 0.0) + row["X"]
            counts[row["K"]] = counts.get(row["K"], 0) + 1
        progress.fraction(len(sums), len(sums))
        return Result(rows=[{"KEY": k, "SUM": sums[k], "ROWS": counts[k]} for k in sorted(sums)])
