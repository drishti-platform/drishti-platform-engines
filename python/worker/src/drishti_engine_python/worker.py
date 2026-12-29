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

"""The python engine's worker process, started and watched by the host's one supervisor (engine API 0.1.2, wire version 1).

The supervisor starts ``<python> -I -B boot.py drishti_engine_python.worker --engines <module:Class,...>``; its ``boot.py`` puts its own folder
(``channel``, the wire, and ``guard``, the sandbox: the supervisor's, never shadowed) and the engine's code path on the module path, and
its environment says the mode, the isolation and the limits (``channel.settings()``). Calls arrive as frames: the op is the kind, the
body is the request as JSON (id, engine, params, user, scratch, inputs, ...), and the answer is a RESULT frame (the rows, tables, meta and
files as JSON) or an ERROR frame (a code and words). Data travels as Arrow files in the request's scratch folder: inputs in ``in/``, large
results in ``out/``. ``print`` in an engine goes to standard error, which the host logs; the channel is the only thing on standard output.

One call at a time. Two modes (the supervisor resolves ``auto``):

- **fork** (Linux, macOS): the engines are imported once here; each call runs in a forked child with a fresh copy of that memory, its own
  limits and the sandbox, and exits when done: nothing a call leaves behind reaches the next one. A cancel kills only the child.
- **warm** (Windows, where there is no fork): the call runs in this process; afterwards registered caches are cleared, the scratch folder
  released and the sandbox closed to writes. The supervisor replaces the worker after ``recycle-after`` calls or any exit (the pool says 1 for
  the code people write: its audit hook cannot be taken off, and the wire has no way for a worker to retire itself).
"""
from __future__ import annotations

import argparse
import _thread
import gc
import importlib
import json
import math
import os
import signal
import sys
import threading
import time
import traceback
import warnings

import channel  # the supervisor's wire (boot.py puts its folder first on the path)
import guard  # the supervisor's sandbox

from . import __version__, contract, frames, manifest
from .function import HOST_TIMEOUT, set_host_call  # the module, not the package's `function` (the decorator)

_OUT_NAME = "out"
_E_REFUSED = "PYT-4002"     # the code refused the request in words (a typed ComputeError)
MEMORY_PARAM = "memory-bytes"   # a pack function's own memory limit, sent by the host in the call's parameters (never above the pool's)
_E_LIMIT = "PYT-2072"       # a limit of the run: memory, CPU time, the sandbox
_E_FAILED = "ENG-9000"      # the code failed; the details are in the log
_E_CRASHED = "ENG-7001"     # the call's child died
_E_CANCELLED = "ENG-5010"


def _clean(v):
    """JSON values only: NaN and infinities become null, numpy scalars and memoryviews become numbers and lists."""
    if isinstance(v, float):
        return v if math.isfinite(v) else None
    if isinstance(v, dict):
        return {str(k): _clean(x) for k, x in v.items()}
    if isinstance(v, (list, tuple)):
        return [_clean(x) for x in v]
    if isinstance(v, (str, int, bool)) or v is None:
        return v
    if isinstance(v, memoryview):
        return [_clean(x) for x in v.tolist()]
    item = getattr(v, "item", None)  # numpy scalar, without importing numpy
    if callable(item):
        try:
            return _clean(item())
        except (TypeError, ValueError):
            pass
    tolist = getattr(v, "tolist", None)
    if callable(tolist):
        return _clean(tolist())
    return str(v)


def load_engines(entries: list[str]) -> dict:
    engines = {}
    for entry in entries:
        module, _, cls = entry.partition(":")
        obj = getattr(importlib.import_module(module), cls)
        engines[entry] = obj() if isinstance(obj, type) else obj
    return engines


