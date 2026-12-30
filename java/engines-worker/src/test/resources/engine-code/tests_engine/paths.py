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


"""Paths: the sum of each book's P&L vectors through the SDK's reader, and whether the input arrived as a lease (the host's file) or written."""
from drishti_engine_python.contract import Engine, Result


class Paths(Engine):
    kinds = ("paths",)
    version = "0.7.0"

    def compute(self, req, inputs, progress):
        vectors = inputs.vectors("paths", "PNL")
        books = inputs.columns("paths").texts("BOOK")
        leased = int(inputs.is_mapped("paths"))
        rows = []
        for book in sorted(set(books)):
            mine = [i for i, b in enumerate(books) if b == book]
            path, lengths = vectors.sum(mine), int(sum(vectors.lengths()[mine]))
            rows.extend({"BOOK": book, "SCENARIO": s, "SUM": float(v), "LENGTHS": lengths, "LEASED": leased} for s, v in enumerate(path))
        return Result(rows=rows)
