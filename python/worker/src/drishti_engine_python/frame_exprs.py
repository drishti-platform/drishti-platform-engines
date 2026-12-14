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

"""Expressions of the frame contract (Drishti Math, docs/FRAME-CONTRACT.md section 2.2) as Polars expressions.

The one place that knows how a contract expression is written in Polars. Where Polars' default differs from the contract the option is set
here, never fixed up after the run: comparisons with NaN are false (except ``ne``), integer arithmetic is checked in 128 bits and cast back
strictly (an overflow is an error, never a wrap), ``min``/``max`` follow the total order (NaN after every number), ``median`` and
``quantile`` refuse NaN, ``quantile`` is rule R7, and a standard deviation takes its ``ddof``. Polars is imported by :func:`bind`, never at
import time: a worker without Polars starts and says so when a frame call comes."""
from __future__ import annotations

import math
from typing import Any

pl: Any = None            # the polars module, set by bind()
AGGREGATES = frozenset({"sum", "mean", "min", "max", "count", "len", "median", "first", "last", "n_unique", "std", "var", "quantile"})
WINDOWS = frozenset({"rolling_sum", "rolling_mean", "rolling_min", "rolling_max", "rolling_std", "cum_sum", "shift"})
INT_OPS = ("add", "sub", "mul", "neg", "abs", "sum", "cum_sum", "rolling_sum")      # the operations whose int64 form is checked in 128 bits
MARKER_NAN = "frame-nan"      # the words the failing conversion carries for a guard (see :func:`guard`)


def bind() -> None:
    """Imports Polars (once). An ImportError is the caller's to word."""
    global pl
    if pl is None:
        import polars
        pl = polars


def kind(dtype: Any) -> str:
    """The contract's name of a Polars dtype: float64, int64, bool or string; anything else is reported by its own name."""
    return {pl.Float64: "float64", pl.Int64: "int64", pl.Boolean: "bool", pl.String: "string"}.get(dtype, str(dtype))


def schema_of(lf: Any) -> dict:
    """Column name to contract type of a LazyFrame."""
    return {k: kind(v) for k, v in lf.collect_schema().items()}


def _num(t: str) -> bool:
    return t in ("int64", "float64")


def ty(e: dict, sch: dict) -> str:
    """The contract type of an expression over a frame with schema ``sch`` (the rules of the contract, section 1.3)."""
    op, args, at = e["op"], e.get("args", []), e.get("attrs", {})
    if op == "col":
        return sch[at["name"]]
    if op == "lit":
        return at["type"]
    if op in ("len", "count", "n_unique"):
        return "int64"
    if op in ("add", "sub", "mul"):
        return "int64" if ty(args[0], sch) == "int64" and ty(args[1], sch) == "int64" else "float64"
    if op in ("div", "sqrt", "ln", "exp", "mean", "median", "quantile", "std", "var", "rolling_mean", "rolling_std"):
        return "float64"
    if op in ("eq", "ne", "lt", "le", "gt", "ge", "and", "or", "not", "is_null", "is_not_null"):
        return "bool"
    if op == "cast":
        return at["type"]
    if op == "fill_null":
        a, b = ty(args[0], sch), ty(args[1], sch)
        return ("int64" if a == b == "int64" else "float64") if _num(a) and _num(b) else a
    if op in ("rolling_sum", "rolling_min", "rolling_max"):
        return "int64" if ty(args[0], sch) == "int64" else "float64"
    return ty(args[0], sch)      # neg abs alias sum min max first last cum_sum shift


def guard(cond: Any, marker: str) -> Any:
    """A boolean expression that is true for every row where ``cond`` is false and makes the run fail where it is true: the failing
    conversion of the marker text to an integer carries the marker in Polars' message, which :mod:`frame` maps to the contract's words."""
    return pl.when(cond).then(pl.lit(marker)).otherwise(pl.lit("0")).cast(pl.Int64, strict=True) == 0