def _watch_memory(limit: int, interval: float = 0.25):
    """Warm mode: ends the worker (``guard.EXIT_MEMORY``, as the pool's watchdog does) when its resident private memory passes ``limit`` while one call
    runs; returns the event that stops the watch when the call is over."""
    stop = threading.Event()

    def watch():
        while not stop.wait(interval):
            used = guard.resident_private_bytes()
            if used is not None and used > limit:
                sys.stderr.write(f"engine-python: resident memory above the function's limit of {limit >> 20} MB; the worker stops\n")
                sys.stderr.flush()
                os._exit(guard.EXIT_MEMORY)

    threading.Thread(target=watch, name="drishti-call-memory-watch", daemon=True).start()
    return stop


class Worker:
    def __init__(self, args, ch: "channel.Channel", settings: dict, isolation: dict):
        self.args = args
        self.ch = ch
        self.settings = settings
        self.mode = settings["mode"] if settings["mode"] in ("fork", "warm") else ("fork" if hasattr(os, "fork") else "warm")
        if self.mode == "fork" and not hasattr(os, "fork"):
            self.mode = "warm"
        self.isolate = settings["isolation"]
        self.memory = int(settings["memory"])
        self.cpu_seconds = int(settings["cpu_seconds"])
        self.engines = load_engines(args.engines.split(","))
        self.first = args.engines.split(",")[0]
        self.sandbox = guard.Sandbox()
        self.home = os.getcwd()
        self.isolation = isolation
        self.child = 0                                     # the forked child of the call being run (fork mode)
        self.cancelled = False

    # ------------------------------------------------------------------------------------------------------- one call
    def execute(self, call_id: int, msg: dict, mapped: dict | None = None, fds: dict | None = None) -> None:
        """Runs one call and sends its result or error (in the fork child, or in this process when warm). ``mapped`` are the request's leases
        (without their paths) and ``fds`` their open descriptors, made before the sandbox closed; the call's inputs own and close them."""
        rid = msg["id"]
        scratch = msg["scratch"]
        req = contract.Request(id=rid, kind=msg.get("kind", ""), params=msg.get("params") or {}, user=msg.get("user", ""),
                               roles=tuple(msg.get("roles") or ()), view_signature=msg.get("viewSignature", ""),
                               cls=msg.get("cls", "interactive"), seed=int(msg.get("seed") or 0), scratch=scratch,
                               chunk=msg.get("chunk"))
        inputs = contract.Inputs(scratch, msg.get("inputs") or {}, mapped, fds, msg.get("maxInputRows"))

        def report(d):
            done, of = d.get("done"), d.get("of")
            frac = min(1.0, done / of) if isinstance(done, (int, float)) and isinstance(of, (int, float)) and of > 0 else 0.0
            self.ch.progress(call_id, frac, json.dumps(_clean(d), separators=(",", ":"), allow_nan=False))

        progress = contract.Progress(report)
        self.sandbox.refused = None
        try:
            entry = msg.get("engine") or self.first
            eng = self.engines.get(entry)
            if eng is None:
                raise contract.ComputeError(f"this pool has no engine {entry}")
            if req.kind == contract.HEALTH_KIND:             # the shell's own question: the engine's verdict, never one of its computations
                state, reasons = contract.health_of(eng)
                self.ch.result(call_id, _body({"rows": [], "tables": {}, "files": {}, "meta": {"state": state, "reasons": reasons}}))
                return
            kinds = tuple(getattr(eng, "kinds", ()) or ())
            if kinds and req.kind not in kinds:
                raise contract.ComputeError(f"the engine computes {', '.join(kinds)}, not '{req.kind}'")
            result = eng.compute(req, inputs, progress)
            body = _body(self._answer(scratch, result))     # a result that is a view of a map is read while this writes it: check after, not before
            if fds:                                            # a store rewritten in place during the call must never give a silent wrong number
                try:
                    guard.check_leases(mapped, fds)
                except PermissionError as e:
                    raise contract.ComputeError(str(e)) from None
                except OSError:                                # a descriptor the function closed (EBADF) is refused the same way
                    raise contract.ComputeError("a leased file could not be checked") from None
            self.ch.result(call_id, body)
        except contract.ComputeError as e:
            self.ch.error(call_id, _E_REFUSED, str(e))
        except KeyboardInterrupt:
            self.ch.error(call_id, _E_CANCELLED, "the call was cancelled")
        except MemoryError:
            self.ch.error(call_id, _E_LIMIT, "the computation passed its memory limit")
        except Exception as e:  # noqa: BLE001 - every other failure is "failed", its traceback to the log only
            if self.sandbox.refused is not None:
                self.ch.error(call_id, _E_LIMIT, f"the compute sandbox refused {self.sandbox.refused}")
            else:
                sys.stderr.write(f"engine-python {rid}: the engine failed\n{traceback.format_exc()}")
                sys.stderr.flush()
                self.ch.error(call_id, _E_FAILED, f"the computation failed (request {rid}; the details are in the server's log)")
        finally:
            inputs.close()

    def _answer(self, scratch: str, result) -> dict:
        if isinstance(result, dict):
            result = contract.Result(**result)
        elif isinstance(result, list):
            result = contract.Result(rows=result)
        elif not isinstance(result, contract.Result):
            raise TypeError("an engine returns a Result")
        tables = {}
        if result.tables:
            out = os.path.join(scratch, _OUT_NAME)
            os.makedirs(out, exist_ok=True)
            for name, t in result.tables.items():
                if not isinstance(name, str) or not name.replace("-", "").replace("_", "").replace(".", "").isalnum():
                    raise contract.ComputeError(f"a result table's name is letters, digits, dots, hyphens and underscores, not '{name}'")
                rel = f"{_OUT_NAME}/{name}.arrows"
                path = os.path.join(scratch, _OUT_NAME, name + ".arrows")
                frames.write_file(t, path)
                tables[name] = rel
        files = {}
        for name in result.files or []:
            if not isinstance(name, str) or not name.replace("-", "").replace("_", "").replace(".", "").isalnum() or name.startswith("."):
                raise contract.ComputeError(f"a result file's name is letters, digits, dots, hyphens and underscores, not '{name}'")
            if not os.path.isfile(os.path.join(scratch, _OUT_NAME, name)):
                raise contract.ComputeError(f"the engine names a result file it did not write: {name}")
            files[name] = f"{_OUT_NAME}/{name}"
        meta = dict(result.meta or {})
        return {"rows": result.rows, "tables": tables, "meta": meta, "files": files}

    # ------------------------------------------------------------------------------------------------------- the two modes
    def on_cancel(self, call_id: int) -> None:
        """Called on the channel's reader thread: stops the call's child (fork), or interrupts the call (warm)."""
        self.cancelled = True
        if self.mode == "fork":
            if self.child > 0:
                try:
                    os.kill(self.child, signal.SIGKILL)
                except OSError:
                    pass
        else:
            _thread.interrupt_main()

    def call_memory(self, msg: dict) -> int:
        """The resident-private-memory limit of this call: a function's own ``memory`` (the host sends it as the parameter ``memory-bytes``) if it
        is lower than the pool's, never higher; the pool's when the function names none (0: no limit)."""
        own = (msg.get("params") or {}).get(MEMORY_PARAM)
        own = int(own) if isinstance(own, (int, float)) and not isinstance(own, bool) and own > 0 else 0
        return min(own, self.memory) if own and self.memory > 0 else (own or self.memory)

    def run_forked(self, call) -> None:
        msg = json.loads(call.body.decode("utf-8"))
        limit = self.call_memory(msg)
        go_r, go_w = os.pipe()
        ans_r, ans_w = os.pipe()
        cb_r, cb_w = os.pipe()                                 # the host's answers to the child's host calls (wire types 9 and 10)
        self.ch.relay_answers(call.id, cb_w)
        self.cancelled = False
        parent = os.getpid()
        pid = os.fork()
        if pid == 0:
            code = 0
            try:
                _die_with_parent(parent)
                os.close(go_w)
                os.close(ans_r)
                os.close(cb_w)
                proto_fd, cid = self.ch.fileno(), call.id
                set_host_call(lambda name, body: channel.host_call_fd(proto_fd, cb_r, cid, name, body, HOST_TIMEOUT))
                os.read(go_r, 1)  # wait until the parent has said "started": frames never interleave
                os.close(go_r)
                signal.signal(signal.SIGTERM, signal.SIG_DFL)
                os.chdir(msg["scratch"])
                leases = msg.pop("mapped", None) or {}
                guard.set_limits(limit, int(msg.get("cpuSeconds") or self.cpu_seconds), mapped=sum(int(x["size"]) for x in leases.values()))
                fds, refusal = _open_leases(leases)               # before the sandbox: its rules hold no path of the host's, so code can never reopen one
                mapped = _without_paths(leases)
                self.sandbox.scratch = msg["scratch"]
                if refusal is None:
                    if self.isolate == "strict":
                        guard.restrict_files(msg["scratch"])      # the kernel's own rule (Landlock), before any engine code
                    self.sandbox.install()
                    self.execute(call.id, msg, mapped, fds)
                else:
                    self.ch.error(call.id, _E_REFUSED, refusal)
                os.write(ans_w, b"1")                              # the answer (result or error) is out
            except BaseException:  # noqa: BLE001 - the child must never return into the parent's loop
                code = 70
                try:
                    sys.stderr.write(traceback.format_exc())
                    sys.stderr.flush()
                except BaseException:  # noqa: BLE001
                    pass
            finally:
                os._exit(code)
        os.close(go_r)
        os.close(ans_w)
        os.close(cb_r)
        self.child = pid
        self.ch.started(call.id, pid)
        os.write(go_w, b"g")
        os.close(go_w)
        status, killed = guard.ChildWatch(pid, limit, exit_fd=ans_r).wait()   # the parent watches the child's resident private memory
        self.child = 0
        self.ch.relay_answers(call.id, None)
        os.close(cb_w)
        answered = os.read(ans_r, 1) == b"1"
        os.close(ans_r)
        if self.cancelled:
            self.ch.error(call.id, _E_CANCELLED, "the call was cancelled")
        elif killed:
            self.ch.error(call.id, _E_LIMIT, f"resident memory above the limit of {limit >> 20} MB")
        elif os.WIFSIGNALED(status):
            sig = os.WTERMSIG(status)
            if sig == signal.SIGXCPU:
                self.ch.error(call.id, _E_LIMIT, "the computation passed its CPU-time limit and was stopped")
            elif sig == signal.SIGKILL:
                self.ch.error(call.id, _E_LIMIT, "the computation was killed (memory or a limit of the machine)")
            else:
                name = signal.Signals(sig).name if sig in signal.Signals._value2member_map_ else f"signal {sig}"
                self.ch.error(call.id, _E_CRASHED, f"the computation crashed ({name})")
        elif os.WEXITSTATUS(status) != 0:
            self.ch.error(call.id, _E_CRASHED, f"the computation crashed (exit code {os.WEXITSTATUS(status)})")
        elif not answered:
            self.ch.error(call.id, _E_CRASHED, "the computation crashed (it ended without an answer)")

    def run_warm(self, call) -> None:
        msg = json.loads(call.body.decode("utf-8"))
        self.cancelled = False
        fds: dict = {}
        set_host_call(lambda name, body: self.ch.host_call(call.id, name, body, HOST_TIMEOUT), lambda: self.cancelled)
        limit = self.call_memory(msg)
        stop = _watch_memory(limit) if limit != self.memory else None   # the pool's own limit is watched all the time; a function's lower one for this call
        try:
            os.chdir(msg["scratch"])
            self.sandbox.scratch = msg["scratch"]
            leases = msg.pop("mapped", None) or {}
            opened, refusal = _open_leases(leases)
            fds.update(opened)
            if refusal is None:
                self.execute(call.id, msg, _without_paths(leases), fds)
            else:
                self.ch.error(call.id, _E_REFUSED, refusal)
        finally:
            if stop is not None:
                stop.set()
            for fd in list(fds.values()):                      # what Inputs.close did not already close and empty (the dict is shared)
                try:
                    os.close(fd)
                except OSError:
                    pass
            set_host_call(None)
            self.sandbox.scratch = None
            try:
                os.chdir(self.home)
            except Exception:  # noqa: BLE001 - an item's audit hook (it cannot be taken off) refuses the way back: the worker is retired
                if not contract.must_retire():
                    raise
            contract.clear_caches()
            gc.collect()

    def serve(self) -> int:
        warm = self.mode == "warm"
        if warm:
            guard.start_watchdog(self.memory)
            self.sandbox.install()  # after the engines' imports, before any call
        loaded = manifest.loaded()
        extra = {"functions": f"{sum(1 for e in loaded.values() if e.fn is not None)}/{len(loaded)}"} if self.args.functions else {}
        self.ch.ready(mode=self.mode, sdk=__version__, isolation=self.isolate, cgroup="yes" if guard.cgroup_v2_delegated() else "no", **self.isolation, **extra,
                      engines=",".join(f"{k}={'+'.join(getattr(v, 'kinds', ()) or ())}" for k, v in self.engines.items()))
        for call in self.ch.calls(on_cancel=self.on_cancel):
            self.ch.running(call)
            try:
                try:
                    (self.run_warm if warm else self.run_forked)(call)
                except KeyboardInterrupt:                           # a cancel that came between two statements
                    self.ch.error(call.id, _E_CANCELLED, "the call was cancelled")
                except (ValueError, KeyError) as e:                 # a body that is not a request: the host's bug, said in words
                    self.ch.error(call.id, "ENG-7002", f"the call's body is not a request ({type(e).__name__})")
            finally:
                self.ch.running(None)
        return 0


