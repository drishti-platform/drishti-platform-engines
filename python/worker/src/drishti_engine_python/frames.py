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

"""Table files, the host's one hand-over format (engine specification 5.4): an Arrow IPC *stream* file, uncompressed, text utf8, integers int64,
numbers float64, flags bool, every field nullable. The worker reads and writes them with pyarrow, its one Arrow library: there is no
Arrow code of its own here. pyarrow is REQUIRED; a worker started without it says so in words and stops (nothing is installed for it)."""
from __future__ import annotations

import importlib.util

NEED = ("the python engine's worker needs pyarrow and the interpreter it runs on does not have it: install it with "
        "'<that python> -m pip install pyarrow' (the engine never installs anything itself)")


def need() -> str | None:
    """The words to say when pyarrow is missing, else None. Looks only: importing pyarrow starts threads, and the strict sandbox must be
    made before any exists."""
    return None if importlib.util.find_spec("pyarrow") is not None else NEED


def load() -> str | None:
    """Imports pyarrow now (the worker does it once the sandbox is made); the words when it cannot be imported, else None."""
    try:
        pa = __getattr__("pa")
    except ImportError as e:
        return f"{NEED} (it is present but does not import: {e})"
    return None


class _NoPandas:
    """A meta-path finder that refuses ``pandas`` while pyarrow's one-time probe runs (never ``sys.modules['pandas'] = None``: pyarrow's probe crashes on it)."""

    @staticmethod
    def find_spec(name, path=None, target=None):
        if name == "pandas" or name.startswith("pandas."):
            raise ImportError("pandas is not imported while pyarrow is primed")
        return None


def prime() -> None:
    """Does pyarrow's first conversion of Python values now, once, so a forked child does not (the first ``pa.array`` probes for pandas and imports it,
    ~0.3 s). pandas is kept out of the worker while it runs, unless it is already loaded: an engine that wants it imports it itself."""
    import sys
    pa = __getattr__("pa")
    if "pandas" in sys.modules:
        pa.array([0])
        return
    finder = _NoPandas()
    sys.meta_path.insert(0, finder)
    try:
        pa.array([0])
    finally:
        sys.meta_path.remove(finder)


def __getattr__(name):
    """``frames.pa`` is pyarrow, imported on first use."""
    if name == "pa":
        import pyarrow  # noqa: WPS433
        globals()["pa"] = pyarrow
        return pyarrow
    raise AttributeError(name)


def open_file_buffer(buf) -> "pyarrow.Table":
    """An Arrow IPC *file* held in ``buf`` (a pyarrow buffer: a map of the host's file) as a table; nothing is copied for uncompressed data."""
    pa = __getattr__("pa")
    return pa.ipc.open_file(pa.BufferReader(buf)).read_all()


def read(source) -> "pyarrow.Table":
    """A table file (a path) or Arrow stream bytes as a ``pyarrow.Table``; a path is memory-mapped, so the numbers are not copied."""
    pa = __getattr__("pa")
    if isinstance(source, (bytes, bytearray, memoryview)):
        return pa.ipc.open_stream(pa.py_buffer(source)).read_all()
    return pa.ipc.open_stream(pa.memory_map(str(source))).read_all()


MAX_ROWS = 65_536
MAX_BATCH_BYTES = 8 << 20


def chunk_rows(table: "pyarrow.Table") -> int:
    """Rows per record batch: at most 65,536 and at most about 8 MB, so a wide frame (long texts, many columns) never builds a batch over the
    host's per-batch limit."""
    if table.num_rows == 0:
        return MAX_ROWS
    return max(1, min(MAX_ROWS, MAX_BATCH_BYTES * table.num_rows // max(1, table.nbytes)))


def write_file(table: "pyarrow.Table", path) -> None:
    """``table`` as a table file at ``path``."""
    pa = __getattr__("pa")
    with pa.OSFile(str(path), "wb") as sink, pa.ipc.new_stream(sink, table.schema) as w:
        w.write_table(table, max_chunksize=chunk_rows(table))


def write_ipc_file(table: "pyarrow.Table", path, one_batch: bool = False) -> None:
    """``table`` as an Arrow IPC *file* (the random-access format, footer included) at ``path``: uncompressed, batches of :func:`chunk_rows`, and
    one dictionary per dictionary column (the file format has no delta dictionaries), so the host can map it and read it in place. The
    parent folder is made. With ``one_batch`` the file holds exactly one record batch (a frame result: every column one contiguous buffer).
    The stream format of :func:`write_file` stays the format of the other hand-overs."""
    import os
    pa = __getattr__("pa")
    if any(pa.types.is_dictionary(f.type) for f in table.schema):
        table = table.unify_dictionaries()
    os.makedirs(os.path.dirname(os.path.abspath(str(path))), exist_ok=True)
    with pa.OSFile(str(path), "wb") as sink, pa.ipc.new_file(sink, table.schema) as w:
        if one_batch:
            w.write_batch(pa.RecordBatch.from_arrays([c.combine_chunks() if hasattr(c, "combine_chunks") else c for c in table.columns], schema=table.schema))
        else:
            w.write_table(table, max_chunksize=chunk_rows(table))


def to_bytes(table: "pyarrow.Table") -> bytes:
    """``table`` as Arrow stream bytes."""
    pa = __getattr__("pa")
    sink = pa.BufferOutputStream()
    with pa.ipc.new_stream(sink, table.schema) as w:
        w.write_table(table, max_chunksize=chunk_rows(table))
    return sink.getvalue().to_pybytes()


def anon_mb() -> int | None:
    """The worker's private (non-file) resident memory in MB after the run, from ``/proc/self/status`` (Linux); None elsewhere. Mapped input files are not counted."""
    try:
        with open("/proc/self/status", encoding="ascii") as f:
            for line in f:
                if line.startswith("RssAnon:"):
                    return int(line.split()[1]) >> 10
    except OSError:
        pass
    return None