class State:
    """Where an expression is: ``keys`` are the group keys of an enclosing group_by (a bare key column there is the group's key), and
    ``in_agg`` says an aggregate encloses it."""

    def __init__(self, keys: frozenset | None = None, in_agg: bool = False):
        self.keys, self.in_agg = keys, in_agg

    def inside(self) -> "State":
        return State(self.keys, True)


def _wide(x: Any) -> Any:
    return x.cast(pl.Int128)


def _back(x: Any) -> Any:
    return x.cast(pl.Int64, strict=True)


def lit(at: dict) -> Any:
    """A literal of the plan: a float64 that is not finite is written as the text NaN, Infinity or -Infinity."""
    t, v = at["type"], at["value"]
    if t == "float64":
        return pl.lit({"NaN": math.nan, "Infinity": math.inf, "-Infinity": -math.inf}.get(v, v) if isinstance(v, str) else float(v), dtype=pl.Float64)
    if t == "int64":
        return pl.lit(int(v), dtype=pl.Int64)
    if t == "bool":
        return pl.lit(bool(v), dtype=pl.Boolean)
    return pl.lit(str(v), dtype=pl.String)


def ex(e: dict, sch: dict, st: State | None = None) -> Any:
    """The Polars expression of the contract expression ``e`` over a frame with schema ``sch``."""
    st = st or State()
    op, args, at = e["op"], e.get("args", []), e.get("attrs", {})
    if op == "col":
        c = pl.col(at["name"])
        return c.first() if st.keys is not None and not st.in_agg and at["name"] in st.keys else c
    if op == "lit":
        return lit(at)
    if op == "len":
        return pl.len().cast(pl.Int64)
    inner = st.inside() if op in AGGREGATES else st
    a = [ex(x, sch, inner) for x in args]
    t = [ty(x, sch) for x in args]
    if op in AGGREGATES:
        return _aggregate(op, a[0], t[0], at)
    if op in WINDOWS:
        return _window(op, a[0], t[0], at)
    if op == "alias":
        return a[0].alias(at["name"])
    if op in ("add", "sub", "mul"):
        f = {"add": lambda x, y: x + y, "sub": lambda x, y: x - y, "mul": lambda x, y: x * y}[op]
        return _back(f(_wide(a[0]), _wide(a[1]))) if t[0] == t[1] == "int64" else f(a[0], a[1])
    if op == "div":
        return a[0].cast(pl.Float64) / a[1].cast(pl.Float64)
    if op == "neg":
        return _back(pl.lit(0, dtype=pl.Int128) - _wide(a[0])) if t[0] == "int64" else -a[0]
    if op == "abs":
        return _back(_wide(a[0]).abs()) if t[0] == "int64" else a[0].abs()
    if op in ("sqrt", "ln", "exp"):
        x = a[0].cast(pl.Float64)
        return {"sqrt": x.sqrt, "ln": x.log, "exp": x.exp}[op]()
    if op in ("eq", "ne", "lt", "le", "gt", "ge"):
        return _compare(op, a[0], a[1], t[0], t[1])
    if op == "and":
        return a[0] & a[1]
    if op == "or":
        return a[0] | a[1]
    if op == "not":
        return ~a[0]
    if op == "is_null":
        return a[0].is_null()
    if op == "is_not_null":
        return a[0].is_not_null()
    if op == "fill_null":
        want = ty(e, sch)
        return a[0].cast(_dtype(want)).fill_null(a[1].cast(_dtype(want)))
    if op == "cast":
        return _cast(a[0], t[0], at["type"])
    raise ValueError(f"the Polars engine has no rule for the expression '{op}'")


def _dtype(name: str) -> Any:
    return {"float64": pl.Float64, "int64": pl.Int64, "bool": pl.Boolean, "string": pl.String}[name]


_CMP = {"eq": lambda x, y: x == y, "ne": lambda x, y: x != y, "lt": lambda x, y: x < y, "le": lambda x, y: x <= y,
        "gt": lambda x, y: x > y, "ge": lambda x, y: x >= y}


