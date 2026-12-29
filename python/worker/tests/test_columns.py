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

"""The one columnar reader (``inputs.columns`` and ``inputs.vectors``): the same answers over a written file and over a lease, no copy where
it says so, and refusals in words."""
import os
import struct

import numpy as np
import pyarrow as pa
import pytest

from drishti_engine_python import ComputeError, frames
from drishti_engine_python.contract import Inputs


def _lease(path, kind="ARROW_FILE", **more):
    return {"kind": kind, "offset": 0, "rows": 0, "width": 0, "from": -1, "to": -1, "index": None, "whole": True, **more}


def _leased(tmp_path, paths, leases):
    fds = {name: os.open(paths[name], os.O_RDONLY) for name in leases}
    return Inputs(str(tmp_path), {}, leases, fds)


def _written(tmp_path, table, name="x", **kw):
    (tmp_path / "in").mkdir(exist_ok=True)
    frames.write_file(table, tmp_path / "in" / f"{name}.arrows")
    return Inputs(str(tmp_path), {name: f"in/{name}.arrows"}, **kw)


def _hot(tmp_path):
    """A file laid out as the host's hot day: ids, n: numbers (NaN is empty), t: texts, a v: vector column with its l: lengths."""
    values = pa.array([1.0, 2.0, 3.0, 4.0, 0.0, 0.0], pa.float64())
    t = pa.table({"$id": pa.array(["a", "b", "c"]), "n:AMOUNT": pa.array([1.5, float("nan"), 3.5]), "n:QTY": pa.array([1.0, 2.0, 3.0]),
                  "t:DAY": pa.array(["2026-01-02", None, "2026-01-01"]), "v:PNL": pa.FixedSizeListArray.from_arrays(values, 2),
                  "l:PNL": pa.array([2, 2, -1], pa.int32())})
    path = tmp_path / "hot.arrow"
    frames.write_ipc_file(t, path, one_batch=True)
    return path


FIELDS = {"ID": "$id", "AMOUNT": "n:AMOUNT", "QTY": "n:QTY", "DAY": "t:DAY", "PNL": "v:PNL"}
TABLE = pa.table({"ID": ["a", "b", "c"], "AMOUNT": pa.array([1.5, None, 3.5]), "QTY": pa.array([1, 2, 3], pa.int64()),
                  "DAY": pa.array(["2026-01-02", None, "2026-01-01"])})


@pytest.fixture(params=["written", "leased"])
def cols(request, tmp_path):
    if request.param == "written":
        inputs = _written(tmp_path, TABLE)
    else:
        path = _hot(tmp_path)
        inputs = _leased(tmp_path, {"x": path}, {"x": _lease(path, fields=FIELDS, types={"QTY": "integer"})})
    yield inputs.columns("x")
    inputs.close()


def test_a_written_and_a_leased_input_give_the_same_rows(cols):
    assert cols.rows == 3
    assert cols.records(["ID", "AMOUNT", "QTY", "DAY"]) == [("a", 1.5, 1, "2026-01-02"), ("b", None, 2, None), ("c", 3.5, 3, "2026-01-01")]
    assert cols.texts("DAY") == ["2026-01-02", None, "2026-01-01"]
    assert cols.dicts(["ID", "QTY"])[0] == {"ID": "a", "QTY": 1}
    codes, values = cols.codes("DAY")
    assert codes.tolist() == [0, -1, 1] and values == ["2026-01-02", "2026-01-01"]


def test_empty_cells_are_refused_in_words_unless_told_what_they_count_as(cols):
    with pytest.raises(ComputeError, match="AMOUNT.*1 empty cells"):
        cols.numpy("AMOUNT")
    assert cols.numpy("AMOUNT", empty=0.0).tolist() == [1.5, 0.0, 3.5]
    view = cols.numpy("QTY")
    assert view.tolist() == [1, 2, 3]
    with pytest.raises(ValueError):
        view[0] = 9
    with pytest.raises(ComputeError, match="not numbers"):
        cols.numpy("DAY")
    with pytest.raises(ComputeError, match="no column 'NOPE'"):
        cols.arrow("NOPE")


