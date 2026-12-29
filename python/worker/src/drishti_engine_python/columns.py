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

"""The one columnar reader of the python SDK: :class:`Columns` (``inputs.columns(name)``) and :class:`Vectors`
(``inputs.vectors(name, column)``). Both work the same on a table file the host wrote and on a file the host leases (mapped, read in place):
an engine never sees which. Views are read-only; only :meth:`Columns.where` (the rows kept) and :meth:`Columns.records` copy.

Needs pyarrow; ``numpy`` only for :meth:`Columns.numpy`, :meth:`Columns.codes` and the matrix calls of :class:`Vectors`. It can be imported
outside a worker (a module's tests and CLI) from the pinned SDK."""
from __future__ import annotations

from . import frames
from .contract import ComputeError


def _pc():
    import pyarrow.compute as pc  # noqa: WPS433 (imported on first use, as pyarrow itself)
    return pc


def _numpy():
    try:
        import numpy
    except ImportError:
        raise ComputeError("this call needs numpy, which is not in the worker's interpreter") from None
    return numpy


def _nan_as_null(a):
    """A leased number column holds NaN for an empty cell; give it the validity bitmap a written file has. The numbers are not copied."""
    pa, pc = frames.pa, _pc()
    mask = pc.is_nan(a)
    if not pc.any(mask).as_py():
        return a
    if a.offset:                                                   # a slice: the bitmap would not line up, copy this column only
        return pc.if_else(mask, pa.scalar(None, a.type), a)
    valid = pc.invert(mask)
    return pa.Array.from_buffers(a.type, len(a), [valid.buffers()[1], a.buffers()[1]])


class Columns:
    """The columns of one input, in file order. Made by ``inputs.columns(name)``."""

    def __init__(self, table, max_rows: int | None = None, name: str = "", nan_empty: bool = False):
        self._table = table
        self._max_rows = max_rows
        self._name = name
        self._nan_empty = nan_empty                                 # a leased file: NaN is an empty number
        self._cache: dict = {}

    @property
    def rows(self) -> int:
        return self._table.num_rows

    @property
    def names(self) -> list[str]:
        return list(self._table.column_names)

    def _column(self, c: str):
        if c not in self._table.column_names:
            raise ComputeError(f"input '{self._name}' has no column '{c}' (columns: {', '.join(self.names)})")
        return self._table.column(c)

    def arrow(self, c: str) -> "frames.pa.Array":
        """The column as one pyarrow array: no copy for a file of one batch (a leased file, or up to 65,536 written rows)."""
        a = self._cache.get(c)
        if a is None:
            col = self._column(c)
            a = col.chunk(0) if col.num_chunks == 1 else col.combine_chunks()
            if self._nan_empty and frames.pa.types.is_floating(a.type):
                a = _nan_as_null(a)
            self._cache[c] = a
        return a

    def numpy(self, c: str, empty: float | None = None):
        """A read-only numpy view of a number column. A column with empty cells is refused unless ``empty`` says what to put there
        (which copies the column)."""
        np = _numpy()
        a = self.arrow(c)
        if not (frames.pa.types.is_integer(a.type) or frames.pa.types.is_floating(a.type)):
            raise ComputeError(f"column '{c}' of input '{self._name}' is {a.type}, not numbers")
        if a.null_count:
            if empty is None:
                raise ComputeError(f"column '{c}' of input '{self._name}' has {a.null_count} empty cells; say what they count as with empty=")
            a = a.fill_null(empty)
        out = a.to_numpy(zero_copy_only=True) if len(a) else np.empty(0, dtype=a.type.to_pandas_dtype())
        out.flags.writeable = False
        return out

    def texts(self, c: str) -> list:
        """A list of the column's cells (str or None), for results small enough to hold."""
        return self.arrow(c).to_pylist()

    def codes(self, c: str):
        """``(codes, values)``: int32 codes a row (-1 for an empty cell) and the distinct values, in order of first appearance."""
        pa, pc = frames.pa, _pc()
        a = self.arrow(c)
        if pa.types.is_dictionary(a.type):
            a = a.cast(a.type.value_type)                            # only the values the rows hold, as a written column gives
        d = pc.dictionary_encode(a)
        codes = d.indices.cast(pa.int32()).fill_null(-1)
        out = codes.to_numpy(zero_copy_only=True) if len(codes) else _numpy().empty(0, dtype="int32")
        out.flags.writeable = False
        return out, d.dictionary.to_pylist()

    def where(self, column: str, value) -> "Columns":
        """The rows where ``column`` equals ``value``, or is one of ``value`` (a list or tuple; ``None`` in it keeps empty cells). Copies
        the kept rows only; when every row is kept, nothing is copied."""
        pa, pc = frames.pa, _pc()
        a = self.arrow(column)
        values = list(value) if isinstance(value, (list, tuple, set)) else [value]
        coded = pa.types.is_dictionary(a.type)                       # a column the host supplies as one value
        try:
            mask = pc.is_in(a.dictionary if coded else a, value_set=pa.array(values, type=a.type.value_type if coded else a.type), skip_nulls=False)
            if coded:
                mask = mask.take(a.indices)
        except (pa.ArrowInvalid, pa.ArrowTypeError, pa.ArrowNotImplementedError) as e:
            raise ComputeError(f"column '{column}' of input '{self._name}' cannot be compared with {values!r} ({e})") from None
        if pc.all(mask, min_count=0).as_py():
            return self
        return Columns(self._table.filter(mask), self._max_rows, self._name, self._nan_empty)

    def records(self, columns: list | None = None) -> list[tuple]:
        """The rows as tuples of ``columns`` (every column when None), in file order, for small tables: refused above the pool's
        ``max-input-rows``."""
        if self._max_rows is not None and self.rows > self._max_rows:
            raise ComputeError(f"input '{self._name}' has {self.rows} rows; records() takes at most {self._max_rows} (option max-input-rows): "
                               "filter it with where() or read its columns")
        names = self.names if columns is None else list(columns)
        cells = [self.arrow(c).to_pylist() for c in names]
        return list(zip(*cells)) if names else []

    def dicts(self, columns: list | None = None) -> list[dict]:
        """As :meth:`records`, each row a dict of column name to cell."""
        names = self.names if columns is None else list(columns)
        return [dict(zip(names, row)) for row in self.records(names)]


