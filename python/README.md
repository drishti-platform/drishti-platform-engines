---
# Copyright (c) 2026 Ashutosh Sinha <ajsinha@gmail.com>. All rights reserved. Proprietary: see LICENSE.
name: python
summary: "The platform python engine (EN-54): one engine on one process pool for every approved Python (measures, columns, transforms, visuals, notebook cells, custom aggregates)."
status: built in the Java reactor; passes its kit and the repository guards
modules:
  - "engine (ONE JAR: descriptor, worker package, pool and binding, registered PythonEngine)"
  - "worker (Python package drishti_engine_python, tests)"
lifecycle: init(EngineContext), start() pool up, suspend() no new work, resume() cheap, shutdown() idempotent, no process left
---

# python engine

* Approved code is an INPUT (`code`, contract `platform/code-item@1`: name, version, hash, text, interface, entry, packages); only approved
  code is a row, the text is held to its SHA-384, the hash is in every row (`CODE`) and note. Frames are an OPEN input read as the caller.
* Outputs: `measure`, `column`, `transform`, `visual`, `cell`, `function` (start/add/merge/finish, shards proven equal to one pass), `check`.
* Explain: one `opaque` step per measure cell naming the code and its hash and the workbook cell holding the value (counted by the kit).
* Pools: one supervised set of worker processes a pool, on the host's worker seam (`EngineContext.workers()`): the
  engine holds a `Worker`, never a process, thread or interpreter path. The unnamed pool `default` is the engine's own options (standard
  sandbox); each entry of the option `pools` is a named pool (`workers {min,max}`, `memory-mb`, `cpu-seconds`, `mode`, `isolation`,
  `timeout-seconds` (the budget of a request that names no deadline; its own deadline replaces it), `batch-share`, `engines`, ...; an unknown key is refused in words). The pool `python` runs the code people write: strict
  and fork on Linux, **off in words** (`ENG-7004`) where the host does not offer the strict sandbox (Windows, macOS); one pool off never
  turns another off. `auto` and the isolation default are resolved from what the host offers, not from the operating system.
* Memory: `memory-mb` is a limit on resident private memory (Linux `RssAnon + RssShmem + VmSwap`, Windows `PrivateUsage`, macOS `ri_phys_footprint`). Clean pages of mapped files (leased host files) do not count; a fork child over the limit is killed by its parent (`PYT-2072` "resident memory above the limit of N MB"), a warm worker exits with code 86 (`ENG-7001`). No cgroup is used; the ready line reports `cgroup=yes|no`.
* The engine keeps one person's cap (`max-inflight-per-user`: a request over it waits to its deadline, then `ENG-5001`); the supervisor
  orders the rest (interactive before event before batch, batch at most its share), enforces wall time and cancel (fork: the child only),
  and answers a worker's exit as `ENG-7001` with a retry time (the next call starts a new one). Round robin among waiting people is not kept.
* Wire: the worker speaks the supervisor's frames (`channel.py`): the op is the output's kind, the body the request as JSON, the answer
  a result (rows, tables, meta, files as JSON) or an error (`PYT-4002` a refusal in words, `PYT-2072` a limit, `ENG-9000` the code failed).
  `boot.py`, `channel.py` and `guard.py` (the sandbox) are the supervisor's, first on the worker's path; this repository has no copy.
  The worker's tests find them in `DRISHTI_WORKER_LIB` (a folder) or `DRISHTI_ENGINE_HOST_JAR` (the engine-host JAR), else a drishti-api checkout beside this one.
* Hand-over: table files (the host's Arrow IPC streams, `EngineContext.tableFiles()`) in a per-request private scratch folder, in and out; the engine links no Arrow class. The worker reads and writes them with **pyarrow, which it requires**: a worker on an interpreter without it stops in words naming the install command; setup only checks, nothing is installed automatically. On a host that writes no table files the engine is off in words (`ENG-7006`).
* Kit cases recorded from Drishti's tests: `engine/tck/cases/python/items.yaml`; worker tests in `worker/tests`.
* One JAR, no third-party code inside it (the kit's scan reads every class): the pool starts no process (the host's worker seam does); no Arrow in it either. The kit runs on the packaged JAR; `DRISHTI_PYTHON` names the interpreter the kit's host uses (it needs pyarrow).

## The Python runtime: the worker package and its two hosts

The Python runtime is ONE package, `drishti_engine_python` (`python/worker/src`). Two hosts start it: the python engine (through the host's
worker seam) and the Drishti framework (its compute pools, the pivot-function pool and module Python). Answers are the same in both.

* **The files.** `python/worker/src/index.txt` lists the package's files, one per line, and nowhere else. The engine's `Sdk` and the framework's
  `Sdk` both read it; adding a module to the package is adding a line there. A test (`test_index.py`, `SdkTest`) checks the list against the sources.
* **The artifact.** `engines-python` carries the package under `engine-python-worker/`. The plain jar goes to `lib/engines`; the `worker`
  classifier jar holds the package and `index.txt` only (resources, no class, so one copy of an engine's classes holds) and goes on a host's class path.
* **The contract.** `Engine`, `Inputs`, `Progress`, `Request`, `Result`, `ComputeError`, `register_cache`, `retire_worker`. `Inputs.table()` is a
  `pyarrow.Table`; result tables are `pyarrow` tables (`string`, `int64`, `float64`, `bool`; never `large_string` or `string_view`).
  **pyarrow is required**: a worker without it says so in words and exits with code 3, before any request.
* **The worker command.** `boot.py drishti_engine_python.worker --engines m:C[,..] [--path DIR]... [--threads N] [--host-site]`, wire version 1.
  `--path` folders go in front of the module path (in the order given), `--host-site` appends the interpreter's own site-packages after everything
  else, `--threads` caps OpenMP, OpenBLAS, MKL, NumExpr and Polars threads before any import. The pivot-function worker is
  `boot.py drishti_engine_python.pivot_fn`, one call per frame on the same channel.
* **The codes.** `PYT-4002` a refusal in words, `PYT-2072` a limit, `PYT-2073` the sandbox, `ENG-9000` a failure, `ENG-7001` a crashed call,
  `ENG-5010` cancelled; Python items report problems as `PYT-2070`. A host translates them in one place (the framework: `Pool.refused`).
* **Tests.** `cd python/worker && python -m pytest tests` with `DRISHTI_ENGINE_HOST_JAR` naming the engine-host jar (it carries the supervisor's
  `boot.py`, `channel.py`, `guard.py`).
* **Priming.** Before it serves, the worker does pyarrow's one-time first conversion of Python values (`frames.prime()`), so a forked child does not pay for it; the probe's `pandas` import is blocked while it runs, so pandas stays out of the worker unless an engine imports it.
