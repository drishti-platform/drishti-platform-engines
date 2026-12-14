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
  `ENG-5010` cancelled; `PYT-4003` (a pack function's table does not match its declared schema, the column named; sent as the words of a `PYT-4002` refusal and read by the framework, so it is not one of the python engine's declared codes); Python items report problems as `PYT-2070`. A host translates them in one place (the framework: `Pool.refused`).
* **Tests.** `cd python/worker && python -m pytest tests` with `DRISHTI_ENGINE_HOST_JAR` naming the engine-host jar (it carries the supervisor's
  `boot.py`, `channel.py`, `guard.py`).
* **Priming.** Before it serves, the worker does pyarrow's one-time first conversion of Python values (`frames.prime()`), so a forked child does not pay for it; the probe's `pandas` import is blocked while it runs, so pandas stays out of the worker unless an engine imports it.

## Pack functions: write, declare, call

A pack can carry Python functions that any caller of the server's function catalogue calls by name: a person in a Sutra expression, a
Java engine, another pack. A caller cannot tell the language. This section is the one home of the contract.

**1. Write the function** in a package folder under the pack's python folder (the folder named by `python.dir`, default `python/`). The
package has at least one dot in its entry (`compute_demo_fns.paths:path_sum`): a top-level `*.py` file there is a Calc snippet, never a function.

```python
import pyarrow as pa
import pyarrow.compute as pc
from drishti_engine_python import function

@function(name="path-sum", version=1, pure=True)
def path_sum(ctx, values):
    s = pc.sum(values["PNL"]).as_py()
    return pa.table({"SUM": pa.array([s], pa.float64()), "WORST": pa.array([pc.min(values["PNL"]).as_py()], pa.float64())})
```

* `@function(name, version, *, mergeable=False, pure=False, kind="table")` sets metadata and returns the function unchanged; the worker checks
  that it equals the manifest and turns the function off, in words, when it does not.
* The function gets `ctx` first, then each declared input (a `pyarrow.Table`, memory-mapped) and each declared parameter as keywords. It returns a
  `pyarrow.Table`: the declared columns are kept in the declared order, extra columns are dropped, a missing column or one of another Arrow type
  is `PYT-4003` naming the column. Types are `float64`, `int64`, `bool`, `utf8`.
* `ctx.request_id`, `ctx.function`, `ctx.scratch`, `ctx.params` (read only), `ctx.progress(fraction, words)`, `ctx.cancelled()`, `ctx.log`
  (a logger named `drishti.fn.<pack>.<name>` on standard error), and `ctx.call(ref, frames, **params)`.
