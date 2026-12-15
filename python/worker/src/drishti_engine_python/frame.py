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

"""The frame engine: runs a plan of the frame contract (Drishti Math, docs/FRAME-CONTRACT.md, plan format version 1) in Polars.

The host sends the canonical plan JSON in the request's ``plan`` parameter and each source as an Arrow table input; the engine answers one Arrow
IPC file with one record batch, ``out/result.arrow``. It is Drishti's own translator and never runs people's code. Polars is imported when a call
comes (:func:`bind`), so a worker without Polars starts and says in words what is missing.

Where Polars' defaults differ from the contract the translator sets the option (group and join order, null and NaN rules, ``ddof``, the
quantile rule R7, the order of a sort, 128-bit checked integer arithmetic): see :mod:`frame_exprs` for expressions and :func:`node` for nodes.
No result is fixed up in Python after the run."""
from __future__ import annotations

import json
import os
import re
import sys
from typing import Any

from . import contract, frame_exprs as fe, frames

RANGE = ">=2.0,<3"
HINT = "{py} -m pip install --no-index --find-links <wheel folder> \"polars{r}\" \"pyarrow>=15\""
HIDDEN = "__frame_"        # the prefix of the helper columns a node adds and drops again

# Polars' refusals at run time, as the contract words them (the fixture's key phrases): the first pattern that matches wins
ERRORS = (
    (re.compile(r"conversion from `i128` to `i64` failed"), "integer overflow: the result does not fit in int64"),
    (re.compile(r"conversion from `f64` to `i64` failed"), "cannot cast: a NaN, an infinity or a number out of the int64 range does not convert to int64"),
    (re.compile(r"asof-null"), "join_asof needs a value in every row of the 'on' column (a null or NaN was found)"),
    (re.compile(r"asof-sorted|asof_join. is not sorted"), "join_asof needs both sides sorted ascending by the 'on' column"),
    (re.compile(r"frame-nan"), "the median and quantile of values holding NaN are refused: a NaN has no place in the order"),
)


def bind() -> None:
    """Imports Polars and binds it into the translator. Raises :class:`contract.ComputeError` (``PYT-4002``) in words when it is missing or outside the range."""
    try:
        fe.bind()
    except ImportError:
        raise contract.ComputeError(f"PYT-4002: the frame engine needs polars{RANGE} in {sys.executable}; install it: " + HINT.format(py=sys.executable, r=RANGE)) from None
    major = int(fe.pl.__version__.split(".")[0])
    if major < 2 or major >= 3:
        raise contract.ComputeError(f"PYT-4002: the frame engine needs polars{RANGE}, and {sys.executable} has {fe.pl.__version__}; install it: " + HINT.format(py=sys.executable, r=RANGE))


def capabilities() -> dict:
    """What this machine can do for frames, without running a plan: the Polars version (None when missing) and what the translator lists as unsupported."""
    try:
        bind()
    except contract.ComputeError:
        return {"polars": None, "int128": False, "unsupported": []}
    p = fe.probe()
    return {"polars": fe.pl.__version__, **p}


# ------------------------------------------------------------------------------------------------------------------------------ nodes

def _norm(c: Any, t: str) -> Any:
    """A key column for grouping, joining and tie-breaking: -0.0 and 0.0 are one key (NaNs are one key in Polars already)."""
    return fe.pl.when(c == 0.0).then(fe.pl.lit(0.0)).otherwise(c) if t == "float64" else c


def _keys(lf: Any, names: list, tag: str) -> tuple:
    """``lf`` with a normalised helper column for each float key; the names to group or join on."""
    sch = fe.schema_of(lf)
    adds, on = [], []
    for i, n in enumerate(names):
        if sch[n] == "float64":
            h = f"{HIDDEN}{tag}{i}"
            adds.append(_norm(fe.pl.col(n), "float64").alias(h))
            on.append(h)
        else:
            on.append(n)
    return (lf.with_columns(adds) if adds else lf), on, [h for h in on if h.startswith(HIDDEN)]


def translate(plan: dict, frames_: dict) -> Any:
    """The LazyFrame of a plan (``{"v": 1, "root": ...}``) over the named input frames (DataFrames or LazyFrames)."""
    fe.bind()
    if plan.get("v") != 1:
        raise contract.ComputeError(f"PYT-4002: plan format version {plan.get('v')} is not supported (the frame engine reads version 1)")
    return node(plan["root"], {k: (v.lazy() if hasattr(v, "lazy") else v) for k, v in frames_.items()})


