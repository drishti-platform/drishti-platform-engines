<!-- Copyright (c) 2026 Ashutosh Sinha <ajsinha@gmail.com>. All rights reserved. Drishti Engines. Proprietary: see LICENSE. -->
# Changelog

## 0.7.2 (unreleased)

- **Built on Drishti API 1.4.0 and Rachana 1.13.0.** The pins move.

- **A worker input that is copied says so.** When a `worker-inputs: mapped` engine's input cannot be read in place, the host logs one
  INFO line, `input <name> copied: <why>`, instead of copying the rows silently.

## 0.7.1 (2027-01-01)

- **Built on Drishti API 1.3.0, Rachana 1.12.0 and Drishti Math 0.4.0.** The pins move; no engine changes what it reads, answers or refuses.

## 0.7.0 (2026-12-30)

- **The Python engine and the worker say engine API 0.1.12.** Both read leased host files and answer data quality findings, so their
  descriptors and JAR manifests name 0.1.12 and a host before 0.1.12 refuses them; the Java engines still say 0.1.3.
- **A worker engine reports data quality findings.** A worker's answer may carry `meta.findings`: a list of maps (`kind`, `date`, `rule`, `onFail`,
  `checked`, `failing`, `words`, `sampleKeys`). The shell gives them to the host as the answer's findings (engine API 0.1.12, `Answer.findings`), and
  Drishti keeps them as data quality results of the kind and date. A finding that is not a map, or names no kind or rule, is left out with a note. The
  engines now need engine API 0.1.12 (drishti-api 1.2.0); a host before it refuses them.
- **The business date of a file read in place.** The host supplies the dated-by column of a one-date file as a constant of the lease; the worker
  SDK reads it as any other column.
- **Several dates read in place.** A lease of several files reads as one input, however large. An input of several dates with a vector column
  is written instead: its matrix is one file.
- **Inputs of one request: holds and limits.** A request that is interrupted or fails while its inputs are read waits for the reads it
  started and lets go of every hold on the host's files; `max-input-mb` is checked against the total of inputs read at the same time, and a
  read made again is counted once.
- **One columnar reader for Python engines.** `inputs.columns(name)` and `inputs.vectors(name, column)` of the worker package read the input as
  columns and matrices, the same over a written file and over the host's own file, copying only the rows a filter or `records()` keeps.
- **A module engine can read a hot date in place.** An engine whose descriptor sets `worker-inputs: mapped` is handed the host's own file when the
  date is hot and the caller sees all of it; otherwise a written copy of the caller's rows, as before.
- **Inputs are prepared once a request.** Outputs that read the same input share one written copy, inputs are read at the same time (at most four),
  and a vector column is written as a matrix file, never held in memory.
- **A bound on written inputs.** The pool option `max-input-mb` (default 512) limits the bytes written for one request; over it the request is
  refused in words.
- Documentation checked against the code: the README lists every module and the engines the framework holds.

## 0.6.0 (2026-12-29)

- **A worker engine without a JAR.** `SuppliedWorkerEngine` runs a worker class whose package the host supplies as checked bytes: no generated class, no
  JAR. The engines of a JAR work as before.
- **A worker package left behind by a killed server is checked before it is used again.** The folder is named by the full digest, and it is written again
  when any file in it differs.

## 0.5.0 (2026-12-20)

- **The capacity engine's `planner.yaml` equals Drishti's** (`drishti.hot.window-dates`, `drishti.hot.disk.max-gb`; disk sized for a 15-date window: 1M example 550 GB,
  defaults 450 GB); kit cases re-recorded.
- **Build plugins and logging (i12).** maven-compiler-plugin 3.16.0, shade 3.6.2; Logback 1.5.38 (the Boot 3.5 line; 1.6 moves with Boot 4).
- **JUnit 6.1.3 (i12).** Jupiter and Platform share one number (6.1.3) in every build; test sources changed only where the compiler or a test said so.