def test_where_keeps_matching_rows_in_file_order_and_none_matches_empty_cells(cols):
    assert cols.where("DAY", ["2026-01-01", None]).texts("ID") == ["b", "c"]
    assert cols.where("DAY", "2026-01-02").rows == 1
    assert cols.where("ID", ["a", "b", "c"]) is cols


def test_a_column_the_host_supplies_reads_as_the_written_one(tmp_path):
    written = _written(tmp_path, pa.table({"ID": ["a", "b", "c"], "business_date": ["2026-01-02"] * 3}))
    path = _hot(tmp_path)
    leased = _leased(tmp_path, {"x": path}, {"x": _lease(path, fields={"ID": "$id", "business_date": "c:business_date"},
                                                          constants={"business_date": "2026-01-02"})})
    for cols in (written.columns("x"), leased.columns("x")):
        assert cols.names == ["ID", "business_date"]
        assert cols.records() == [("a", "2026-01-02"), ("b", "2026-01-02"), ("c", "2026-01-02")]
        assert cols.where("business_date", "2026-01-02") is cols
        assert cols.where("business_date", ["2026-01-03", None]).rows == 0
        assert cols.where("ID", ["b"]).texts("business_date") == ["2026-01-02"]
        codes, values = cols.codes("business_date")
        assert codes.tolist() == [0, 0, 0] and values == ["2026-01-02"]
    written.close()
    leased.close()


def test_three_dates_leased_read_as_the_written_rows(tmp_path):
    days = ["2026-01-01", "2026-01-02", "2026-01-03"]
    leases, paths, ids, amounts, dates, matrix, lengths = {}, {}, [], [], [], [], []
    for n, (day, width) in enumerate(zip(days, (2, 3, 1))):        # the widths differ from date to date
        rows = [[10.0 * n + r + s / 7 for s in range(width)] for r in range(2)]
        t = pa.table({"$id": [f"{day}-a", f"{day}-b"], "n:AMOUNT": pa.array([n + 0.1, float("nan")]),
                      "v:PNL": pa.FixedSizeListArray.from_arrays(pa.array([v for row in rows for v in row], pa.float64()), width),
                      "l:PNL": pa.array([width, width], pa.int32())})
        key = "x" if n == 0 else f"x#{n}"
        paths[key] = tmp_path / f"d{n}.arrow"
        frames.write_ipc_file(t, paths[key], one_batch=True)
        leases[key] = _lease(paths[key], fields={"ID": "$id", "AMOUNT": "n:AMOUNT", "business_date": "c:business_date", "PNL": "v:PNL"},
                             constants={"business_date": day})
        ids += [f"{day}-a", f"{day}-b"]
        amounts += [n + 0.1, None]
        dates += [day, day]
        matrix += [row + [0.0] * (3 - width) for row in rows]
        lengths += [width, width]
    leases["x"]["parts"] = 2
    inputs = _leased(tmp_path, paths, leases)
    assert inputs.names() == ["x"]
    cols = inputs.columns("x")
    assert cols.records(["ID", "AMOUNT", "business_date"]) == list(zip(ids, amounts, dates))
    assert cols.where("business_date", days[1]).texts("ID") == ids[2:4]
    codes, values = cols.where("business_date", days[2]).codes("business_date")
    assert codes.tolist() == [0, 0] and values == [days[2]]
    v = inputs.vectors("x", "PNL")
    assert (v.rows, v.width) == (6, 3) and v.ids() == ids and v.lengths().tolist() == lengths
    assert np.array_equal(v.numpy(), np.array(matrix))
    assert np.array_equal(v.sum(), np.array(matrix).sum(axis=0))
    inputs.close()


def test_records_is_bounded_by_the_pool_limit(tmp_path):
    inputs = _written(tmp_path, TABLE, max_rows=2)
    with pytest.raises(ComputeError, match="max-input-rows"):
        inputs.columns("x").records()
    assert inputs.columns("x").where("ID", ["a"]).records(["ID"]) == [("a",)]
    inputs.close()


