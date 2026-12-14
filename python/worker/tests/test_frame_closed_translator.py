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

"""The frame translator is closed: the plan names operations of a fixed list, never code, a method, a path or a URL (the ``frames`` pool is standard, so a plan
that could run code or name a file would be people's code with a map)."""
import ast
import pathlib

SRC = pathlib.Path(__file__).resolve().parent.parent / "src" / "drishti_engine_python"
FILES = ("frame.py", "frame_exprs.py")
FORBIDDEN_NAMES = {"eval", "exec", "getattr", "__import__", "open", "map_elements", "map_batches", "apply", "pipe", "register_expr_namespace",
                   "register_dataframe_namespace", "register_lazyframe_namespace", "scan_parquet", "scan_csv", "scan_ndjson", "scan_ipc", "scan_delta",
                   "scan_iceberg", "scan_pyarrow_dataset", "read_parquet", "read_csv", "read_ndjson", "read_ipc", "read_delta", "read_database", "read_excel"}


def _names(path):
    tree = ast.parse(path.read_text(encoding="utf-8"))
    for n in ast.walk(tree):
        if isinstance(n, ast.Name):
            yield n.id, n.lineno
        elif isinstance(n, ast.Attribute):
            yield n.attr, n.lineno
        elif isinstance(n, ast.Constant) and isinstance(n.value, str) and n.value in FORBIDDEN_NAMES:
            yield n.value, n.lineno


def test_the_translator_is_a_closed_list_of_polars_calls():
    bad = [f"{f}:{ln} {name}" for f in FILES for name, ln in _names(SRC / f) if name in FORBIDDEN_NAMES]
    assert not bad, "the frame translator must map the plan to a fixed list of Polars calls only: " + ", ".join(bad)


def test_no_source_comes_from_the_plan():
    banned = {"urllib", "requests", "http", "socket", "subprocess", "importlib", "pathlib", "shutil", "ctypes"}
    for f in FILES:
        for n in ast.walk(ast.parse((SRC / f).read_text(encoding="utf-8"))):
            mods = [a.name for a in n.names] if isinstance(n, ast.Import) else [n.module or ""] if isinstance(n, ast.ImportFrom) else []
            assert not [m for m in mods if m.split(".")[0] in banned], f"{f}: imports {mods}"
