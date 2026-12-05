# Assumptions and open questions

This document separates what the brief actually says from what was decided where it is
silent. Nothing in the second or third section should be read as a confirmed business
requirement.

## 1. Stated in the brief or the starter code

| Requirement | Source |
|---|---|
| Drivers keep **80%** of a standard fare and **70%** of a pool fare | starter code and its header comment |
| Amounts are in **pesewas** (whole numbers) | starter code ("totals what each driver earned, in pesewas") |
| Settlement must be correct every day, including busy days, "to the last cedi" | brief |
| No crashes and no file failures | brief |
| **Reporting must not change** ("reporting exactly what the original reports") | brief |
| Deliveries are coming as a third trip type, "settled with their own rules" | brief |
| A new trip type must not be able to silently break the totals | brief |
| The duplicate check on pool settlement notes, and the report's pool trip count being the number of unique notes | starter code (`addWarning`, `warnings.size()`) |
| A one-minute limit on a run | starter code (`awaitTermination(1, MINUTES)`) |

## 2. Decided because the brief is silent

| Decision | Why | Who decided |
|---|---|---|
| **One invalid record aborts the whole settlement** (no report, exit 1), rather than settling the valid records and setting the rest aside | Paying nobody today is recoverable; paying wrong amounts damages driver trust. Setting records aside would need a process for paying them later, which does not exist. | Product owner (chosen during the lab) |
| **Negative fares are rejected; zero fares are accepted** | The original accepted anything. A negative fare could be a refund or a data error, and the brief describes no refunds. A zero fare is plausible (a cancelled or free ride). | Product owner, on the engineer's recommendation |
| **Blank lines are rejected** | A blank line can mean a truncated file. The generator never writes them. | Product owner, on the engineer's recommendation |
| **Type codes are exact and case-sensitive** (`Standard` and ` POOL` are rejected) | Guessing at intent in payroll data is riskier than asking someone to fix the file | Engineer |
| **Rounding stays per trip, rounded down** | It is what the original did; changing it would change every driver's pay | Engineer, from the "no change to reporting" requirement |
| **The one-minute limit applies to the whole run** and a timeout aborts the run | Same limit as the original, but the original ignored the timeout and reported partial totals | Engineer |
| **The reconciliation summary goes to `settlement-summary.txt`** in the folder where the job runs, not to stdout | stdout carries the report, which must not change | Product owner |
| **A summary is written even when a run fails** (status ABORTED) | Otherwise an earlier SETTLED summary could be mistaken for today's | Engineer |
| **A pool fare counts every time, even if its note is a duplicate** | That is what the original did: `poolFares` was added before the duplicate check | Engineer, preserving behaviour |

## 3. Assumptions that could affect correctness

- **Trip IDs are unique within a day.** In the sample data every pool trip ID is unique, so
  the duplicate-note rule never removes anything. If the same trip appeared twice in the logs,
  the driver would be paid twice (as in the original). Only the note would be de-duplicated.
  Whether duplicate trips should be rejected is a business question (below).
- **Each file is complete when the job runs.** The job cannot tell a file that is still being
  written from a finished one, except that a blank or truncated last line will usually be
  rejected.
- **Driver IDs are exact strings.** `DRIVER_01` and `driver_01` would be two different drivers.

## 4. Questions for the business

1. **What share does a delivery driver keep?** The code deliberately has no delivery rules
   until this is decided. Once it is, adding them is one new trip type class and one line in
   the list of registered types, as described in
   [DESIGN_DECISIONS.md §6](DESIGN_DECISIONS.md#6-trip-types-and-adding-deliveries-safely).
2. **Do deliveries carry extra data** (distance, parcel size, waiting time) that the share
   depends on? The log format would need another column, and `Trip` and the parser would
   change with it.
3. **Should the report have a delivery line**, like "Pool fares collected"? The report format is
   a contract with finance, so it will not change without that decision.
4. **Should a repeated trip ID be an error?** Today it would be paid twice.
5. **Are refunds or adjustments ever in the logs?** If so, negative fares need a defined
   meaning instead of being rejected.
6. **Should bad records be set aside instead of blocking the whole day**, once a process for
   paying them later exists?