- **DuckDB lambdas (i12)**: the engine SQL writes lambdas as `lambda x: expr` (DuckDB 1.5.6 accepts both; the arrow form is refused by DuckDB 2). Results unchanged.
- **Java 25 (i12).** The build level, the enforcer rule and the compiler plugin move to Java 25 (`[25,26)`, plugin 3.14.1); Java 21 is retired. **Capacity engine behaviour change:** the `java-version` input (`JavaVersion`) accepts 25 only (default 25, so the compact-object-header heap factor now applies by default), the `JvmGc` row no longer has the Java 21 `-XX:+ZGenerational` branch, `JvmCompact` is always proposed, and the `JvmPinning` row (`-Djdk.tracePinnedThreads`, always empty) is removed.

- **The analytics kit runs (P2).** The kit cases of the analytics engine live in `tck/cases/analytics/` and name the engine (`engine: analytics`); before, they said `query` and no run matched them. `AnalyticsKitIT` runs the kit on the engine class (the kit's class mode: the engine is host-resident) in `verify` and asserts the case count (99: the 76 formula-parity cases and 23 hand cases). The five hand cases of the retired engine-query are removed; hand cases cover the `rows` output, `QRY-1001`, `QRY-1005`, `QRY-2003` and `QRY-4001`. The corpus has one home, `src/test/resources/formula-parity/`. `TableRows` reads every column as text and decides a number column from the text, so it no longer depends on the host answering `Batch.numbers` for text columns.
- **`sum_once` and `avg_once`: a parent with two values is a data error (P2b).** One rule in the rows path and the SQL path: when a parent (`p` of `sum_once(x, p)`) carries two different values of `x`, the cell is empty and its NOTE says `sum_once needs one value per parent: 2 parents carry 4 values` (the parents with a value, their distinct (parent, value) pairs); a Sutra list aggregate raises an `EL_EVAL` error with the same words; a formula around a once function carries the note. `count_once` counts parents and never conflicts. The state no longer depends on row order or merge order. `PivotFormulaParityTest` also checks that the SQL and Java answers of every formula are the same figure (relative 1e-12, the class `cells.NUMBER` declares) and that the Java answer does not depend on row order.
- **The spec workbook and explain steps that recompute (P2b).** The analytics workbook is the specification's: `Data` (values only: the cells table, the changes table, the named cell's member values), `Main` (one row a defined name: `KEY_CELLS_*`, `OUT_CELLS_NUMBER`, and for `changes` `KEY_CHANGES_*`, `OUT_CHANGES_*`), the same bytes on every call; a plain sum, count, average, minimum or maximum is a formula over the member values that a spreadsheet recomputes, every other figure a reference to the engine's figure in Data. `PivotExport` (the presentation export of the pivot screen) is no longer used by the engine. `explain` gives, for a plain measure of at most `workbook-rows` member rows, a step Rachana recomputes from the member values; any other figure is one opaque step that names its Data cell; `BEFORE`, `AFTER` and `CHANGE` of `changes` are explained too. A workbook of a request whose table is missing is a valid book with no names.
- **`(others)`, NOT_FOUND for a missing column, refusal codes by type (P2b).** The Others member of a top N is written `(others)` in `cells`, `members` and `changes` and read back from the `cell` parameter. A column of the view that the table does not have answers `not found` naming the column, never a refusal. A refusal's code comes from its type (`ViewRefusal`, a formula refusal that says why), never from its words: an unknown function and an aggregate where it cannot be are `QRY-1004`, two values of the view with one label `QRY-1005` (read from the request's view); a function of model queries (`share_of`, `parent_of`, ...) written as a pivot value is `QRY-1004` with words that name `pct_of_total`. The rows of a cell that is not in the view (a dimension the view does not have, or a member with no rows) are `QRY-4001`.
- **Codes moved to the engine's own (P2b).** `QRY-3002` (explain refused) is `ENG-3005`; `QRY-3003` (workbook over `workbook-rows`) is `ENG-5004`, kind LIMIT (it was REFUSED); `QRY-1006` (a masked figure) is `ENG-4003`. The three QRY codes are retired from `analytics.codes.yaml` (a masked column is absent from the table the engine is given, so a view that names one is `not found`).
- **f40 and f42 on `CPTY_LIMIT` (P2b).** The two once-per-parent parity formulas test the function over a field that is constant within its parent: the fixture has a column `CPTY_LIMIT` derived from the counterparty (no random draw, so no other value moves). Only those two answers were re-recorded; the other 74 are untouched.
- **Guard `KitCasesMatchDescriptorsTest`.** Every module with an engine descriptor has `tck/cases/<id>/`, every case file says `engine: <id>` and `suite: <id>/<file>`, and its `*KitIT` runs `KitRun` and asserts `.cases()`. The four other kit ITs assert their case counts.
- **The language-neutral worker shell (P5).** New library module `java/engines-worker`: `WorkerEngine` hosts an engine written in another language from `<kind>:<module>:<Class>` (its generated class names it; a descriptor's own `worker:` is read when present), with `WorkerKinds` as the ONE table that names a language (a Rust worker later is one row there). The generic parts of the python binding (`PoolSettings`, the pool, `Scratch`, `Sdk`, `FrameFiles`, `Outputs`, `Folders`, `Json`, `PoolRequest`/`PoolResult`/`PoolException`) moved there unchanged in behaviour, in their old package, which the unchanged tests of the python engine freeze. `PythonBinding` is `WorkerEngine` plus the approved-code items; `engines-python` bundles the shell. `WorkerNeutralGuardTest` fails on a language name in any string literal outside `WorkerKinds`.
- **The shell under the engine kit (P6).** `java/engines-worker/tck/cases/tests-engine/shell.yaml` runs against a Python test engine packaged as an engine JAR (`WorkerKitTest`): sum and count by key, the author's refusal (PYT-4002) and a missing input, each twice with the kit's laws. These are the worker conformance a future worker kind must pass. The engine host pairs a descriptor with its class only when the descriptor has no `worker:`, so a shell engine's descriptor leaves it out and its generated class names the worker.
- **Health of a worker engine.** An engine class may define `health() -> (state, reasons)` (default UP); the worker answers the `health` call kind with it (`contract.health_of`), and `WorkerEngine.probe()` keeps the verdict so `health()` stays free of I/O (DEGRADED with the worker's reasons).
- **Options are optional for a worker engine:** a descriptor that declares none of the pool options runs on the shipped defaults; `column-types` lists `INPUT.COLUMN:type` for non-text input columns.

## 0.4.0 (2026-12-15)

- **A pack function's own `memory` is the limit of its call (M9 follow-up).** `worker.py` reads the call parameter `memory-bytes` (sent by the host from the function's `memory:`) and takes the lower of it and the pool's limit for that call, in fork mode (the parent's watch and `RLIMIT_AS` backstop) and in warm mode (a per-call watch, exit 86); it never raises the pool's limit. Tests: `test_resident_cap.py`.

