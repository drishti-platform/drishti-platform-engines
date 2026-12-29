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

"""The engine contract (the python engine specification): what an approved engine implements and what it is handed.

An engine is a class with ``kinds`` (what it can compute) and ``compute(req, inputs, progress) -> Result``. It is

- **pure**: no network, no files outside the request's scratch folder, no state that outlives a request (register module-level caches
  with :func:`register_cache` so a warm worker clears them between requests);
- **deterministic**: random numbers only from ``req.seed``;
- **typed in its refusals**: ``raise ComputeError("the scope is empty")`` reaches the person in those words; any other exception is
  "the computation failed" with the request id, and its traceback goes to the host's log only.
"""
from __future__ import annotations

import mmap
import os
import sys
from dataclasses import dataclass, field
from typing import Any, Callable

from . import frames

_CACHES: list[Any] = []


class ComputeError(Exception):
    """A refusal in words, shown to the person who asked (no traceback, no internals)."""


def register_cache(cache: Any) -> Any:
    """Registers an object with ``clear()`` (a dict, an lru_cache'd function) to be cleared between requests on a warm worker."""
    _CACHES.append(cache)
    return cache


_RETIRE = []


def retire_worker() -> None:
    """An engine calls this when it did something that cannot be taken back in this process (an audit hook): a warm worker is replaced after the request."""
    _RETIRE.append(True)


def must_retire() -> bool:
    """True once an engine asked for the worker to be replaced; read by the worker after each warm request."""
    return bool(_RETIRE)


def clear_caches() -> None:
    """Clears every registered cache (the worker calls it between requests)."""
    for c in _CACHES:
        clear = getattr(c, "cache_clear", None) or getattr(c, "clear", None)
        if clear is not None:
            clear()


@dataclass(frozen=True)
class Request:
    """What is asked: never code, never credentials."""

    id: str
    kind: str
    params: dict
    user: str
    roles: tuple
    view_signature: str
    cls: str
    seed: int
    scratch: str
    chunk: dict | None = None

    def param(self, name: str, default: Any = None) -> Any:
        """The parameter ``name`` of the request, or ``default``."""
        return self.params.get(name, default)


