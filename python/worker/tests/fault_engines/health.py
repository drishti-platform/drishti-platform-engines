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

"""Engines that answer the shell's health call: one without health(), one DEGRADED, one that raises."""
from drishti_engine_python.contract import Engine, Result


class Plain(Engine):
    kinds = ("noop",)

    def compute(self, req, inputs, progress):
        return Result()


class Degraded(Plain):
    def health(self):
        return "DEGRADED", ["the reference table is 2 days old"]


class Broken(Plain):
    def health(self):
        raise RuntimeError("boom")