- **The frame engine (M10 F2b, streaming parity F3a).** `drishti_engine_python.frame` (`PolarsFrameEngine`, kind `frame`; the translator of the frame contract to Polars, with `frame_exprs` for expressions), `frame_cli` (a plan on files in process with the collect and write times apart, for the benchmark), and `one_batch` on M8's `frames.write_ipc_file` (one record batch for a frame result). Polars is imported when a call comes: a worker without it starts and answers `PYT-4002` with the install words. Tests: `test_frame_translate` (the Java engine's parity fixture, copied to `tests/data`), `test_frame_types`, `test_frame_errors`, `test_frame_semantics`, `test_frame_zero_copy`, `test_frame_engine`, `test_frame_cli`; marker `polars` (fails, never skips, without Polars).

- **Mapped inputs, IPC-file results and the type words (M8 phase 2).** `contract.Inputs` takes the request's leases: the worker opens each host file before its sandbox closes (`guard.open_leases`) and maps it read-only (`table()` is zero copy for an Arrow file, a FLOAT64 matrix and a row range; a row index copies the selected rows only); a mapped input has no path; the leases are checked again before the answer (`PYT-4002` when a file changed); `Ctx.mapped`/`Ctx.rows`. `FunctionEngine` writes its result once as an Arrow IPC file (`frames.write_ipc_file(table, path)`). `manifest.TYPES`/`type_of` add `date32`, `timestamp_us_utc`, `decimal128(p,s)`, `dict_utf8`, `list_float64[w]`. README: leases and the type reference.

