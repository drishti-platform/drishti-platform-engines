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

    def __init__(self, scratch: str, files: dict[str, str], mapped: dict | None = None, fds: dict | None = None):
        self._scratch = scratch
        self._files = dict(files)
        self._mapped = dict(mapped or {})
        self._fds = fds if fds is not None else {}      # the caller's dict: close() empties it, so the caller closes only what is left
        self._maps: dict = {}                                   # name -> (mmap, whole table of the file)
        self._open: list = []

    def names(self) -> list[str]:
        """The inputs' names, sorted."""
        return sorted(set(self._files) | set(self._mapped))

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

    def mapped(self, name: str, whole: bool = True) -> "frames.pa.Table":
        """The mapped table of input ``name`` without its row index: the file's rows, or the leased row range. ``whole`` (the default) is the
        function's own call: it is refused when the viewer's row rule cut the rows (``"whole": false``: the whole table is not handed over)."""
        lease = self._lease(name)
        if whole and lease.get("whole") is False:
            raise ComputeError(f"input {name} is this viewer's row subset; the whole table is not handed over")
        if name not in self._maps:
            self._maps[name] = self._map(name, lease)
        t = self._maps[name]
        lo, hi = lease.get("from", -1), lease.get("to", -1)
        if lo is not None and lo >= 0:
            if hi < lo or hi > t.num_rows:
                raise ComputeError(f"the row range {lo}..{hi} of input '{name}' passes its {t.num_rows} rows")
            t = t.slice(lo, hi - lo)
        return t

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
        mm = mmap.mmap(fd, 0, access=mmap.ACCESS_READ)
        self._open.append(mm)
        buf = pa.py_buffer(mm)
        kind = lease.get("kind")
        if kind == "ARROW_FILE":
            return frames.open_file_buffer(buf)
        if kind == "MATRIX_FLOAT64":
            offset, rows, width = int(lease.get("offset", 0)), int(lease.get("rows", 0)), int(lease.get("width", 0))
            if offset < 0 or rows < 0 or width < 1 or offset + rows * width * 8 > len(mm):
                raise ComputeError(f"the matrix of input '{name}' ({rows} rows of {width} numbers from byte {offset}) does not fit its "
                                   f"file of {len(mm)} bytes")
            values = pa.Array.from_buffers(pa.float64(), rows * width, [None, buf.slice(offset, rows * width * 8)])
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


def finding(kind: str, date: str, rule: str, checked: int, failing: int, words: str = "", sample_keys=(), on_fail: str = "warn") -> dict:
    """One data quality finding for ``Result.meta["findings"]`` (engine API 0.1.12): the rows of ``kind`` on ``date`` the engine's
    intake checked and those it could not use, in words, with at most 20 sample keys (ids, never values). Drishti keeps it as a result
    of the kind and date; ``on_fail`` ``hold`` places a data hold when ``failing`` is above zero."""
    if not kind or not rule:
        raise ComputeError("a finding names its kind and its rule")
    return {"kind": kind, "date": str(date), "rule": rule, "onFail": "hold" if on_fail == "hold" else "warn", "checked": max(0, int(checked)),
            "failing": max(0, int(failing)), "words": words or "", "sampleKeys": [str(k) for k in list(sample_keys)[:20] if k is not None]}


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
