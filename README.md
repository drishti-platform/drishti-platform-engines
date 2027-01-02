---
# Copyright (c) 2026 Ashutosh Sinha <ajsinha@gmail.com>. All rights reserved. Drishti Engines. Proprietary: see LICENSE.
name: Drishti Engines
summary: >-
  The first-party platform engines of the Drishti family, one Maven module and one JAR each: capacity (the capacity planner, no inputs),
  genomics-workbench (the genomics showcase's computations), indicators (macro indicator series and ranks), analytics (the pivot and BI query engine)
  and python (approved Python on one process pool: approved code, the functions a pack declares, and the frame engine on Polars). Each is a function from contract tables to tables with its descriptor (and the product
  id a licence grants) and its kit cases, and each rides on the engine API's `EngineBase`.
status: five engines, each with unit tests and kit cases (laws, recorded cases, explanations, workbooks, gates); python is in the Java reactor under the guards
coordinates: {groupId: com.ash.drishtiplatform.engines, artifacts: [engine-capacity, engine-genomics-workbench, engine-indicators, engine-analytics, engines-python]}
java: 25
modules: [engine-capacity, engine-genomics-workbench, engine-indicators, engine-analytics, engines-worker (library), python (engine), engines-guards]
depends-on: [engine-api (provided by the host), pyarrow (the python engine's worker interpreter; checked, never installed), tools-xlsx (provided: the workbook writer), engine-tck and engine-cli (test: the kit)]
commands: {build: "cd java && ./mvnw clean verify", kit: "java -jar engine-tck-<v>-cli.jar tck run --engine <jar> --cases <dir> --out <dir>"}
consumers: [Drishti (the host): its install holds the capacity, indicators and python JARs in <home>/lib/engines; the Drishti Genomics application installs engine-genomics-workbench into its own engines folder]
design: docs/plans/ENGINE_INTEGRATION_DESIGN.md in the Drishti repository (sections 2 and 14)
licence: proprietary (LICENSE)
---

# Drishti Engines

First-party **platform engines**, one module and one JAR each, built on the
[drishti-api](https://github.com/drishti-platform/drishti-api) API and proven by its kit. None is compiled into a host: a host loads
each JAR from its lib folder, checks the versions it was built against and the licence's product id, and binds it by configuration.

| Engine | JAR | Product id | Inputs | Outputs | What it replaces |
|---|---|---|---|---|---|
| `capacity` | `engine-capacity` | `drishti-platform` | none (a calculator over parameters) | `figures`, `lines`, `catalogue` | the planner's three evaluators of one file (browser, `tools/sizing_planner.py`, the workbook template): one evaluator of `capacity/planner.yaml` (a resource of `engine-capacity`), the explanation and the workbook generated from its steps (EN-55) |
| `genomics-workbench` | `engine-genomics-workbench` | `drishti-genomics` | nine contracts of the genomics and protein packs | `summary`, `matrix-genes`, `matrix-cells`, `rounds`, `leaderboard` | `GenomicsBoard` and `ProteinBench` figures (summary, cohort matrix, activity by round, leaderboard) |
| `indicators` | `engine-indicators` | `drishti-economy` | rows with `ECONOMY`, `INDICATOR`, `YEAR` (integer), `VALUE`, `UNIT`; Drishti binds the `macro-indicator` kind (`HISTORY` items) | `series`, `ranks` | nothing: the economy module computes no derived series today, so this is born as an engine |
| `python` | `python/engine` (one JAR: descriptor, worker package, pool and binding) | `drishti-platform` | approved code (`code`, `platform/code-item@1`) and open frames | `measure`, `column`, `transform`, `visual`, `cell`, `function`, `check` | Drishti's python, pivot-function and reactive pools: named pools of workers on the host's worker seam (the supervisor starts them), strict sandbox for the code people write. The pool is host-side code (a JAR's kit scan forbids starting a process). It also runs the **functions a pack declares** (`@function`, one catalogue the host lists; inputs may be mapped files read in place, a function's own `memory:` limits its call, its log lines go to the logger of its pack) and the **frame engine** (`PolarsFrameEngine`: a plan of the frame contract run by Polars over Arrow files, also larger than memory). The memory limit of a worker is resident private memory: mapped files do not count. See [python/README.md](python/README.md) |
| `analytics` (an engine hosted from the class path; also called in process) | `engine-analytics` | `drishti-platform` | the pivot engine with `AnalyticsEngine` over `PivotCore`; its kit corpus is under `java/engine-analytics/tck/` | `cells`, `members`, `changes`, `rows` | one pivot engine, called in process by the analytics host and registered by the engine host from the class path (one copy; the same id in `lib/engines` is refused). Its Rachana function provider `MathFunctions` gives eighteen functions that each make one Drishti Math call (`t_test`, `f_test`, `z_test`, `chisq_test`, `ks_test`, `jarque_bera_test`, `mad`, `huber_location`, `theil_sen_slope`, `theil_sen_intercept`, `spearman`, `autocorr`, `ewma`, `winsorize`, `gev_dist`, `gev_inv`, `gpd_dist`, `gpd_inv`); finance measures are Drishti Quant's, never here. Design: [docs/QUERY_ENGINE.md](docs/QUERY_ENGINE.md) |

The framework's `lib/engines` holds the three engines `capacity`, `indicators` and `python` (`engine-analytics` is on the class path, not there); `genomics-workbench` is installed by the Drishti Genomics application into its own engines folder (its `tools/app.py install --engines-build <this build's target folder>`); the Drishti Banking application installs the Drishti Risk engines into its own engines folder.

`java/engines-worker` is a library, not an engine: `WorkerEngine`, the worker pools, sessions, scratch folders and table-file hand-over that the python engine's JAR (and an engine you write in Python) bundles. See [python/README.md](python/README.md).

## Compatibility

This is **Drishti Engines 0.7.2** (Drishti s16), for framework 2.9.11.i16. It builds on Drishti API 1.4.0, Drishti Tools 1.3.1, Rachana 1.13.0 and Drishti Math 0.4.0 (`java/pom.xml`: `engine.api.version`,
`drishti.tools.version`, `drishti.rachana.version`, `drishti.math.version`). No engine changes what it reads, answers or refuses in this version; a worker input that is copied instead of read in place is now said in one log line. The versions that go together are in the index repository's [COMPATIBILITY.md](https://github.com/drishti-platform/drishti-platform/blob/main/COMPATIBILITY.md).

## Parity data

Each engine's kit cases carry answers recorded from the code it replaces, so parity is proven by running the kit against the host.

* `capacity`: `tools/capacity_cases.py --drishti <checkout>` records the figures of Drishti's own browser evaluator
  (`drishti_capacity.js` under Node) over `java/engine-capacity/src/main/resources/capacity/planner.yaml` at the three shapes of Drishti's committed test vectors (production, benchmark,
  large Java 25 with exposure) and two collector shapes, at full precision. The planner file is a verbatim copy; this repository becomes its home.
* `genomics-workbench`: `tools/genomics_cases.py --drishti <checkout>` copies the inputs of Drishti's `ShowcaseTest` fixture (60 samples, 300
  variants, a 40-residue protein, three design rounds) into the cases and the expected tables from Drishti's committed `answers.json`.
* `analytics` (the kit corpus, under `java/engine-analytics/tck/`): the 76 formulas of the pivot formula-parity corpus over regions by
  desks with every total (one case per formula in the four suites `tck/cases/analytics/formula-parity-{ratios,filters,maths,distinct}.yaml`, over `PivotFixture`'s 3,000 seeded rows
  written with a port of `java.util.Random`); `tck/cases/analytics/pivot.yaml` holds the hand cases. The cases are files of this repository, edited by hand
  with the corpus (`corpus.yaml` and `answers.json`, one home: `java/engine-analytics/src/test/resources/formula-parity/`, read by the unit test and the framework recorder).
  The kit runs in this build on the engine class (`AnalyticsKitIT`: the engine is host-resident, so the kit's class mode); the unit test runs the same corpus.
  The kit is green: every case, law and gate, with a workbook a spreadsheet recomputes (Apache POI) and explanations whose steps recompute under Rachana's own evaluator.
* `indicators`: `tools/indicators_cases.py` writes cases from an independent Python oracle over nine series (no Drishti code to record).

`tools/capacity_descriptor.py` writes the capacity descriptor from the planner file (every planner input is a parameter), so the two cannot drift.

## Build and run in the IDE

JDK 25. Build the engine API first (`drishti-api`: `engine-api`, the host and the kit) so `engine-api`, `engine-tck` and `engine-cli` are in the local repository, then
`cd java && ./mvnw clean verify`. The python engine's worker needs **pyarrow** in its interpreter (`DRISHTI_PYTHON` names the one the integration tests use): this build only checks for it; if it is missing, install it yourself, e.g. `<python> -m pip install pyarrow`. IntelliJ IDEA launchers are in `run-configs/` (`Engines: build all`, `Engines: test`, `Engines: check guards`, `Engines: install release (tag only)`; open the repository root and link `java/pom.xml`, JDK 25), VS Code tasks of the same names in `drishti-platform-engines.code-workspace`. For the Python worker (`python/worker`) open the repository root in PyCharm, mark `python/worker/src` as sources and `python/worker/tests` as tests, and use the interpreter you installed pyarrow into; the worker's tests need `DRISHTI_ENGINE_HOST_JAR` or `DRISHTI_WORKER_LIB` ([python/README.md](python/README.md)).

## Binding the two small engines

* `genomics-workbench` (product `drishti-genomics`): bind the nine contracts of `genomics/*@1` and `protein/*@1` (`study-sample`,
  `variant-call`, `study-variant`, `study-gene`, `cnv-segment`, `protein`, `design`, `design-mutation`, `design-round`) as inputs of one
  session (`mode: session`, no snapshot dimensions). The visibility is a row rule on `study-sample` and `variant-call` and
  `cnv-segment` by `SAMPLE_ID`, so one shared session serves every viewer. Outputs: `summary`, `matrix-genes`, `matrix-cells`, `rounds`,
  `leaderboard`; parameters `cohort`, `cluster`, `box`, `samples`, `gene`, `genes-wanted`, `protein`, `round`, `n`. A missing table is a
  `NOT_FOUND` answer naming it. Rounding is the expression language's (15 significant digits, half away from zero).
* `indicators` (product `drishti-economy`): bind any rows with `ECONOMY`, `INDICATOR`, `YEAR` (integer), `VALUE`, `UNIT` (one row per
  observation) as the one input (Drishti binds its `macro-indicator` kind, `HISTORY` items); row rule by `ECONOMY`. Outputs: `series` (latest, change, percentage change, compound growth, mean,
  standard deviation, z-score) and `ranks`; parameters `years`, `indicator`. The request must carry the row rule on `observation`.

## Engine obligations

Every engine here extends `com.ash.drishtiplatform.api.engine.EngineBase`, which writes once what an engine shares (specification 7.1, 7.4, 7.5):

- the five lifecycle methods `init`, `start`, `suspend`, `resume`, `shutdown`, with their transition rules (a call in a state that does not
  allow it is `ENG-5020` and changes nothing; a hook that throws leaves the engine FAILED with its words);
- `Health health()`: UP, DEGRADED, DOWN or SUSPENDED, always in agreement with the lifecycle state, one reason line per failed check;
  an engine that can be impaired while running names why in `healthReasons()` (the python engine: its worker pool is not running);
- `EngineStats stats()` from the one meter (requests asked/answered/refused/failed/cancelled, latency, rows and bytes, cache, sessions,
  queue depth, last activity), and `requireServing()` for a session that is refused while suspended (`ENG-5023`) or not running.

An engine writes only its own work: the hooks `onInit`, `onStart`, `onSuspend`, `onResume`, `onShutdown`, and its sessions. `health()` and
`stats()` are cheap, never block and never do I/O. The kit's lifecycle and observability laws prove them; an engine that fails them is not
released. The python binding takes its descriptor from the host (one class serves every engine written in Python), so it holds a base by
composition; the registered `PythonEngine` extends it through the binding. The same holds for every engine in drishti-risk.

Author: Ashutosh Sinha. Proprietary. All rights reserved (see [LICENSE](LICENSE)).