def node(n: dict, frames_: dict) -> Any:
    """The LazyFrame of one plan node (and everything below it)."""
    pl = fe.pl
    op, at = n["op"], n.get("attrs", {})
    ins = [node(i, frames_) for i in n.get("inputs", [])]
    if op == "scan":
        return frames_[at["source"]]
    lf = ins[0]
    sch = fe.schema_of(lf)
    if op == "select":
        return lf.select([fe.ex(e, sch) for e in n["exprs"]])
    if op == "filter":
        return lf.filter(fe.ex(n["exprs"][0], sch))
    if op == "with_columns":
        return lf.with_columns([fe.ex(e, sch) for e in n["exprs"]])
    if op == "group_by":
        return _group_by(lf, sch, n["exprs"], at["keys"])
    if op == "join":
        return _join(ins[0], ins[1], at["how"], at["on"])
    if op == "join_asof":
        return _join_asof(ins[0], ins[1], at)
    if op == "sort":
        return _sort(lf, sch, at)
    if op == "limit":
        return lf.head(int(at["n"]))
    if op == "concat":
        return pl.concat(ins, how="vertical")
    if op == "unpivot":
        return _unpivot(lf, at)
    if op == "pivot":
        return _pivot(lf, sch, at)
    raise ValueError(f"the Polars engine has no rule for '{op}'")


def _group_by(lf: Any, sch: dict, exprs: list, keys: list) -> Any:
    pl = fe.pl
    lf, on, hidden = _keys(lf, keys, "g")
    st = fe.State(frozenset(keys))
    user = [fe.ex(e, sch, st) for e in exprs]
    firsts = [pl.col(k).first() for k, o in zip(keys, on) if o != k]          # the key of a group whose grouping column is a helper: the first row's own value
    out = lf.group_by(on, maintain_order=True).agg(firsts + user)
    if hidden:
        out = out.drop(hidden)
    return out.select(keys + [u.meta.output_name() for u in user])


def _join(left: Any, right: Any, how: str, on: list) -> Any:
    pl = fe.pl
    left, lon, lh = _keys(left, on, "l")
    right, ron, rh = _keys(right, on, "r")
    rename = dict(zip(ron, lon))
    right = right.rename({k: v for k, v in rename.items() if k != v})
    drop_right = [k for k in on if k not in lon]          # the right's original float key columns are not part of the answer
    if drop_right:
        right = right.drop(drop_right)
    out = left.join(right, on=lon, how=how, nulls_equal=False, maintain_order="left_right", suffix="_right")
    return out.drop(lh) if lh else out


def _asof_guards(lf: Any, on: str) -> Any:
    pl = fe.pl
    c = pl.col(on)
    sch = fe.schema_of(lf)
    bad = c.is_null() | (c.is_nan() if sch[on] == "float64" else pl.lit(False))
    lf = lf.filter(fe.guard(bad, "asof-null"))
    return lf.filter(fe.guard(c.diff() < 0, "asof-sorted"))