def test_a_leased_number_column_is_not_copied(tmp_path):
    n = 1_000_000
    t = pa.table({"$id": pa.array(["x"] * n), "n:V": pa.array(np.arange(n, dtype="float64"))})
    path = tmp_path / "big.arrow"
    frames.write_ipc_file(t, path, one_batch=True)
    inputs = _leased(tmp_path, {"x": path}, {"x": _lease(path, fields={"V": "n:V"})})
    before = pa.total_allocated_bytes()
    view = inputs.columns("x").numpy("V")
    assert view.sum() == float(n) * (n - 1) / 2 and pa.total_allocated_bytes() - before < 1 << 20
    inputs.close()


def test_leased_vectors_are_the_files_matrix(tmp_path):
    path = _hot(tmp_path)
    inputs = _leased(tmp_path, {"x": path}, {"x": _lease(path, fields=FIELDS)})
    v = inputs.vectors("x", "PNL")
    assert (v.rows, v.width, v.dtype) == (3, 2, "float64")
    assert v.numpy().tolist() == [[1.0, 2.0], [3.0, 4.0], [0.0, 0.0]] and v.lengths().tolist() == [2, 2, -1]
    assert v.ids() == ["a", "b", "c"] and v.sum().tolist() == [4.0, 6.0] and v.sum(rows=[1]).tolist() == [3.0, 4.0]
    with pytest.raises(ComputeError, match="no vector column 'DAY'"):
        inputs.vectors("x", "DAY")
    inputs.close()


@pytest.mark.parametrize("kind,code,dtype", [("MATRIX_FLOAT64", "d", "float64"), ("MATRIX_FLOAT32", "f", "float32")])
def test_a_written_matrix_keeps_the_width_of_its_numbers(tmp_path, kind, code, dtype):
    inputs = _written(tmp_path, pa.table({"ID": ["a", "b"]}), name="x")
    matrix = tmp_path / "in" / "x.matrix"
    matrix.write_bytes(struct.pack(f"<4{code}", 1, 2, 3, 0))
    (tmp_path / "in" / "x.len").write_bytes(struct.pack("<2i", 2, 1))
    lease = _lease(matrix, kind, rows=2, width=2, vector="PNL", lengths="in/x.len", idColumn="ID")
    fds = {"x#vector": os.open(matrix, os.O_RDONLY)}
    inputs = Inputs(str(tmp_path), {"x": "in/x.arrows"}, {"x#vector": lease}, fds)
    assert inputs.names() == ["x"]
    v = inputs.vectors("x", "PNL")
    assert v.dtype == dtype and v.numpy().tolist() == [[1.0, 2.0], [3.0, 0.0]] and v.lengths().tolist() == [2, 1]
    assert v.ids() == ["a", "b"] and v.sum().tolist() == [4.0, 2.0] and v.sum().dtype == np.float64
    inputs.close()


def test_a_matrix_of_no_rows_needs_no_map(tmp_path):
    inputs = _written(tmp_path, pa.table({"ID": pa.array([], pa.string())}))
    matrix = tmp_path / "in" / "x.matrix"
    matrix.write_bytes(b"")
    (tmp_path / "in" / "x.len").write_bytes(b"")
    lease = _lease(matrix, "MATRIX_FLOAT64", rows=0, width=1, vector="PNL", lengths="in/x.len", idColumn="ID")
    inputs = Inputs(str(tmp_path), {"x": "in/x.arrows"}, {"x#vector": lease}, {"x#vector": os.open(matrix, os.O_RDONLY)})
    v = inputs.vectors("x", "PNL")
    assert v.rows == 0 and v.numpy().shape == (0, 1) and v.sum().tolist() == [0.0]
    inputs.close()


def test_a_closed_lease_is_not_read_again(tmp_path):
    path = _hot(tmp_path)
    inputs = _leased(tmp_path, {"x": path}, {"x": _lease(path, fields=FIELDS)})
    inputs.columns("x")
    inputs.close()
    with pytest.raises(ComputeError, match="was not opened"):
        inputs.columns("x")