- **A function's log line is tagged for the host (M9 P5).** `Ctx.log` writes `fn|drishti.fn.<pack>|<function>|<request>|<message>` to standard error; the host routes it to the logger the line names. `python/README.md` gains "When a function fails" (the retry and switch-off rules) and "Where its log goes".

- **The memory limit is resident private memory (M8 phase 1).** `memory-mb` of the python engine and its pools now counts the anonymous, shared-memory and swapped pages of one request (fork) or of a worker (warm); clean pages of mapped files no longer count (looser than before). A fork child over the limit is killed by the worker's parent and the call ends `PYT-2072` "resident memory above the limit of N MB"; the ready line gains `cgroup=yes|no` (reported, never used).

- **No Drishti Quant in the platform engines (M5).** `MathFunctionsNamesTest` also asserts that the math provider's sources never name `drishtiplatform.quant` (Drishti Quant, drishti-risk `risk-quant`): finance measures are declared by the Risk engines, not mapped here.
- **Drishti Math functions (M3).** The analytics engine's new `MathFunctions` Rachana provider gives 18 functions, each one Drishti Math call (provided, the host's one copy): `t_test`, `f_test`, `z_test`, `chisq_test`, `ks_test`, `jarque_bera_test`, `mad`, `huber_location`, `winsorize`, `theil_sen_slope`, `theil_sen_intercept`, `spearman`, `ewma`, `autocorr`, `gev_dist`, `gev_inv`, `gpd_dist`, `gpd_inv`. Results equal the direct calls bit for bit; nulls are skipped, pairs kept together, masks carried.

- **Pack functions in the Python SDK (M7).** `drishti_engine_python.function` (`@function`, `Ctx`, `FunctionEngine`), `manifest` (the host's manifest JSON: verification of each entry, the output check `PYT-4003`), `packages` (the `importlib.metadata` check run as a supervisor job; `satisfies`), the worker flag `--functions FILE`, `Ctx.call` through wire frames 9 and 10 (fork and warm). The code `PYT-4003` (a function's table against its schema) is carried in the words of a `PYT-4002` refusal. Tests: `test_function`, `test_manifest`, `test_packages`, `test_host_call`.

Every engine descriptor and jar is 0.4.0. The Python worker package is the one Python runtime of the platform (M6).

- **The worker takes the framework's features.** `--threads`, `--path` and `--host-site` (applied before the pyarrow check), the progress detail as the host's JSON document, a crashed call that says `the computation crashed (it ended without an answer)`, and `pivot_fn` served over the supervisor's channel (a call carries its code, loaded once per worker).
- **One list, one artifact for both hosts.** `python/worker/src/index.txt` lists the package; `engines-python` has a resources-only `worker` classifier jar; the engine's `Sdk` reads the index.

### Known issue

- **`sum_once` / `avg_once` over a field that is not constant within its parent.** The answers are unreliable: the paths differ, and the in-memory result depends on the row order. Data where the field is constant within its parent gives correct answers. Fixed in the next release.

## 0.3.0 (2026-12-12)

