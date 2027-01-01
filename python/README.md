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

## Hosting your own engine: the worker shell (`engines-worker`)

An engine written in Python needs no Java of its own. Two ways carry its class (a `drishti_engine_python.contract.Engine`) to the shell:

- **In a Drishti module, no JAR:** the module names the class in its manifest (`engines: {python: [{id, entry}]}`) and the server makes the one generic
  engine, `SuppliedWorkerEngine`, from the descriptor and the module's checked files. No Java is written, generated or built. This is the way for a new module.
- **In an engine JAR**, for a host that installs JARs:

The package a worker runs is written into a folder named by its digest. A folder an earlier run left is compared file by file and written again when anything differs.

**Limitation:** the digest covers the package, not the node's Python interpreter or the libraries installed in it.

The JAR holds one generated class, `class XEngine extends WorkerEngine` whose constructor names the worker, `python:<module>:<Class>` (the class is a `drishti_engine_python.contract.Engine`), the descriptor (which leaves `worker:` out: the engine host pairs a descriptor with its class only without it), and the author's package under `engine-code/` (listed in `engine-code/index.txt`, one relative file a line). `WorkerEngine` (module `java/engines-worker`) asks the host's worker seam for the pools, hands each output's inputs over as table files, calls the output's name on the class and reads its table back. It names no language: `WorkerKinds` is the one table (`python` today), so a Rust worker is a new row plus a frame loop that passes the same TCK cases.

- **Options** are the python engine's pool vocabulary (`workers-max`, `memory-mb`, `timeout-seconds`, ...), all optional; `column-types: ["INPUT.COLUMN:type"]` types the non-text columns handed over.
- **Health:** define `health(self) -> (state, reasons)` on the class (`UP`, `DEGRADED`, `DOWN`); the worker answers the `health` call kind with it and `WorkerEngine.probe()` keeps the verdict for `health()`.
- **Conformance:** the cases under `java/engines-worker/tck/` are the worker conformance a future worker kind must pass.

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
  is `PYT-4003` naming the column. The result is written once, as one Arrow IPC *file* (`out/result.arrow`), which the host maps and reads in place. The type words are the table under "Types" below.
* `ctx.request_id`, `ctx.function`, `ctx.scratch`, `ctx.params` (read only), `ctx.progress(fraction, words)`, `ctx.cancelled()`, `ctx.log`
  (a logger named `drishti.fn.<pack>.<name>` on standard error; the host logs it under `drishti.fn.<pack>`), and `ctx.call(ref, frames, **params)`.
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
      memory: 1GB         # resident private memory of one call: the call is killed above it (PYT-2072); never above its pool's limit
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

**5. When a function fails.** The host applies two rules, per function reference and per node, in memory:

* **Retry.** A function declared `pure: true` whose worker crashed (the process exited) is run once more in the same call; the audit line says
  `ok retried` or `failed <code> retried`. A time-out, a limit passed, the function's own error and a refusal are never retried; nor is a function
  that is not pure.