* `ctx.call("vector-stats/row-mad@1.0", {"values": table}, k=2)` calls a Java function of the catalogue as the person this call runs for
  (wire frames 9 and 10 of the worker channel: the host answers inside the call's deadline); the answer is a table or a scalar, and a refusal is a
  `ComputeError` in the host's words. A Python target is refused ("ctx.call reaches Java functions only").

**2. Declare it** in `pack.yaml`, beside the Calc snippet keys of the same `python:` key (one key, no second):

```yaml
python:
  version-range: ">=3.10"
  requires:
    - { name: pyarrow, range: ">=15" }
  functions:
    - name: path-sum
      version: 1
      entry: compute_demo_fns.paths:path_sum
      title: Book path sum
      inputs: { values: { columns: { PNL: float64 }, rows: 50000 } }
      output: { columns: { SUM: float64, WORST: float64 } }
      kind: table          # the only kind this release offers
      pure: true           # a Sutra expression reaches pure functions only
      pool: functions      # a pool of config/compute/compute.yaml; the function runs in its derived pool fn-<pack>-<pool>
      timeout: 30s
      memory: 1GB
      people: true         # callable by people holding functions:<pack>; otherwise only this pack's own code
```

A function's other keys: `params` (`name: { type: float64, default: 1.0, min: 0, max: 10 }`), `mergeable`, `needs` (names from `requires`).
A typo in a key, a duplicate (name, version), a top-level entry or a missing module turns that function off in words; the others stay on. The
reference is `<pack>/<name>@<version>`.

**3. Packages.** `requires` entries are checked when the pack registers, by a supervisor job (`drishti_engine_python.packages`) that reads
`importlib.metadata` and never imports the package; a version is compared by its release numbers only (pre-release and local tags are ignored).
`optional: true` turns off only the functions whose `needs` name it. A function that lacks a package is off with the exact offline command, for
example `pip install --no-index --find-links <wheel folder> "numpy>=1.26"`. Nothing is installed, ever.

**4. Switch it on and call it.** `compute.enabled: true` (it is off as shipped: every function is then listed off with "compute is off"). Then
in a Sutra expression `call('compute-demo/path-sum@1', {values: $.STRIPS[*]})` returns the records, as the person who asks (a function that is
not `pure` is refused there). The tutorial's code is the compute-demo pack's function, run by `PythonFunctionsTest`.

The worker flag is `--functions FILE` (the manifest the host wrote); its ready words gain `functions=<on>/<declared>`.

## The frame engine (Polars)

`drishti_engine_python.frame:PolarsFrameEngine` (kind `frame`) runs a plan of the frame contract of Drishti Math (plan format version 1, `docs/FRAME-CONTRACT.md` in drishti-math) in Polars.
It is Drishti's own translator, never people's code; it needs `polars>=2.0,<3` and `pyarrow>=15` in the interpreter (tested with Polars 2.2.0) and installs nothing. A worker without Polars starts, and a
frame call answers `PYT-4002: the frame engine needs polars>=2.0,<3 in <python>; install it: <python> -m pip install --no-index --find-links <wheel folder> "polars>=2.0,<3"`.

* **A call.** The `plan` parameter holds the canonical plan JSON; each source is a table input of that name; `streaming: true` runs Polars' streaming engine (a pivot's input must still fit memory); `probe: true`
  answers `capabilities()` in `meta` (the Polars version, whether 128-bit integer arithmetic works, the operations that are unsupported). The answer is `out/result.arrow`, an Arrow IPC file with **one record batch** of the
  contract's four types (float64, int64, bool, utf8); `meta` holds `rows` and `polars`.
* **Where Polars differs, the translator sets the option** (it never fixes a result up afterwards): groups in order of first appearance, joins in left order with matches in right order and null keys never matching,
  `-0.0` and `0.0` one key, NaN after every number in a sort and in `max` (and `min` only when there is no number), comparisons with NaN false (`ne` true), `std` and `var` with their `ddof`, the quantile rule R7, a
  rolling window that is null until it is full, and int64 `add`, `sub`, `mul`, `neg`, `abs`, `sum`, `cum_sum` and `rolling_sum` worked in 128 bits and cast back strictly, so an overflow is an error and never a wrap
  (`integer overflow`). A `median` or `quantile` over NaN, a cast that does not fit, and an as-of join over a null, a NaN or an unsorted key are refused in the contract's words, all with the code `PYT-4002`.
* **What it does not run.** Polars has one quantile rule the contract shares exactly, R7; rules R1 to R6, R8 and R9 are listed unsupported by the host's engine (`unsupported(plan)`) and run on the Java frame engine.
  The schema checks (an unknown column, a wrong type) are made on the Java side before a plan is sent.
* **Same answers as Java.** `tests/data/frame-core.jsonl` is a copy of the Java engine's parity fixture (`parity/core.jsonl` in drishti-math); `test_frame_translate.py` runs every supported case through the translator
  and compares under the fixture's rules. The Polars tests carry the marker `polars` and fail, never skip, when Polars is missing.
* `drishti_engine_python.frame_cli` runs a plan on files in process and prints the time of the collect and of the write apart; the benchmark uses it to measure the hop to the worker. It is not a product command.
