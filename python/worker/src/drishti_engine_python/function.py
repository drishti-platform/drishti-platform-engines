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

"""A pack function in Python: the ``@function`` decorator, the call's :class:`Ctx`, and :class:`FunctionEngine`, the engine of the
framework's derived function pools (``fn-<pack>-<pool>``).

::

    @function(name="path-sum", version=1, pure=True)
    def path_sum(ctx, values):            # the inputs by name, then the parameters by name, as keywords
        return pa.table({...})

The manifest (``pack.yaml``, ``python: {functions: [...]}``) declares the schema; the worker checks the table that comes back against it.
Nothing here imports pyarrow when the module loads.
"""
from __future__ import annotations

import json
import logging
import os
import sys
from types import MappingProxyType
from typing import Any, Callable

from . import contract, frames, manifest

_HOST: Callable[[str, bytes], tuple[str, bytes]] | None = None
_CANCELLED: Callable[[], bool] = lambda: False  # noqa: E731 - replaced by the worker in warm mode
HOST_TIMEOUT = 60.0
RESULT_FILE = "result.arrow"


def function(name: str, version: int, *, mergeable: bool = False, pure: bool = False, kind: str = "table"):
    """Marks a callable as the pack function ``name`` at ``version``; the manifest must say the same. Returns the callable unchanged."""

    def mark(fn):
        fn.__drishti_function__ = {"name": name, "version": version, "mergeable": mergeable, "pure": pure, "kind": kind}
        return fn

    return mark


def set_host_call(call: Callable[[str, bytes], tuple[str, bytes]] | None, cancelled: Callable[[], bool] | None = None) -> None:
    """The worker's: how ``Ctx.call`` reaches the host in this process (warm: the channel; a fork child: the per-call pipe)."""
    global _HOST, _CANCELLED
    _HOST = call
    _CANCELLED = cancelled or (lambda: False)


def _logger(pack: str, name: str, request_id: str) -> logging.Logger:
    log = logging.getLogger(f"drishti.fn.{pack}.{name}")
    if not log.handlers:
        h = logging.StreamHandler(sys.stderr)
        h.setFormatter(logging.Formatter("fn|%(hostlogger)s|%(function)s|%(request)s|%(message)s"))
        log.addHandler(h)
        log.propagate = False
        log.setLevel(logging.INFO)
    return logging.LoggerAdapter(log, {"request": request_id, "hostlogger": f"drishti.fn.{pack}", "function": name})  # type: ignore[return-value]


class Ctx:
    """What a function is handed first: the request, the scratch folder, the parameters, progress, the log, and :meth:`call`."""

    def __init__(self, req: contract.Request, ref: str, params: dict, progress: contract.Progress, pack: str, name: str,
                 inputs: contract.Inputs | None = None):
        self._inputs = inputs
        self.request_id = req.id
        self.function = ref
        self.scratch = req.scratch
        self.params = MappingProxyType(dict(params))
        self._progress = progress
        self._n = 0
        self.log = _logger(pack, name, req.id)

    def mapped(self, name: str) -> "frames.pa.Table":
        """The mapped table of input ``name`` as the host's file holds it (or its leased row range), without the row index: for a function that
        reads the whole table and picks its rows itself (:meth:`rows`). Refused when the input is the viewer's row subset: the rest of the
        table is not for this caller. A copied input has no mapped form (a :class:`ComputeError`)."""
        if self._inputs is None or not self._inputs.is_mapped(name):
            raise contract.ComputeError(f"input {name} is not a mapped input")
        return self._inputs.mapped(name)

    def rows(self, name: str) -> "frames.pa.Array | None":
        """The row index (an int32 array, ascending) the host leased for mapped input ``name``, or None when every row of the table is meant."""
        if self._inputs is None or not self._inputs.is_mapped(name):
            raise contract.ComputeError(f"input {name} is not a mapped input")
        return self._inputs.rows(name)

    def progress(self, fraction: float, words: str = "") -> None:
        """Says how far the function is (0 to 1), with ``words``."""
        self._progress.fraction(int(round(max(0.0, min(1.0, fraction)) * 1000)), 1000, words=words)

    def cancelled(self) -> bool:
        """True once the person has cancelled the call (a function that loops looks now and then)."""
        return bool(_CANCELLED())

    def call(self, ref: str, frames_: dict | None = None, **params: Any):
        """Calls the catalogue function ``ref`` (a Java one) as the person this call runs for; its table, or its scalar. The inputs are
        pyarrow tables by name; the host's refusal comes back as a :class:`ComputeError` in the host's words."""
        if _HOST is None:
            raise contract.ComputeError("this call cannot reach the host: ctx.call is offered inside a function call of a pool only")
        self._n += 1
        rel = f"cb/{self._n}"
        inputs = {}
        for name, table in (frames_ or {}).items():
            os.makedirs(os.path.join(self.scratch, rel, "in"), exist_ok=True)
            path = f"{rel}/in/{name}.arrows"
            frames.write_file(table, os.path.join(self.scratch, path))
            inputs[name] = path
        body = json.dumps({"ref": ref, "inputs": inputs, "params": params, "out": f"{rel}/out"}, separators=(",", ":")).encode("utf-8")
        code, answer = _HOST("function", body)
        if code:
            raise contract.ComputeError(f"{code}: {answer.decode('utf-8', 'replace')}")
        data = json.loads(answer.decode("utf-8"))
        if "table" in data:
            return frames.read(os.path.join(self.scratch, data["table"]))
        return data.get("value")


class FunctionEngine(contract.Engine):
    """Serves the functions of the manifest the worker was started with (``--functions FILE``); the request's ``function`` param is the
    reference and ``args`` the typed parameters."""

    kinds = ("function",)
    version = "1"

    def compute(self, req: contract.Request, inputs: contract.Inputs, progress: contract.Progress) -> contract.Result:
        ref = req.params.get("function")
        entry = manifest.loaded().get(ref)
        if entry is None:
            raise contract.ComputeError(f"this pool has no function {ref}")
        if entry.fn is None:
            raise contract.ComputeError(entry.words or f"{ref} is off")
        rec = entry.record
        args = dict(req.params.get("args") or {})
        kwargs: dict[str, Any] = {name: inputs.table(name) for name in rec.get("inputs", {})}
        kwargs.update(args)
        ctx = Ctx(req, ref, args, progress, manifest.pack(), rec["name"], inputs)
        table = manifest.check_output(entry.fn(ctx, **kwargs), rec.get("output", {}))
        frames.write_ipc_file(table, os.path.join(req.scratch, "out", RESULT_FILE))           # one Arrow IPC file: the host maps it and reads it in place
        return contract.Result(files=[RESULT_FILE])