def _open_leases(leases: dict) -> tuple[dict, str | None]:
    """The descriptors of the request's leases (:func:`guard.open_leases`), or ``({}, words)`` when one cannot be opened or is not the file the host checked."""
    try:
        return guard.open_leases(leases), None
    except PermissionError as e:
        return {}, str(e)
    except OSError as e:
        return {}, f"a leased file could not be opened ({e.strerror or e})"


def _without_paths(leases: dict) -> dict:
    """The leases as the call's code may see them: no path of the host's (the descriptor is the only way to the bytes)."""
    return {name: {k: v for k, v in lease.items() if k != "path"} for name, lease in leases.items()}


def _die_with_parent(parent: int) -> None:
    """Linux: the request's child gets SIGKILL when its worker dies (PR_SET_PDEATHSIG), so a worker killed by the host or the machine's memory
    killer does not leave its request running on and answering no one. Elsewhere the supervisor's kill of the worker's descendants is what there is."""
    if sys.platform.startswith("linux"):
        try:
            import ctypes  # noqa: WPS433

            ctypes.CDLL(None, use_errno=True).prctl(1, int(signal.SIGKILL), 0, 0, 0)
        except (OSError, AttributeError):
            pass
    if os.getppid() != parent:                                 # the worker died between the fork and now
        os._exit(70)