def _join_asof(left: Any, right: Any, at: dict) -> Any:
    pl = fe.pl
    on, by = at["on"], at.get("by", [])
    left, right = _asof_guards(left, on), _asof_guards(right, on)
    tol = at.get("tolerance")
    if tol is not None and fe.schema_of(left)[on] == "int64":
        tol = int(tol // 1)            # an integer 'on' difference is at most floor(tolerance)
    return left.join_asof(right, on=on, by=by or None, strategy="backward", tolerance=tol, check_sortedness=False, suffix="_right")


def _sort(lf: Any, sch: dict, at: dict) -> Any:
    pl = fe.pl
    by, desc = at["by"], set(at.get("descending", []))
    keys, flags, hidden, adds = [], [], [], []
    for i, n in enumerate(by):
        keys.append(n)
        flags.append(n in desc)
        if sch[n] == "float64":      # -0.0 sorts before 0.0 in the contract's total order; Polars treats them as equal
            h = f"{HIDDEN}s{i}"
            c = pl.col(n)
            adds.append(((c == 0.0) & ((1.0 / c) > 0.0)).alias(h))
            keys.append(h)
            flags.append(n in desc)
            hidden.append(h)
    out = lf.with_columns(adds) if adds else lf
    out = out.sort(keys, descending=flags, nulls_last=bool(at["nulls_last"]), maintain_order=True)
    return out.drop(hidden) if hidden else out


def _unpivot(lf: Any, at: dict) -> Any:
    pl = fe.pl
    index, on = at["index"], at["on"]
    r = HIDDEN + "row"
    out = lf.with_row_index(r).unpivot(on=on, index=[r] + index, variable_name=at["variable"], value_name=at["value"])
    # Polars lists one column after the other; the contract lists each row's columns together: a stable sort by the row number does it
    return out.sort(r, maintain_order=True).drop(r).select(index + [at["variable"], at["value"]])


def _pivot(lf: Any, sch: dict, at: dict) -> Any:
    pl = fe.pl
    on, values, index = at["on"], at["values"], at["index"]
    label = pl.col(on).cast(pl.String).fill_null("null")        # the contract names a column by the text of its value
    cell = fe._aggregate(at["agg"], pl.col(values), sch[values], {}).alias(values)
    # the cells are worked out per (index, on) first, then laid out wide: a missing cell is then null for every aggregate (sum and count included)
    g = lf.with_columns(label.alias(on)).group_by(index + [on], maintain_order=True).agg(cell).collect()
    return g.pivot(on=on, index=index, values=values, aggregate_function="first", maintain_order=True, sort_columns=False).lazy()


# ------------------------------------------------------------------------------------------------------------------------------ results

def to_contract_arrow(df: Any) -> Any:
    """The result as an Arrow table of the contract's four types: float64, int64, bool, string (utf8), one chunk per column.
    Polars 2 hands out large_string or string_view: they are cast here, never passed on unchanged."""
    pa = frames.pa
    t = df.rechunk().to_arrow()
    cols, names = [], []
    for field, col in zip(t.schema, t.columns):
        ty = field.type
        if pa.types.is_float64(ty):
            c = col
        elif pa.types.is_int64(ty):
            c = col
        elif pa.types.is_boolean(ty):
            c = col
        elif pa.types.is_string(ty) or pa.types.is_large_string(ty) or pa.types.is_string_view(ty):
            c = col.cast(pa.string())
        else:
            raise contract.ComputeError(f"PYT-4002: frame columns are float64, int64, bool or string; {field.name} is {df.schema[field.name]}")
        cols.append(c.combine_chunks() if hasattr(c, "combine_chunks") else c)
        names.append(field.name)
    return pa.table(cols, names=names)


def run(plan: dict, frames_: dict, streaming: bool = False) -> Any:
    """Runs a plan: its LazyFrame collected into one DataFrame, with Polars' refusals worded as the contract's."""
    try:
        return translate(plan, frames_).collect(engine="streaming" if streaming else "auto")
    except contract.ComputeError:
        raise
    except Exception as e:      # noqa: BLE001 - every Polars failure is worded
        raise contract.ComputeError(word(e)) from None


def word(e: Exception) -> str:
    """The contract's words for a Polars failure (the first matching row of :data:`ERRORS`), else Polars' own after a fixed lead."""
    text = str(e)
    for pat, words in ERRORS:
        if pat.search(text):
            return "PYT-4002: " + words
    return "PYT-4002: the Polars engine refused the plan: " + text.strip().splitlines()[0]


class PolarsFrameEngine(contract.Engine):
    """The engine of the ``frames`` pool: ``frame`` requests with the plan in ``params['plan']``, the sources as inputs, answer ``out/result.arrow``."""

    kinds = ("frame",)
    version = "1"

    def compute(self, req: contract.Request, inputs: contract.Inputs, progress: contract.Progress) -> contract.Result:
        bind()
        if req.params.get("probe"):
            return contract.Result(meta=capabilities())
        plan = json.loads(req.params["plan"])
        pl = fe.pl
        sources = {n: pl.from_arrow(inputs.table(n), rechunk=False) for n in inputs.names()}
        df = run(plan, sources, bool(req.params.get("streaming")))
        table = to_contract_arrow(df)
        out = os.path.join(req.scratch, "out")
        os.makedirs(out, exist_ok=True)
        frames.write_ipc_file(table, os.path.join(out, "result.arrow"), one_batch=True)
        meta = {"rows": df.height, "polars": pl.__version__}
        anon = frames.anon_mb()
        if anon is not None:
            meta["anon_mb"] = anon
        return contract.Result(files=["result.arrow"], meta=meta)