Every engine descriptor and jar is 0.3.0; builds on Drishti API 0.10.0 (engine API contract 0.1.3), Tools 1.2.0 and Rachana 1.8.0. A minor step before 1.0: the aggregate functions' SQL form moves to `SqlAggFunction` (below), which changes what a plug-in compiles against.

- **`first(x by o)` / `last(x by o)`.** The value of the row with the smallest / largest order value in the group: a measure text with a required `by` (`first(MTM by TRADE_DATE)`, refused in words without it), a SQL form (`min`/`max` of the order with `arg_min`/`arg_max` over the order and value pair) and the same answers from rows; equal orders give the smaller value; a null order or value is ignored. Built in Rachana Core's catalogue (`OrderedPick`).
- **`SqlAggFunction` split (builds on the API's preview sub-interface and Rachana's `SqlAggregate`).** The engine's functions with a SQL form implement `SqlAggFunction` (Core's built-ins through `CoreAggregate`, sketches, formulas, `once_*`, SQL macros, withdrawn functions, renamed plug-ins that have one); Python functions and `Final.function` have none. One reader, `functions.SqlForm`, does the `instanceof` check for the tabular provider, the grouping-sets compiler, row feeding, rollups, explain and the scan evaluator; a function with no SQL form is said so in words (`has no SQL form`). No behaviour change. A Java plug-in jar built against the earlier interface that gave a SQL form must now implement `SqlAggFunction` to keep it; without it, its rows are fed in batches.

## 0.2.0 (2026-12-11)

The analytics engine joins and the query engine is retired; every engine descriptor and jar is 0.2.0; builds on Drishti API 0.9.0 (engine API contract 0.1.3), Tools 1.2.0 and Rachana 1.7.0. The repository is `drishti-platform-engines` (was `drishti-engines`).