class Vectors:
    """One vector column of an input, as the matrix the host holds. Made by ``inputs.vectors(name, column)``."""

    def __init__(self, values, rows: int, width: int, lengths, ids, name: str = ""):
        self._values = values                                       # a pyarrow array of rows * width numbers, or None when rows == 0
        self.rows = rows
        self.width = width
        self._lengths = lengths                                     # pyarrow int32 array
        self._ids = ids                                             # a zero-argument function giving the row ids
        self._name = name

    @property
    def dtype(self) -> str:
        return "float32" if self._values is not None and self._values.type == frames.pa.float32() else "float64"

    def numpy(self):
        """A read-only 2-D view (rows x width) over the mapped bytes. A row without a vector, or shorter than ``width``, is zero there
        (see :meth:`lengths`)."""
        np = _numpy()
        if self.rows == 0:
            out = np.empty((0, self.width), dtype=self.dtype)
        else:
            out = self._values.to_numpy(zero_copy_only=True).reshape(self.rows, self.width)
        out.flags.writeable = False
        return out

    def lengths(self):
        """Each row's own length (int32; -1 for a row without a vector)."""
        np = _numpy()
        out = self._lengths.to_numpy(zero_copy_only=True) if self.rows else np.empty(0, dtype="int32")
        out.flags.writeable = False
        return out

    def ids(self) -> list:
        """The rows' ids, in row order."""
        return self._ids()

    def sum(self, rows=None):
        """The total path (float64, ``width`` numbers) of every row, or of the rows of an index array; sums are kept in double."""
        np = _numpy()
        m = self.numpy()
        if rows is not None:
            m = m[np.asarray(rows, dtype="int64")]
        return m.sum(axis=0, dtype="float64")