def _body(m: dict) -> bytes:
    return json.dumps(_clean(m), separators=(",", ":"), allow_nan=False).encode("utf-8")


THREAD_VARIABLES = ("OMP_NUM_THREADS", "OPENBLAS_NUM_THREADS", "MKL_NUM_THREADS", "NUMEXPR_NUM_THREADS", "POLARS_MAX_THREADS")


def cap_threads(n: int, environ=None) -> None:
    """Caps the threads of native libraries (OpenMP, OpenBLAS, MKL, NumExpr, Polars) at ``n`` for this worker and what it forks: without it one
    numpy call takes every core of the node. Set before an engine imports anything; the kernel's ``python.pool.threads`` is the one source."""
    environ = os.environ if environ is None else environ
    for name in THREAD_VARIABLES:
        environ[name] = str(max(1, int(n)))


def host_site_folders() -> list:
    """The node Python's own site-packages folders (what ``host-requires`` libraries live in), in the order ``site`` knows them."""
    import site
    out = []
    try:
        out.extend(site.getsitepackages())
    except AttributeError:  # an old isolated-environment site module
        pass
    user = site.getusersitepackages() if site.ENABLE_USER_SITE else None
    if user:
        out.append(user)
    return [f for f in out if os.path.isdir(f)]


def main(argv=None) -> int:
    p = argparse.ArgumentParser(prog="drishti_engine_python.worker")
    p.add_argument("--threads", type=int, default=0, help="cap the threads of native libraries (OMP, OpenBLAS, MKL, NumExpr, Polars); 0: no cap")
    p.add_argument("--host-site", action="store_true", help="put the node Python's own site-packages after everything else on the module path")
    p.add_argument("--engines", required=True, help="module:Class[,module:Class...]")
    p.add_argument("--path", action="append", default=[], help="a folder put on the module path (a locked environment's libraries, an administrator's engines)")
    p.add_argument("--functions", default=None, help="the manifest (JSON) of a pack's functions, written by the host (functions pools only)")
    args = p.parse_args(argv)
    if args.threads > 0:
        cap_threads(args.threads)                             # before any engine import: OpenBLAS reads its variable when it loads
    for folder in reversed(args.path):
        sys.path.insert(0, folder)
    if args.host_site:                                         # after the SDK, the module's vendored site and its packages: the module's own win
        for folder in host_site_folders():
            if folder not in sys.path:
                sys.path.append(folder)
    warnings.filterwarnings("ignore", message=".*multi-threaded.*fork.*", category=DeprecationWarning)
    proto = os.fdopen(os.dup(1), "wb")
    os.dup2(2, 1)  # print() in an engine, and any library's write to descriptor 1, goes to standard error, never into the wire
    sys.stdout = sys.stderr
    words = frames.need()
    if words is not None:                                      # no pyarrow: say so in words and stop, before any request
        sys.stderr.write(words + "\n")
        return 3
    settings = channel.settings()
    started = time.monotonic()
    isolation: dict = {}
    if settings["isolation"] == "strict":                      # before the engines' imports start any thread: unshare needs one thread
        mode = settings["mode"] if settings["mode"] in ("fork", "warm") else ("fork" if hasattr(os, "fork") else "warm")
        why = guard.strict_unavailable(mode)
        if why is None:
            try:
                isolation.update(network=guard.leave_network(), files=f"landlock {guard.landlock_abi()}")
            except OSError as e:
                why = f"the network namespace could not be made ({e})"
        if why is not None:
            sys.stderr.write("the strict sandbox is not available on this machine: " + why + "\n")
            return 3
    words = frames.load()                                      # after the sandbox: pyarrow's threads may start now
    if words is not None:
        sys.stderr.write(words + "\n")
        return 3
    ch = channel.Channel(stdout=proto)
    try:
        if args.functions:                                     # the pack's functions: imported once here, checked against the manifest
            manifest.activate(args.functions, args.path)
        worker = Worker(args, ch, settings, isolation)
    except BaseException as e:  # noqa: BLE001 - say why, then stop
        sys.stderr.write(traceback.format_exc())
        sys.stderr.write(f"the engines could not be loaded: {type(e).__name__}: {e}\n")
        return 3
    sys.stderr.write(f"engine-python {settings['name']}: ready in {time.monotonic() - started:.3f}s ({worker.mode})\n")
    frames.prime()                                             # pyarrow's one-time probe, before any fork (pandas kept out)
    return worker.serve()


if __name__ == "__main__":
    status = main()
    sys.stderr.flush()
    os._exit(status)  # the channel's reader may still be blocked on input: leave without interpreter finalization (it aborts on that lock)
