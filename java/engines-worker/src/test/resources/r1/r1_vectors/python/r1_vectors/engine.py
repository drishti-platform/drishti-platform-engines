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



"""The sum, scenario by scenario, of every P&L vector the caller sees, read through the SDK's reader. Nothing else."""
from drishti_engine_python.contract import Engine, Result


class VectorSum(Engine):
    kinds = ("total",)
    version = "0.1.0"

    def compute(self, req, inputs, progress):
        path = inputs.vectors("paths", "PNL").sum()
        return Result(rows=[{"SCENARIO": s, "SUM": float(v)} for s, v in enumerate(path)])