class Inputs:
    """The request's inputs, read and masked as the viewer by the host: Arrow files in the scratch folder (a copy the host wrote), and
    **mapped** inputs, files the host owns that the worker opens read-only and maps (``mapped``: name to its lease, ``fds``: name to the open
    descriptor, both made by the worker before its sandbox closed). A mapped input has no path here, ever: the function reaches the bytes
    through the descriptor only."""

    def __init__(self, scratch: str, files: dict[str, str], mapped: dict | None = None, fds: dict | None = None,
                 max_rows: int | None = None):
        self._scratch = scratch
        self._files = dict(files)
        self._mapped = dict(mapped or {})
        self._fds = fds if fds is not None else {}      # the caller's dict: close() empties it, so the caller closes only what is left
        self._max_rows = max_rows                              # the pool's max-input-rows, which bounds Columns.records()
        self._maps: dict = {}                                   # name -> whole table of the file
        self._open: list = []

    def names(self) -> list[str]:
        """The inputs' names, sorted."""
        return sorted(set(self._files) | {n for n in self._mapped if "#" not in n})

    def path(self, name: str) -> str:
        """The table file of input ``name``; a :class:`ComputeError` naming the inputs there are when it has none, or when the input is mapped."""
        if name in self._mapped:
            raise ComputeError("a mapped input has no path")
        if name not in self._files:
            raise ComputeError(f"the request has no input '{name}' (inputs: {', '.join(self.names()) or 'none'})")
        return os.path.join(self._scratch, self._files[name])

    def is_mapped(self, name: str) -> bool:
        """True when input ``name`` is a mapped file of the host's."""
        return name in self._mapped

    def table(self, name: str) -> "frames.pa.Table":
        """The input as a ``pyarrow.Table``, memory-mapped: the numbers are not copied. A mapped input's row range is a slice (no copy); its row
        index (:meth:`rows`) is applied with ``take``, which copies the selected rows only."""
        if name in self._mapped:
            t = self.mapped(name, whole=False)
            idx = self.rows(name)
            try:
                return t if idx is None else t.take(idx)
            except Exception as e:  # noqa: BLE001 - pyarrow's out-of-range index
                raise ComputeError(f"the row index of input '{name}' does not fit its table ({e})") from None
        t = frames.read(self.path(name))
        self._open.append(t)
        return t

    def columns(self, name: str) -> "columns.Columns":
        """The input as :class:`~drishti_engine_python.columns.Columns`: the SDK's one columnar reader, the same over a written file and a
        leased one (column names are always the declared ones)."""
        from .columns import Columns
        if name in self._mapped:
            leased = bool(self._lease(name).get("fields"))
            return Columns(self.table(name), self._max_rows, name, nan_empty=leased)
        return Columns(self.table(name), self._max_rows, name)

    def vectors(self, name: str, column: str) -> "columns.Vectors":
        """The vector column ``column`` of input ``name`` as :class:`~drishti_engine_python.columns.Vectors`: the matrix file the host wrote,
        the ``v:`` buffer of a leased file, or a list column of the table file."""
        key = name + "#vector"
        if key in self._mapped:
            return self._matrix_vectors(name, column, key)
        if name in self._mapped and self._mapped[name].get("fields"):
            return self._leased_vectors(name, column)
        return self._listed_vectors(name, column)

    def _matrix_vectors(self, name: str, column: str, key: str):
        from .columns import Vectors
        pa = frames.pa
        lease = self._lease(key)
        if lease.get("vector") != column:
            raise ComputeError(f"input '{name}' has no vector column '{column}' (vector column: {lease.get('vector')})")
        rows, width = int(lease.get("rows", 0)), int(lease.get("width", 0))
        values = None
        if rows:
            values = self.mapped(key, whole=False).column("VALUES").chunk(0).values
        lengths = self._int32_file(lease["lengths"], rows, f"the row lengths of input '{name}'")
        id_column = lease.get("idColumn")

        def ids():
            if not id_column:
                raise ComputeError(f"input '{name}' has no key column to give the row ids")
            return self.columns(name).texts(id_column)

        return Vectors(values, rows, width, lengths, ids, name)

    def _leased_vectors(self, name: str, column: str):
        """The ``v:`` buffer of the leased file; over several dates the files' matrices are put under one another in the worker (one copy,
        zeros padding the narrower dates), so a sum adds the rows in the order the written matrix holds them."""
        from .columns import Vectors
        pa = frames.pa
        pieces = [self._vector_piece(name, key, column) for key in self._parts(name)]
        if len(pieces) == 1:
            values, width, lengths, ids = pieces[0]
            rows = len(lengths)
            return Vectors(values if rows else None, rows, width, lengths, ids.to_pylist, name)
        from .columns import _numpy
        np = _numpy()
        rows = sum(len(p[2]) for p in pieces)
        width = max(p[1] for p in pieces)
        out = np.zeros((rows, width), dtype=pieces[0][0].type.to_pandas_dtype())
        at = 0
        for values, w, lengths, _ in pieces:
            n = len(lengths)
            if n and w:
                out[at:at + n, :w] = values.to_numpy(zero_copy_only=True).reshape(n, w)
            at += n
        lengths = pa.concat_arrays([p[2] for p in pieces])

        def ids():
            return [i for p in pieces for i in p[3].to_pylist()]

        return Vectors(pa.array(out.reshape(-1)) if rows else None, rows, width, lengths, ids, name)

    def _vector_piece(self, name: str, key: str, column: str):
        """``(values, width, lengths, ids)`` of one leased file's vector column."""
        lease = self._lease(key)
        field = (lease.get("fields") or {}).get(column, "")
        if not field.startswith("v:"):
            raise ComputeError(f"input '{name}' has no vector column '{column}'")
        t = self._file_table(key)
        lists, lengths, ids = t.column(field), t.column("l:" + field[2:]), t.column("$id")
        lo, hi = lease.get("from", -1), lease.get("to", -1)
        if lo is not None and lo >= 0:
            lists, lengths, ids = (x.slice(lo, hi - lo) for x in (lists, lengths, ids))
        idx = self.rows(key)
        if idx is not None:                                    # a row index copies the chosen rows only
            lists, lengths, ids = (x.take(idx) for x in (lists, lengths, ids))
        arr = lists.chunk(0) if lists.num_chunks == 1 else lists.combine_chunks()
        width = arr.type.list_size
        values = arr.values.slice(arr.offset * width, len(arr) * width)    # .values keeps the slots of missing rows, flatten() drops them
        length_array = lengths.chunk(0) if lengths.num_chunks == 1 else lengths.combine_chunks()
        return values, width, length_array, ids

    def _listed_vectors(self, name: str, column: str):
        from .columns import Vectors
        pa = frames.pa
        t = self.table(name)
        if column not in t.column_names or not pa.types.is_fixed_size_list(t.column(column).type):
            raise ComputeError(f"input '{name}' has no vector column '{column}'")
        col = t.column(column)
        arr = col.chunk(0) if col.num_chunks == 1 else col.combine_chunks()
        width = arr.type.list_size
        values = arr.values.slice(arr.offset * width, len(arr) * width)
        if arr.null_count:                                     # a missing row reads as zeros, as the host's matrix does
            values = values.fill_null(0.0)
        lengths = pa.array([-1 if not v else width for v in arr.is_valid().to_pylist()], pa.int32())

        def ids():
            raise ComputeError(f"the table file of input '{name}' names no row ids")

        return Vectors(values if len(arr) else None, len(arr), width, lengths, ids, name)

    def _int32_file(self, rel: str, rows: int, what: str):
        """A little-endian int32 file under the scratch folder, as an array of ``rows`` values."""
        pa = frames.pa
        with open(os.path.join(self._scratch, rel), "rb") as f:
            raw = f.read()
        if len(raw) != rows * 4:
            raise ComputeError(f"{what} are {len(raw)} bytes, not {rows} numbers")
        if sys.byteorder != "little":
            raise ComputeError(f"{what} are little-endian int32 and this machine is not")
        return pa.Array.from_buffers(pa.int32(), rows, [None, pa.py_buffer(raw)])

    def mapped(self, name: str, whole: bool = True) -> "frames.pa.Table":
        """The mapped table of input ``name`` without its row index: the file's rows, or the leased row range. ``whole`` (the default) is the
        function's own call: it is refused when the viewer's row rule cut the rows (``"whole": false``: the whole table is not handed over)."""
        lease = self._lease(name)
        if whole and lease.get("whole") is False:
            raise ComputeError(f"input {name} is this viewer's row subset; the whole table is not handed over")
        keys = self._parts(name)
        if len(keys) > 1:                                      # several dates: one file each, concatenated as chunks (no copy)
            leases = [self._lease(k) for k in keys]
            shared = {}
            for each in leases:
                for column, value in (each.get("constants") or {}).items():
                    values = shared.setdefault(column, [])
                    if value not in values:
                        values.append(value)
            return frames.pa.concat_tables([self._named(self._file_table(k), each["fields"], each.get("types") or {}, each.get("constants") or {}, shared)
                                            for k, each in zip(keys, leases)])
        t = self._file_table(name)
        fields = lease.get("fields")
        if fields:
            t = self._named(t, fields, lease.get("types") or {}, lease.get("constants") or {})
        lo, hi = lease.get("from", -1), lease.get("to", -1)
        if lo is not None and lo >= 0:
            if hi < lo or hi > t.num_rows:
                raise ComputeError(f"the row range {lo}..{hi} of input '{name}' passes its {t.num_rows} rows")
            t = t.slice(lo, hi - lo)
        return t

    def _parts(self, name: str) -> list:
        """The lease keys of a mapped input's files, in row order: the input's own, then ``name#1`` ... for an input of several dates."""
        return [name] + [f"{name}#{i}" for i in range(1, int(self._lease(name).get("parts") or 0) + 1)]

    def _file_table(self, name: str):
        """The whole table of the leased file, under the file's own field names; mapped once."""
        if name not in self._maps:
            self._maps[name] = self._map(name, self._lease(name))
        return self._maps[name]

    @staticmethod
    def _named(t, fields: dict, types: dict, constants: dict, shared: dict | None = None):
        """The file's fields under the declared column names (no copy); an integer or boolean column the file holds as numbers is cast. A
        ``c:`` field is not in the file: the host's one value for it (``constants``), as a dictionary column; ``shared`` gives the values of
        every file of an input of several, so that they share one dictionary."""
        pa = frames.pa
        import pyarrow.compute as pc  # noqa: WPS433
        names, cols = [], []
        for column, field in fields.items():
            if field.startswith("c:"):
                if column not in constants:
                    raise ComputeError(f"the lease gives no value for the column '{column}'")
                names.append(column)
                values = (shared or {}).get(column) or [constants[column]]
                index = pa.repeat(pa.scalar(values.index(constants[column]), pa.int32()), t.num_rows)
                cols.append(pa.DictionaryArray.from_arrays(index, pa.array(values, pa.string())))
                continue
            col = t.column(field)
            want = types.get(column)
            if want in ("integer", "boolean") and pa.types.is_floating(col.type):
                col = pc.if_else(pc.is_nan(col), pa.scalar(None, col.type), col).cast(pa.int64())
                if want == "boolean":
                    col = col.cast(pa.bool_())
            names.append(column)
            cols.append(col)
        return pa.table(cols, names=names)

    def rows(self, name: str) -> "frames.pa.Array | None":
        """The row index of a mapped input as an int32 array (``take`` the table with it), or None when the whole table (or its range) is read."""
        lease = self._lease(name)
        rel = lease.get("index")
        if not rel:
            return None
        pa = frames.pa
        path = os.path.join(self._scratch, rel)
        with open(path, "rb") as f:
            raw = f.read()
        if len(raw) % 4:
            raise ComputeError(f"the row index of input '{name}' is {len(raw)} bytes, not a whole number of rows")
        if sys.byteorder != "little":
            raise ComputeError("a row index is little-endian int32 and this machine is not")
        return pa.Array.from_buffers(pa.int32(), len(raw) // 4, [None, pa.py_buffer(raw)])

    def _lease(self, name: str) -> dict:
        if name not in self._mapped:
            raise ComputeError(f"the request has no mapped input '{name}' (inputs: {', '.join(self.names()) or 'none'})")
        return self._mapped[name]

    def _map(self, name: str, lease: dict):
        """Maps the descriptor the worker opened: the whole file, read-only. Nothing is read from a path."""
        pa = frames.pa
        fd = self._fds.get(name)
        if fd is None:
            raise ComputeError(f"the mapped input '{name}' was not opened")
        if os.fstat(fd).st_size == 0:
            raise ComputeError(f"the leased file of input '{name}' is empty")
        mm = mmap.mmap(fd, 0, access=mmap.ACCESS_READ)
        self._open.append(mm)
        buf = pa.py_buffer(mm)
        kind = lease.get("kind")
        if kind == "ARROW_FILE":
            return frames.open_file_buffer(buf)
        if kind in ("MATRIX_FLOAT64", "MATRIX_FLOAT32"):
            item, scalar = (8, pa.float64()) if kind == "MATRIX_FLOAT64" else (4, pa.float32())
            offset, rows, width = int(lease.get("offset", 0)), int(lease.get("rows", 0)), int(lease.get("width", 0))
            if offset < 0 or rows < 0 or width < 1 or offset + rows * width * item > len(mm):
                raise ComputeError(f"the matrix of input '{name}' ({rows} rows of {width} numbers from byte {offset}) does not fit its "
                                   f"file of {len(mm)} bytes")
            values = pa.Array.from_buffers(scalar, rows * width, [None, buf.slice(offset, rows * width * item)])
            return pa.table({"VALUES": pa.FixedSizeListArray.from_arrays(values, width)})
        raise ComputeError(f"the mapped input '{name}' is of kind '{kind}', which this worker does not know")

    def close(self) -> None:
        """Forgets the tables :meth:`table` opened and the maps and descriptors of the mapped inputs (the worker calls it after the request)."""
        self._maps.clear()
        for x in self._open:
            close = getattr(x, "close", None)
            if close is not None and not isinstance(x, frames.pa.Table):
                try:
                    close()
                except (BufferError, ValueError):               # a buffer of the map is still referenced: the last reference unmaps it
                    pass
        self._open.clear()
        for fd in self._fds.values():
            try:
                os.close(fd)
            except OSError:
                pass
        self._fds.clear()


class Progress:
    """Sends partial results while the engine works; the panel paints them as "computing N%"."""

    def __init__(self, send: Callable[[dict], None]):
        self._send = send

    def partial(self, data: dict) -> None:
        """Sends a partial result (JSON values) to the person waiting."""
        self._send(dict(data))

    def fraction(self, done: int, of: int, **extra: Any) -> None:
        """Says ``done`` of ``of`` steps are done, with anything ``extra`` (an estimate so far)."""
        self._send({"done": done, "of": of, **extra})


@dataclass
class Result:
    """What the engine returns: small ``rows`` (JSON values) and named ``tables`` (pyarrow tables, written as table files under ``out/``
    and validated by the host), plus ``meta`` (the engine's version, counts) and ``files``: names of files the engine wrote
    itself under ``out/`` in the scratch folder (a Parquet result), handed to the host as they are."""

    rows: list = field(default_factory=list)
    tables: dict = field(default_factory=dict)
    meta: dict = field(default_factory=dict)
    files: list = field(default_factory=list)


HEALTH_KIND = "health"
"""The call kind the host's shell asks to learn an engine's own verdict (see :meth:`Engine.health`); never a computation, so not in ``kinds``."""


def health_of(engine: Any) -> tuple[str, list]:
    """``(state, reasons)`` of ``engine``: its :meth:`Engine.health` when it has one, else UP. A health that raises is DOWN with the words."""
    fn = getattr(engine, "health", None)
    if fn is None:
        return "UP", []
    try:
        state, reasons = fn()
    except Exception as e:  # noqa: BLE001 - a health check never takes a request down
        return "DOWN", [f"health() failed: {type(e).__name__}"]
    state = str(state).upper()
    if state not in ("UP", "DEGRADED", "DOWN"):
        return "DOWN", [f"health() answered '{state}', not UP, DEGRADED or DOWN"]
    return state, [str(r) for r in (reasons or [])]


class Engine:
    """The base class of an engine. Subclasses set ``kinds`` and implement :meth:`compute`."""

    kinds: tuple = ()
    version: str = "0"

    def health(self) -> tuple:
        """``(state, reasons)``: ``UP``, ``DEGRADED`` or ``DOWN`` with the reasons in words. Optional; the default is UP. Cheap: no network."""
        return "UP", []

    def compute(self, req: Request, inputs: Inputs, progress: Progress) -> Result:  # pragma: no cover - the contract
        """Computes ``req.kind`` for ``req`` from ``inputs``, reporting through ``progress``; raise :class:`ComputeError` to refuse in words."""
        raise NotImplementedError

    def incremental(self, req: Request, previous: Result, events: list, inputs: Inputs) -> Result | None:  # optional (DATA_ARCHITECTURE.md › Reactive connectors, section 10.2)
        """The ``previous`` answer updated from ``events``, or None to compute it again in full (the default)."""
        return None