**Part of Drishti i10a, the structure release (2026-12-11).** The extension API, Drishti AI, the platform engines and Rūpaka are products of their own, the server is carved into capability jars, and every Maven coordinate is `com.ash.drishtiplatform.<product>`. The versions that go together (the index repository's `COMPATIBILITY.md`, row `i10a`):

| Product | Version | Tag |
|---|---|---|
| Drishti (framework) | i10a | `v2.9.11.i_10a` |
| Drishti API | 0.9.0 | `v0.9.0` |
| Drishti AI | 0.9.0 | `v0.9.0` |
| Drishti Platform Engines | 0.2.0 | `v0.2.0` |
| Rachana | 1.7.0 | `v1.7.0` |
| Drishti Elements | 3.8.1 | `v3.8.1` |
| Drishti Lake | 0.9.5 | `v0.9.5` |
| Drishti Tools | 1.2.0 | `v1.2.0` |
| GenUI sample | 1.2.2 | `v1.2.2` |
| Drishti Rūpaka | 0.9.0 | `v0.9.0` |
| Drishti Banking | 1.1.0 | `v1.1.0` |
| Drishti Risk | 0.2.5 | `v0.2.5` |
| Drishti Genomics | 0.1.2 | `v0.1.2` |

Known items of i10a (all products): some Python tools tests that start a JVM are load-sensitive (they pass alone); the Rūpaka standalone host is not in i10a (Rūpaka 0.9.0 is the `rupaka` module);
twelve framework mechanisms are covered only through Banking's tests; the Analytics engine is off by default until measured; the cluster Net tests are parked for Drill B (the final i10).

Upgrade: take the i10a tags with `python clone_all.py --release i10a` and `build_all.py` of the index repository (the install order is Tools, Rachana, Lake, Drishti API, Drishti AI, Drishti Platform Engines, then the framework); the steps are in the framework's [Deployment and QA guide](https://github.com/drishti-platform/drishti/blob/v2.9.11.i_10a/docs/DEPLOYMENT_AND_QA_GUIDE.md) (section 4.1) and, on Windows, [WINDOWS_DEPLOYMENT_i10a.md](https://github.com/drishti-platform/drishti/blob/v2.9.11.i_10a/docs/WINDOWS_DEPLOYMENT_i10a.md).

### What 0.2.0 holds


* `AggregateStateCompatTest` (the one test of the frozen aggregate state bytes) is re-homed here from the framework's retired pivot module; it reads `src/test/resources/aggregate-states.txt`.
* `ServicesFileNamesResolveTest` (guards) also fails a provider line of a `META-INF/services` file that names no class.
* `tools/query_cases.py` is retired (it read the framework's old module); the formula-parity corpus has one home, `java/engine-analytics/src/test/resources/formula-parity/`, which the framework's answer harness reads through `drishti.engines.home`.

### Analytics engine (i10 W5.2, W5 step 11)

* **`AnalyticsEngine`** (`engine-analytics`, id `analytics`): the pivot engine as an engine by contract over `PivotCore`, outputs `cells`, `members`, `changes` and `rows`, `explain` and `workbook`. Its descriptor and codes are now resources (`META-INF/drishti-engine/analytics.engine.yaml`, `analytics.codes.yaml`; the id was `query`), registered by `META-INF/services/com.ash.drishtiplatform.api.engine.Engine`, hosted from the class path (one copy of the classes; the same id in `lib/engines` is refused, `ENG-1006`). `docs/QUERY_ENGINE.md` describes it. The guards `ServicesFileNamesResolveTest` (every services file name is a real type) is added.

* **`engine-analytics`** (new, `java/engine-analytics`, package `com.ash.drishtiplatform.engines.analytics`): the framework's `drishti-bicompute` copied byte for byte apart from package lines (main, tests, fixtures, the Rachana `FunctionProvider` registration). `ListValues` is inlined into `rows`; `Rollups` replaces a file with tools-files' `FileReplace.atomically` (atomic, retried on Windows; the host checks `Roots.guardWrite` before it hands the engine a rollup folder); `FunctionCataloguePage.markdown` takes the catalogue from the host. Takes the framework's exact versions of rachana-core, duckdb_jdbc, jackson and slf4j; DuckDB, jackson and slf4j are provided.
* **`engine-query` is folded in and retired**: its never-built planner (plan, exec, expr, out, session, engine, tests) is deleted; its descriptor, codes and kit corpus move to `engine-analytics/descriptor` and `engine-analytics/tck`.
* `AnalyticsEngineTest` (guards): no host named, no mutable statics, except the named exemptions each with its removal release.

## 0.1.0 (2026-12-03)

First release: five engines (capacity, indicators, genomics-workbench, query, python) on drishti-engine 0.1.3. Proven on the final pins: whole reactor `clean install` green with `PythonKitIT` passing, worker pytest green, repository guards green, and the engine-tck 0.1.3 CLI kit on the packaged python JAR (27 cases, 0 Arrow entries).

* **Final fixes before the tag (review gate):** a request with no deadline (`Instant.MAX` or none) runs to the pool's `timeout-seconds` budget (it ran with none); the worker cuts record batches by bytes as well as rows (at most about 8 MB), so a wide frame never builds a batch over the host's limit; a transform result the host refuses (`ENG-7008` too big, `ENG-7007` memory busy) is explained in the python engine's words with the host's code.

* **ONE self-contained python engine JAR (lane W2b):** a Drishti host could not host the python engine (the descriptor's `worker:` line is never
  paired with a Java class, so "python" read as not installed; the pool JAR had no registration). Now `python/engine` (artifact
  `engines-python`) is the one JAR: descriptor, worker package, the pool and binding, and `PythonEngine` (no-arg, registered in
  `META-INF/services/com.ash.drishtiplatform.api.engine.Engine` like every engine). The `worker:` line is gone from the descriptor, the separate `python/pool`
  module and the kit stand-in `PythonKitEngine` are deleted (one way). The kit runs on the packaged JAR (`KitRun.jar`, as `engine tck run`
  does).
* **Engine 0.1.3 (lane W2c): the python engine on the host's table files, pyarrow in the worker.** Pinned to engine API/host/kit 0.1.3
  (descriptors `api: "0.1.3"`, `Engine-Api: 0.1.3`). `FrameFiles` shrinks to one call, `EngineContext.tableFiles().write(...)`: no `org.apache.arrow`
  import, no allocator, no engine reserve, no provided Arrow dependency, no surefire `--add-opens`. `init` refuses in words (`ENG-7006`) on
  `TableFiles.NONE`, so the engine is off on a host that writes no table files. A result table the worker writes under `out/<output>.arrows`
  (a transform's rows: `ITEM`, `ROW`, `CELLS`) is read by `tableFiles().read(...)`, in place in the host's memory, up to `max-rows`, instead of JSON rows
  capped at 100,000 with a "cut" note (that note is gone). **Owner decision 2026-12-03:** the worker REQUIRES pyarrow. The hand-written
  `arrow.py` (677 lines) is deleted; `frames.py` (read, write, bytes) is the worker's one Arrow place and `Inputs.table(name)` / `Result.tables` are
  `pyarrow.Table`s. A worker whose interpreter lacks pyarrow stops with a sentence that names the install command (nothing is installed for it).
  The sample engines' vector columns are fixed-size lists in pyarrow (the host's table files carry no lists). `PythonKitIT` passes with no
  set-aside (the 0.1.3 kit boots its sibling on a context of its own).
* The pool reads its time from the engine context's clock (the kit's JAR scan rejects `Instant.now`). **Behaviour that changes:** a request's own
  deadline (the host's) is the one the supervisor holds a call to and now stands in for the pool's `timeout-seconds` budget; the budget applies when the request names no deadline (a budget counted on the context clock is a point on a clock that need not be
  the host's wall clock, as the kit's fixed one).
* The python engine on the worker seam (lane W2; engine API 0.1.2, host and kit 0.1.2.1): `PythonPool` is a pool of one `Worker` the host's
  supervisor starts; `WorkerProcess` and `FairQueue` are deleted; the pool makes no process, thread or executor and reads no system
  property or environment variable (`NamesNoHostTest` guards it; the engine-host is a test dependency of the pool only). The worker
  speaks the supervisor's frames (`channel.py`); its `guard.py` is the supervisor's, so the engine's copy is deleted.
* Named pools: the option `pools` (a map of pool name to settings; the unnamed pool is the engine's own options, now `standard` by
  default). `auto` and `strict` resolve from `Workers.offers()`: strict where the host does not offer it, or strict with warm, is a pool
  state `off` with its sentence (`ENG-7004`), never an exception, and one pool off never turns another off. The option `interpreter` is
  removed (the host's one rule finds Python), and so are `queue-interactive`, `queue-event` and `queue-batch` (the supervisor's set queues
  by class). The descriptor's `version` is the pom's (rule V4: 0.1.0) and its `api` is 0.1.2.
* **Behaviour that changes (decision W-1):** the pool's own fair queue gave each person at most `max-inflight-per-user` running requests with
  round robin among people. Kept: the cap, as one counter a person inside the engine (a request over it waits to its deadline, then
  `ENG-5001`). Dropped: round robin among waiting people (the supervisor's set orders by class and knows no user); if round robin is
  wanted it is a fairness key on `Worker.call`, a later engine release. Also not relayed: a worker's progress (the seam carries no progress
  frame to the engine); the answer is the same.
* The worker: a forked request child dies with its worker on Linux (`PR_SET_PDEATHSIG`; a worker killed by the host no longer leaves its
  request running to answer no one); a cancel kills only that child. A warm worker that serves the python engine is replaced after every
  call (`recycle-after` 1 unless the pool says otherwise): the wire has no way for a worker to retire itself, and the code people write
  installs an audit hook that cannot be taken off. The code `PYT-3001` is retired (an unusable Python or sandbox is the supervisor's
  `ENG-7001` and `ENG-7004`); the pool that is off answers `ENG-7004` in its sentence. A second worker set of one name fails loudly (`ENG-5020`). The code people write never runs weaker than strict by default: the
  `python` pool is strict unless its entry names another isolation, and without one an implicit strict pool is made on first use with the
  unnamed pool's sizes. (Engine 0.1.3's kit boots its sibling on its own context: nothing is set aside.)
* Frame hand-over to a worker is bounded by the host's table-file service, which reserves on the instance's budget.

* Workbooks name their row by key (engine kit 0.1.1, laws K1): every engine's book defines `KEY_<OUTPUT>_<KEYCOLUMN>` beside the
  `OUT_<OUTPUT>_<COLUMN>` of the row it names, and builds both names with `Cell.keyName` / `Cell.outName` (no `"OUT_` literal remains;
  `WorkbookNamesOneHomeTest` guards it). The query workbook names the first row that has a number, not `$D$2` by assumption. No engine
  has an optional input, so there is no `optional` declaration and no note.

* `engine-capacity`: the capacity planner as an engine with no inputs; one evaluator of `capacity/planner.yaml`; explanation and workbook
  generated from the expression trees; kit cases recorded from Drishti's browser evaluator.
* `engine-genomics-workbench`: the genomics showcase's cohort figures, cohort matrix, activity by round and leaderboard; kit cases recorded
  from Drishti's showcase fixture and answers. Built and kit-green: the descriptor is read once per class, the meter starts on the kit's
  fixed clock (no system clock), answers round as the expression language and a spreadsheet do (15 significant digits, half away from zero),
  and every required input has its `NOT_FOUND` case. One recorded cell is corrected with its evidence in the case's `source`: the round 3
  median of the showcase protein is 6.888 (the midpoint of 6.739 and 7.036 is exactly 6.8875; Drishti's double arithmetic gives
  6.887499999999999 and so 6.887).
* `engine-indicators`: derived economic figures (change, percentage change, compound growth, mean, spread, z-score, rank); kit cases from an
  independent oracle. Built and kit-green: the standard deviation of the generated workbook sums written-out squared deviations (sheet
  `Deviations`), which every spreadsheet engine evaluates alike.
* `engine-query` (EN-51, the E0 paper-review object of EN-53): pivot views, model queries and derived-kind declarations read into one
  plan; mergeable aggregates as push-down parts (grouped scan when offered, else an exact scan), holistic ones from a scan; totals and
  subtotals as their own units, top N with Others, `calc`, `share_of`, time windows, calculation groups, show-as, money at given rates;
  tidy `cells` and `members`, `changes` through `peer`; explanations and a formula workbook; `exact-path`; kit cases recorded from
  Drishti's formula-parity answers and hand cases. Design: `docs/QUERY_ENGINE.md`.
* The python engine (`python/`) is a module of the `java/` reactor, under the same guards; the pool's kit work folders are made writable
  after the run so `mvn clean` works; the worker that breaks the wire protocol (`ENG-7002`) is shown in `WireTest`.
* `engine-capacity` and `engine-query` built and kit-green: the meter starts unstarted (no system clock); the query kit's formula-parity
  cases are split by topic (four files under the line cap, the 76 cases kept; `tools/query_cases.py` writes them); `not` of a comparison
  with a missing value is unknown, `%` takes the divisor's sign, `avg_once` is the once-summed total per parent (the recorded answers); a
  plan holding `not` or `%` is answered here, not pushed to the host; workbook formulas use only the writer's common set; `changes`
  refuses (`QRY-3004`) when the host offers no answer at the other date; `query.codes.yaml` lists the own codes.
* Every engine implements the lifecycle (`init`, `start`, `suspend`, `resume`, `shutdown`), `health()` and `stats()`.
* Guards: header and file cap, launchers, names no host, no mutable statics, the shape of an engine module.
