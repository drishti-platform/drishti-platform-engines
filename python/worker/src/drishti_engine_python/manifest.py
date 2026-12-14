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

"""The manifest of a pack's functions, as the host wrote it (JSON, sorted keys), and its verification in the worker.

The host's ``PackFunctions.toJson`` writes ``{"pack", "dir", "versionRange", "requires": [{"name", "range", "optional"}], "functions": [...]}``;
a function is ``{"ref", "name", "version", "entry", "title", "kind", "pure", "mergeable", "pool", "needs": [...], "inputs": {name:
{"columns": {column: type word}, "maxRows"}}, "params": {...}, "output": {column: type word}, ...}``. The worker imports each function's
entry module once at start (:func:`activate`) and checks that the decorator's metadata says what the manifest says; a function that fails
stays registered and answers ``PYT-4002`` with its words, and the worker starts.
"""
from __future__ import annotations

import importlib
import json
import re
import sys
from dataclasses import dataclass
from typing import Any, Callable

from . import contract

#: The one word table of the SDK: the type words of columns and parameters (looked up lazily: no pyarrow on import). The parameterised
#: words are ``decimal128(p,s)`` (precision 1 to 38, scale 0 to p) and ``list_float64[w]`` (a fixed size list of w float64, w 1 to 100,000).
TYPES = ("float64", "int64", "bool", "utf8", "date32", "timestamp_us_utc", "dict_utf8", "decimal128(p,s)", "list_float64[w]")
_DECIMAL = re.compile(r"decimal128\(\s*([1-9]|[1-3][0-9])\s*,\s*([0-9]|[1-3][0-9])\s*\)")
_LIST = re.compile(r"list_float64\[([1-9][0-9]{0,4}|100000)\]")


def type_of(word: str):
    """The Arrow type of a type word; a :class:`ValueError` in words for a word that is not one."""
    import pyarrow as pa  # noqa: WPS433
    plain = {"float64": pa.float64(), "int64": pa.int64(), "bool": pa.bool_(), "utf8": pa.string(), "date32": pa.date32(),
             "timestamp_us_utc": pa.timestamp("us", tz="UTC"), "dict_utf8": pa.dictionary(pa.int32(), pa.string())}
    if word in plain:
        return plain[word]
    m = _DECIMAL.fullmatch(word)
    if m and int(m.group(2)) <= int(m.group(1)) <= 38:
        return pa.decimal128(int(m.group(1)), int(m.group(2)))
    m = _LIST.fullmatch(word)
    if m:
        return pa.list_(pa.float64(), int(m.group(1)))
    raise ValueError(f"'{word}' is not a type word (" + ", ".join(TYPES) + ")")


@dataclass
class Entry:
    """One function of this worker: the manifest's record, and the callable (None when the function is off, with ``words``)."""

    ref: str
    record: dict
    fn: Callable | None
    words: str | None


_LOADED: dict[str, Entry] = {}
_PACK: dict[str, Any] = {}


def load(path) -> dict:
    """Reads the manifest the host wrote at ``path``."""
    with open(path, "r", encoding="utf-8") as f:
        return json.load(f)


def verify(manifest: dict, python_dir: str | None = None) -> dict[str, str | None]:
    """For each function of ``manifest``: its reference to ``None`` (it is as declared) or the words that say why not. Imports each entry's
    module (the pack's folder is put on the module path when ``python_dir`` is given and not yet on it)."""
    if python_dir and python_dir not in sys.path:
        sys.path.insert(0, python_dir)
    out: dict[str, str | None] = {}
    for rec in manifest.get("functions", []):
        ref = rec["ref"]
        out[ref] = _check(rec)[1]
    return out


def _check(rec: dict) -> tuple[Callable | None, str | None]:
    ref = rec["ref"]
    module, _, name = rec["entry"].partition(":")
    try:
        mod = importlib.import_module(module)
    except Exception as e:  # noqa: BLE001 - the pack's code may fail in any way; the words say which
        return None, f"{ref} is off: its module {module} does not import ({type(e).__name__}: {e})"
    fn = getattr(mod, name, None)
    if not callable(fn):
        return None, f"{ref} is off: {module} has no function {name}"
    meta = getattr(fn, "__drishti_function__", None)
    if meta is None:
        return None, f"{ref} is off: {module}:{name} is not decorated with @function"
    for key in ("name", "version", "mergeable", "pure", "kind"):
        if meta.get(key) != rec.get(key):
            return None, (f"{ref} is off: the decorator of {module}:{name} says {key} {meta.get(key)!r}, "
                          f"the manifest says {rec.get(key)!r}")
    return fn, None


def activate(path, python_dirs=()) -> dict[str, str | None]:
    """The worker's start: loads, verifies and keeps the entries (:func:`loaded`); the words per reference."""
    manifest = load(path)
    for d in reversed([d for d in python_dirs if d]):
        if d not in sys.path:
            sys.path.insert(0, d)
    _LOADED.clear()
    _PACK.clear()
    _PACK.update({"pack": manifest.get("pack", ""), "dir": manifest.get("dir", "")})
    words: dict[str, str | None] = {}
    for rec in manifest.get("functions", []):
        fn, why = _check(rec)
        _LOADED[rec["ref"]] = Entry(rec["ref"], rec, fn, why)
        words[rec["ref"]] = why
    return words


def loaded() -> dict[str, Entry]:
    """The entries of this worker, by reference."""
    return _LOADED


def pack() -> str:
    """The pack the manifest belongs to."""
    return str(_PACK.get("pack", ""))


def check_output(table, output_schema: dict):
    """``table`` cut to the declared columns, in the declared order; a missing column or one of another Arrow type is ``PYT-4003``."""
    names = []
    for col, word in output_schema.items():
        if col not in table.column_names:
            raise contract.ComputeError(f"PYT-4003: the function's table has no column {col} (it has {', '.join(table.column_names) or 'none'})")
        have = table.schema.field(col).type
        if not have.equals(type_of(word)):
            raise contract.ComputeError(f"PYT-4003: the column {col} is {have}, the function declares {word}")
        names.append(col)
    return table.select(names)