def _compare(op: str, x: Any, y: Any, tx: str, ty_: str) -> Any:
    base = _CMP[op](x, y)
    if "float64" not in (tx, ty_):
        return base
    nan = None
    for v, t in ((x, tx), (y, ty_)):
        if t == "float64":
            n = v.is_nan()
            nan = n if nan is None else nan | n
    return (pl.when(x.is_null() | y.is_null()).then(pl.lit(None, dtype=pl.Boolean))
            .when(nan).then(pl.lit(op == "ne")).otherwise(base))


def _cast(x: Any, src: str, dst: str) -> Any:
    if dst == "float64":
        return x.cast(pl.Float64)
    if dst == "int64":
        return x.cast(pl.Int64, strict=True)
    if dst == "string":
        return x.cast(pl.String)
    raise ValueError("casting to bool is not in the contract; compare instead")


def _aggregate(op: str, x: Any, t: str, at: dict) -> Any:
    if op == "sum":
        return _back(_wide(x).sum()) if t == "int64" else x.sum()
    if op == "mean":
        return x.mean()
    if op == "count":
        return x.count().cast(pl.Int64)
    if op == "n_unique":
        return x.drop_nulls().n_unique().cast(pl.Int64)
    if op in ("first", "last"):
        return x.first() if op == "first" else x.last()
    if op in ("min", "max"):
        r = x.min() if op == "min" else x.max()
        if t != "float64":
            return r
        # Polars skips NaN in min and max; the contract's total order puts NaN after every number: a NaN is the max, and the min only when there is no number
        if op == "max":
            return pl.when(x.is_nan().any()).then(pl.lit(math.nan)).otherwise(r)
        return pl.when(x.is_not_nan().any()).then(r).otherwise(x.drop_nulls().first())
    if op in ("std", "var"):
        return x.std(int(at["ddof"])) if op == "std" else x.var(int(at["ddof"]))
    # median and quantile: Polars would answer for a column holding NaN, the contract refuses it
    ok = guard(x.is_nan(), MARKER_NAN).all()
    r = x.median() if op == "median" else x.quantile(float(at["p"]), interpolation="linear")
    return pl.when(ok).then(r)


def _window(op: str, x: Any, t: str, at: dict) -> Any:
    if op == "shift":
        return x.shift(int(at["n"]))
    if op == "cum_sum":
        return _back(_wide(x).cum_sum()) if t == "int64" else x.cum_sum()
    w = int(at["window"])
    if op == "rolling_sum":
        return _back(_wide(x).rolling_sum(window_size=w, min_samples=w)) if t == "int64" else x.rolling_sum(window_size=w, min_samples=w)
    if op == "rolling_mean":
        return x.cast(pl.Float64).rolling_mean(window_size=w, min_samples=w)
    if op == "rolling_std":
        return x.cast(pl.Float64).rolling_std(window_size=w, min_samples=w, ddof=1) if w > 1 else pl.lit(None, dtype=pl.Float64)
    if op == "rolling_min":
        return x.rolling_min(window_size=w, min_samples=w)
    return x.rolling_max(window_size=w, min_samples=w)


def probe() -> dict:
    """What this Polars can do: ``int128`` is true when add, mul, sum, cum_sum and rolling_sum are checked in 128 bits; ``unsupported`` lists the operations that are not."""
    bad = []
    for op in INT_OPS:
        try:
            df = pl.DataFrame({"a": [2 ** 62, 3, None], "b": [2, 3, 4]})
            c, d = pl.col("a"), pl.col("b")
            expr = {"add": _back(_wide(c) + _wide(d)), "sub": _back(_wide(c) - _wide(d)), "mul": _back(_wide(d) * _wide(d)),
                    "neg": _back(pl.lit(0, dtype=pl.Int128) - _wide(d)), "abs": _back(_wide(d).abs()), "sum": _back(_wide(d).sum()),
                    "cum_sum": _back(_wide(d).cum_sum()), "rolling_sum": _back(_wide(d).rolling_sum(window_size=2, min_samples=2))}[op]
            df.select(expr)
        except Exception:        # noqa: BLE001 - any failure of the probe means the operation is not offered
            bad.append(op)
    return {"int128": not bad, "unsupported": bad}
