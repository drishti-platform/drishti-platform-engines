---
# Copyright (c) 2026 Ashutosh Sinha <ajsinha@gmail.com>. All rights reserved. Drishti Engines. Proprietary: see LICENSE.
title: The analytics engine
summary: >-
  Drishti's pivot engine as an engine by contract (id `analytics`): one open input, one view document, four tidy outputs (cells,
  members, changes, rows). The same classes serve the host's pivot and BI routes in process; the engine host registers them from the
  class path.
status: current
descriptor: java/engine-analytics/src/main/resources/META-INF/drishti-engine/analytics.engine.yaml
specification: drishti-api spec/1/SPEC.md (sections 3.2, 5.2, 6.2.1, 8.1 rule 6, 8.6, 12.4)
---

# The analytics engine

`engine-analytics` holds Drishti's pivot engine (`PivotCore`: the pivot model, the aggregation functions and their partial states merged in a
fixed order, the Rachana-EL formulas, show-as, top N with Others, subtotals, money conversion, the exports) and one engine class,
`AnalyticsEngine`, that answers it through the engine contract. There is one copy of these classes. The analytics host of the server calls
them in process; the engine host registers `AnalyticsEngine` from the **class path** (the `META-INF/services/com.ash.drishtiplatform.api.engine.Engine`
file of the module), never from a JAR of `lib/engines`. An engine id found in both places is blocked at start (`ENG-1006`, both sources named).

## 1. The contract

| Part | Declaration |
|---|---|
| Input `tables` | open, `mode: request`: any table the view names, resolved in the host's catalogue as the caller, so the engine never reads a row the caller may not |
| Parameter `view` | a pivot view (`source`, `rows`, `columns`, `values`, `filters`, `expanded`, `expandTo`, `sort`, `top`, `subtotals`, `currency`, `date`, `asOf`); a saved Drishti view is valid as it is |
| Parameters `against`, `split-by` | the other business date and the dimension of `changes` |
| Parameters `cell`, `offset`, `limit` | the cell (canonical coordinates, `DESK=FX\|month=2026-10`, `*` for the grand total) and the page of `rows` |
| Snapshot | one dimension, `date` |
| Options | `max-cells` (20000), `max-holistic-cells` (5000), `max-rows` (2000000), `batch-rows` (4096), `workbook-rows` (100000), `exact-path` (one path; changes nothing) |
| Capabilities | `explain`, `workbook` |
| Codes | `QRY`, in `analytics.codes.yaml` |

## 2. The outputs

| Output | One row per | Columns |
|---|---|---|
| `cells` | cell and value of the answer | `ROW`, `COLUMN`, `VALUE` (key), `NUMBER`, `TEXT`, `ROWS`, `NOTE` |
| `members` | node of each axis, in the order the axis shows them | `AXIS`, `PATH` (key), `DEPTH`, `DIMENSION`, `MEMBER`, `PARENT`, `OPEN`, `OTHERS`, `ORDINAL` |
| `changes` | cell and member of the split | `ROW`, `COLUMN`, `VALUE`, `BY` (key), `BEFORE`, `AFTER`, `CHANGE` |
| `rows` | value of a member row of one cell | `ORDINAL`, `FIELD` (key), `TEXT` |

`ROW` and `COLUMN` are canonical keys: the dimensions of the node sorted by name, `DIM=member` joined by `|`, `*` for a total. `NUMBER` is the
figure the pivot engine finished, exact to relative 1e-12; a figure that is not a number is in `TEXT`; `NOTE` says why a figure is empty
(fewer members than the minimum per cell, not computed, the function's own empty note). `changes` asks this engine at the other date through
`EngineContext.peer` with the split dimension added as the view's innermost column. `rows` lists the rows of one cell as the caller may see them
(an Others member cannot list its rows: `QRY-4001`).

## 3. How an ask runs

1. The view is read (`PivotView`); the snapshot's `date` is its date when it names none.
2. The table is found as the caller. Not present: the answer says `not found` for that input, with the outputs it blocks.
3. The rows are read in batches under the caller's visibility into the pivot engine's `RowsProvider`. A column is a number column when every
   value reads back as the number it came from; `max-rows` refuses a bigger table with its count (`QRY-2003`), it is never read in part.
4. A `PivotCore` with no cache answers; its cell budgets are the options; over them the answer is refused with the count (`QRY-2001`, `QRY-2002`).
5. The answer is laid out as the tables above. Nothing is kept for the next ask, so two visibilities never meet.

**Explain** gives, for the `NUMBER` of a cell, the rows in the cell and the figure the pivot engine's own function made of them. **Workbook** is
the pivot as shown, then Provenance, written by the pivot export. A workbook over `workbook-rows` cells is refused (`QRY-3003`).

## 4. Codes

| Code | Kind | Meaning |
|---|---|---|
| `QRY-1001` | REFUSED | a request gives no view, or lacks the cell, split or date its output needs |
| `QRY-1003` | REFUSED | a view or formula does not read |
| `QRY-1004` | REFUSED | a function is not known, or an aggregate is used where it cannot be |
| `QRY-1005` | REFUSED | a measure names itself, two values are called the same, or the split is already on an axis |
| `QRY-1006` | NOT_PERMITTED | a figure the caller may not see |
| `QRY-2001`, `QRY-2002` | LIMIT | more cells (or holistic cells) than the budget |
| `QRY-2003` | LIMIT | more rows than one request reads |
| `QRY-3002`, `QRY-3003` | REFUSED | explain of anything but a `NUMBER` of `cells`; a workbook over its limit or without its table |
| `QRY-3004` | UNAVAILABLE | `changes` and the host offers no answer at the other date |
| `QRY-4001` | REFUSED | the rows of a cell that is not in the view or is an Others member |

## 5. Lifecycle

`init` reads the options; `start` acquires nothing (the engine holds no connection, thread or executor); `suspend` and `resume` flip the state the
host gates on; `shutdown` is idempotent. `health()` follows the lifecycle; `stats()` is the `EngineMeter` every ask goes through. A session holds
nothing between asks but the inputs' handle, so the engine always runs per viewer.