* **Switch-off.** A crash, a limit passed or a time-out counts one; any answered call (a result, or the function's own error) sets the count back to 0.
  At three in a row the function is off, with the words `switched off after 3 failures in a row (last: <code> <words>) at <time>; an administrator
  switches it on again (Admin → Compute → Functions)`. It stays off until an administrator switches it on again (Admin → Compute → Functions, or
  `python tools/drishti.py compute functions clear <ref> --reason <why>`) or the server restarts. A pack's package check can be run again the
  same way (`compute functions check <pack> --reason <why>`).

**Large inputs without copies.** An input a function declares with `mapped: true` (and `rows: unbounded`) may be handed over as a *lease*: a file
the host owns, which the worker opens read-only and maps, so the function reads the host's bytes in place. The function cannot tell: it still
gets `values` as a `pyarrow.Table`.

* Two kinds: an Arrow IPC *file* (uncompressed, little-endian, at most one dictionary a column) and a raw row-major FLOAT64 matrix (the host's hot
  P&L file: a table with one column `VALUES: list_float64[width]`). A FLOAT32 matrix is refused in words.
* A lease may name a row range (`table.slice`: no copy) or an ascending row index (`table.take`: a copy of the selected rows only, nothing else).
* `ctx.mapped(name)` is the whole mapped table without the row index and `ctx.rows(name)` the index (an int32 array, or None): for a function that picks
  its own rows. When the rows are the viewer's row subset, `ctx.mapped` is refused ("input m is this viewer's row subset; the whole table is not handed
  over"). A function never gets the path of a leased file: the worker opens it before its sandbox closes and the sandbox holds no rule for it.
* The worker looks at the file again before it answers: one rewritten in place during the call ends the call `PYT-4002` ("the leased file m changed while it
  was read"), never a wrong number. Only a pack function gets a lease, and never a caller whose view masks or hides a column of the file.
* The memory limit counts anonymous memory, not the mapped file, so a function may read a store far larger than its `memory`.
* A result is one Arrow IPC file of batches of at most 65,536 rows and 8 MB, with a dictionary a column only when the output declares `dict_utf8`.
  The host maps it too, and a Java caller may pass it on as the next call's lease without a copy (`FunctionResult.input`).

**Types.** One table, for `inputs`, `output` and `params` (a parameter is a scalar: `float64`, `int64`, `bool`, `utf8`).

| Word | Arrow (pyarrow) | Java carrier of an engine's `Columns` | Nulls |
|---|---|---|---|
| `float64` | `float64` | `DoubleBuffer` | a validity bitmap; a mapped column with nulls is refused by `numbers()` ("read validity()") |
| `int64` | `int64` | `LongBuffer` | validity bitmap |
| `bool` | `bool` | flag, a cell at a time | validity bitmap |
| `utf8` | `string` | text, a cell at a time | validity bitmap |
| `date32` | `date32` | text (ISO date), a cell at a time | validity bitmap |
| `timestamp_us_utc` | `timestamp[us, UTC]` (no other zone) | text (ISO-8601 `Z`), a cell at a time | validity bitmap |
| `decimal128(p,s)` | `decimal128(p, s)`, p 1 to 38, s 0 to p | text (the plain digits), a cell at a time | validity bitmap |
| `dict_utf8` | `dictionary<int32, string>` | `codes` and `dictionary` | validity bitmap |
| `list_float64[w]` | `fixed_size_list<float64>[w]`, w 1 to 100,000 | `list(column, row)` and `listValues` | a null row |

**Where its log goes.** `ctx.log` writes one line per message to standard error, tagged `fn|drishti.fn.<pack>|<function>|<request>|<message>`; the host
logs it under the logger the line names (dotted lower-case words only), `drishti.fn.<pack>`, as `<request> <function>: <message>`, so an operator sets a level per pack. Any other line of the
worker's standard error is logged under the worker's name.

The worker flag is `--functions FILE` (the manifest the host wrote); its ready words gain `functions=<on>/<declared>`.

## Reading inputs

An engine reads its inputs with one reader of the SDK, whatever the host handed over:

```python
cols = inputs.columns("cva-sensitivities")          # the declared columns, in file order
cols.where("business_date", [as_of, None])          # the matching rows (copies the kept rows only; None keeps empty cells)
cols.arrow("SENSITIVITY"); cols.numpy("SENSITIVITY")  # zero-copy views; a column with empty cells needs empty=
cols.texts("RISK_CLASS"); cols.codes("RISK_CLASS")  # texts, or int32 codes with the distinct values
cols.dicts(); cols.records(["A", "B"])              # rows, for small tables: refused above max-input-rows

vec = inputs.vectors("pnl-vector", "PNL")           # vec.numpy() is rows x width; vec.lengths(), vec.ids(), vec.sum(rows=None)
```

`inputs.path` and `inputs.table` are unchanged. A descriptor that sets the option `worker-inputs: mapped` says its class reads through `columns` and
`vectors` (never `path`), and may then be handed the host's own file for a hot date, when the caller sees every row and field of the data; an empty
number reads as empty either way. Written inputs of one request are bounded by the pool option `max-input-mb`; a file read in place is not.

An input declared `per: []` is read in place as one file a date when every date is hot; with a vector column and more than one date it is
written instead, as one matrix. A row's vector is written as float64.

Only the columns the hot day holds are read in place: the table's promoted columns (the lake file's `promote:`). An input that asks for a
column kept only inside the documents, or of a table written as documents alone, is written instead; the host then logs one INFO line,
`input <name> copied: <why>`.

## The frame engine (Polars)

`drishti_engine_python.frame:PolarsFrameEngine` (kind `frame`) runs a plan of the frame contract of Drishti Math (plan format version 1, `docs/FRAME-CONTRACT.md` in drishti-math) in Polars.
It is Drishti's own translator, never people's code; it needs `polars>=2.0,<3` and `pyarrow>=15` in the interpreter (tested with Polars 2.2.0) and installs nothing. A worker without Polars starts, and a
frame call answers `PYT-4002: the frame engine needs polars>=2.0,<3 in <python>; install it: <python> -m pip install --no-index --find-links <wheel folder> "polars>=2.0,<3"`.

* **A call.** The `plan` parameter holds the canonical plan JSON; each source is a table input of that name; `streaming: true` runs Polars' streaming engine (a pivot's input must still fit memory); `probe: true`
  answers `capabilities()` in `meta` (the Polars version, whether 128-bit integer arithmetic works, the operations that are unsupported). The answer is `out/result.arrow`, an Arrow IPC file with **one record batch** of the
  contract's four types (float64, int64, bool, utf8); `meta` holds `rows`, `polars` and, on Linux, `anon_mb` (the worker's private memory after the run, mapped inputs not counted).
* **Where Polars differs, the translator sets the option** (it never fixes a result up afterwards): groups in order of first appearance, joins in left order with matches in right order and null keys never matching,
  `-0.0` and `0.0` one key, NaN after every number in a sort and in `max` (and `min` only when there is no number), comparisons with NaN false (`ne` true), `std` and `var` with their `ddof`, the quantile rule R7, a
  rolling window that is null until it is full, and int64 `add`, `sub`, `mul`, `neg`, `abs`, `sum`, `cum_sum` and `rolling_sum` worked in 128 bits and cast back strictly, so an overflow is an error and never a wrap
  (`integer overflow`). A `median` or `quantile` over NaN, a cast that does not fit, and an as-of join over a null, a NaN or an unsorted key are refused in the contract's words, all with the code `PYT-4002`.
* **What it does not run.** Polars has one quantile rule the contract shares exactly, R7; rules R1 to R6, R8 and R9 are listed unsupported by the host's engine (`unsupported(plan)`) and run on the Java frame engine.
  The schema checks (an unknown column, a wrong type) are made on the Java side before a plan is sent.
* **Same answers as Java.** `python/worker/tests/data/frame-core.jsonl` is a copy of the Java engine's parity fixture (`parity/core.jsonl` in drishti-math); `test_frame_translate.py` runs every supported case through the translator
  and compares under the fixture's rules. The Polars tests carry the marker `polars` and fail, never skip, when Polars is missing.
* `drishti_engine_python.frame_cli` runs a plan on files in process and prints the time of the collect and of the write apart; the benchmark uses it to measure the hop to the worker. It is not a product command.
