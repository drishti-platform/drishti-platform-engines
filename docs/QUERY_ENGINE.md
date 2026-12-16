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
(an Others member cannot list its rows, and neither can a cell that is not in the view: `QRY-4001`). The Others member of a top N is written
`(others)` in every output (`REGION=(others)`), and `cell` takes it in the same form. A column of the view that the table does not have is `not found` for the
input, naming the column.

## 3. How an ask runs

1. The view is read (`PivotView`); the snapshot's `date` is its date when it names none.
2. The table is found as the caller. Not present: the answer says `not found` for that input, with the outputs it blocks. The fields the view reads (its
   dimensions, filters, currency field, the dimensions its open nodes break down by, and the fields of its measures) are checked against the table's columns:
   a missing one is `not found` naming it.
3. The rows are read in batches under the caller's visibility into the pivot engine's `RowsProvider`. A column is a number column when every
   value reads back as the number it came from; `max-rows` refuses a bigger table with its count (`QRY-2003`), it is never read in part.
4. A `PivotCore` with no cache answers; its cell budgets are the options; over them the answer is refused with the count (`QRY-2001`, `QRY-2002`).
5. The answer is laid out as the tables above. Nothing is kept for the next ask, so two visibilities never meet.

**Explain** gives, for the `NUMBER` of a cell, the rows in the cell and then the figure. For a plain `sum`, `count`, `avg`, `min` or `max` of one field
(or `count()`), over at most `workbook-rows` member rows and not the Others member, the figure is one step a reader recomputes: Rachana-EL over the cell's
member values (`sum(x)`). Every other figure (a formula, a show-as, a holistic or once-per-parent measure, money conversion, more member rows than
`workbook-rows`) is one opaque step that says why and names the cell of the workbook that holds it. `BEFORE`, `AFTER` and `CHANGE` of `changes` are explained
too: the two sides are opaque steps, the change is `after - before`.

**Workbook** is a pure function of the answer's tables; two calls for one request write the same bytes. Sheet `Data` holds values only: the cells table
(columns A to G under a header, so the cells row *i* is Data row *i* + 2), the changes table (I to O) and, when the named cell is a plain measure, that
cell's member values (Q). Sheet `Main` has one row a defined name, each name pointing at its column B: `KEY_CELLS_ROW`, `KEY_CELLS_COLUMN`,
`KEY_CELLS_VALUE` (the named row's key, as text), `OUT_CELLS_NUMBER` and, when `changes` is asked, `KEY_CHANGES_ROW`, `_COLUMN`, `_VALUE`, `_BY` and
`OUT_CHANGES_BEFORE`, `_AFTER`, `_CHANGE` (a name only for a figure the named row has). The named cells row is the first with a figure, a plain measure and at
most `workbook-rows` member rows; else the first with a figure. `OUT_CELLS_NUMBER` is `SUM`, `AVERAGE`, `MIN`, `MAX` or `COUNT` over the member values for a plain
measure (a spreadsheet recomputes it), and a reference to the engine's figure in Data otherwise; `OUT_CHANGES_CHANGE` is the difference of the two Data cells.
A workbook over `workbook-rows` rows is refused with the count (`ENG-5004`); a request whose table is missing writes a valid book with no names.

## 4. Codes

| Code | Kind | Meaning |
|---|---|---|
| `QRY-1001` | REFUSED | a request gives no view, or lacks the cell, split or date its output needs |
| `QRY-1003` | REFUSED | a view or formula does not read |
| `QRY-1004` | REFUSED | a function is not known, or an aggregate is used where it cannot be |
| `QRY-1005` | REFUSED | two values of the view are called the same, or the split is already on an axis |
| `QRY-2001`, `QRY-2002` | LIMIT | more cells (or holistic cells) than the budget |
| `QRY-2003` | LIMIT | more rows than one request reads |
| `QRY-3004` | UNAVAILABLE | `changes` and the host offers no answer at the other date |
| `QRY-4001` | REFUSED | the rows of a cell that is not in the view or is an Others member |

The engine also raises three codes of the host contract, each where its fact is the same: `ENG-3005` (REFUSED) for an explanation of a cell that is
not a figure of the answer, `ENG-5004` (LIMIT) for a workbook over `workbook-rows` (the words name the option), and `ENG-4003` (NOT_PERMITTED) if the
pivot engine ever reports a masked figure (a masked column is absent from the table the engine is given, so a view that names one is `not found`).

## 5. Lifecycle

`init` reads the options; `start` acquires nothing (the engine holds no connection, thread or executor); `suspend` and `resume` flip the state the
host gates on; `shutdown` is idempotent. `health()` follows the lifecycle; `stats()` is the `EngineMeter` every ask goes through. A session holds
nothing between asks but the inputs' handle, so the engine always runs per viewer.
