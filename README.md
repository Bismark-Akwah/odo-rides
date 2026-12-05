# Odo Rides: Daily Driver Settlement

Odo Rides is a ride-hailing startup. At the end of each day this job reads the day's trip
logs (many files), works out what each driver earned, and prints the payout report that
drivers are paid from.

The original program was a single class. It was **wrong under load**: totals were short on
every multi-threaded run, workers crashed in about one run in five, and log readers were
never closed. Every failure was silent, and the process still exited with code 0. This
repository holds the diagnosis, the corrected program, before-and-after evidence from the
provided stress harness, automated tests at 100% line, branch and mutation coverage, and one
improvement: a reconciliation summary for finance.

| | Original | Corrected |
|---|---|---|
| `stress` (200 runs × 16 threads) | **200 wrong**, 44–48 runs with a crashed worker, **0 correct** | **0 wrong**, 0 crashed, **200 correct** |
| Log readers (200 runs) | 30,000 opened, **0 closed** | 30,000 opened, 30,000 closed |
| `run` (normal report) | 17% short; DRIVER_01 paid 7,870 instead of 2,603,875; exit 0 | exact; report format unchanged |
| Bad data (e.g. an unknown `DELIVERY` row) | silently ignored, paid without it | run aborted with file and line, exit 1 |

The full evidence and numbers are in [docs/TESTING_AND_EVIDENCE.md](docs/TESTING_AND_EVIDENCE.md).

## Documentation

| Document | What it covers |
|---|---|
| [DIAGNOSIS.md](DIAGNOSIS.md) | The original defects: root cause, why they were intermittent, business risk, ranking. Written and committed before any code change, and kept as a historical record. |
| [docs/DESIGN_DECISIONS.md](docs/DESIGN_DECISIONS.md) | How each defect was fixed and why, alternatives rejected, how a new trip type (deliveries) is added safely, and the improvement |
| [docs/TESTING_AND_EVIDENCE.md](docs/TESTING_AND_EVIDENCE.md) | Before/after stress results, tests, coverage and mutation testing, failure cases, what the evidence proves and what it does not |
| [docs/ASSUMPTIONS.md](docs/ASSUMPTIONS.md) | What the brief states, what was decided where it is silent, and open business questions |

## Technology

- Java 21 (compiled with `--release 21`). Built and tested with Maven on JDK 21 and on JDK 25.
- Maven. The application has no runtime dependencies. JUnit 5 is used for tests only; JaCoCo
  (coverage) and PIT (mutation testing) run as build plugins on `mvn verify`.

## Architecture

```
src/main/java/com/amalitech/odo/
├── BatchTally.java              entry point only: builds a CommandLine and exits with its status
├── app/
│   ├── CommandLine.java         run | stress | generate; the single list of registered trip types
│   ├── DailySettlement.java     one day: settle, reconcile, write the summary, print the report
│   └── TripLogDirectory.java    lists data/*.log in name order; opens logs, counting readers opened/closed
├── domain/
│   ├── Trip.java                record: driver, trip id, trip type, fare; refuses invalid values
│   ├── TripType.java            interface: a type's code in the logs and its settlement rule
│   ├── TripShare.java           what one trip pays the driver and adds to pool fares
│   └── TripTypeRegistry.java    code -> TripType; refuses duplicate or invalid codes at startup
├── triptypes/
│   ├── StandardTripType.java    STANDARD: driver keeps 80%
│   └── PoolTripType.java        POOL: driver keeps 70%; fare counts to pool fares; writes a note
├── parsing/
│   ├── TripLogParser.java       one log line -> Trip, or a MalformedRecordException naming file and line
│   └── MalformedRecordException.java
├── settlement/
│   ├── TripSettlement.java      what one trip contributes
│   ├── FileTally.java           per-file running total, confined to one thread (no locks needed)
│   ├── SettlementJob.java       parallel run: one task per file, results via Future, merged on the calling thread
│   ├── SettlementResult.java    immutable final result
│   ├── SettlementStats.java     control figures for reconciliation
│   └── SettlementException.java
├── reconciliation/
│   ├── Reconciliation.java      five checks that the books balance
│   ├── ReconciliationReport.java
│   └── SummaryWriter.java       writes settlement-summary.txt (atomically)
├── report/
│   └── ReportPrinter.java       the payout report, in exactly the original format
└── harness/
    ├── StressHarness.java       the provided stress harness: same checks, same output lines
    └── SampleDataGenerator.java the provided sample-data generator, unchanged in what it writes
```

How a run flows: `CommandLine` starts a `DailySettlement` → `TripLogDirectory` lists `data/*.log` →
`SettlementJob` submits one task per file → each task reads its file with `TripLogParser`, which
looks up each row's `TripType` in the registry; the trip type settles the trip, and the result is
added to the task's own `FileTally` → the calling thread collects each `FileTally` through its
`Future` and merges them in file order → `Reconciliation` checks the result → `SummaryWriter`
writes `settlement-summary.txt` → `ReportPrinter` prints the report. Any failure at any step stops
the run: no report is printed, the summary says ABORTED, and the exit code is 1.

**Adding deliveries** means one new `TripType` class and one entry in the list in `CommandLine`;
no existing class changes. See
[DESIGN_DECISIONS.md §6](docs/DESIGN_DECISIONS.md#6-trip-types-and-adding-deliveries-safely).

## Build, run and test

Run every command from the project root (the job reads `data/` relative to where it runs).

```bash
# build
mvn -q compile
#   or, without Maven:
javac --release 21 -d target/classes $(find src/main/java -name '*.java')

# settle the day: prints the payout report and writes settlement-summary.txt
java -cp target/classes com.amalitech.odo.BatchTally run

# stress harness: runs the job many times and compares every result with data/EXPECTED.txt
java -cp target/classes com.amalitech.odo.BatchTally stress            # 200 runs on 16 threads
java -cp target/classes com.amalitech.odo.BatchTally stress 1000 32    # runs, then threads

# automated tests (126)
mvn test

# tests + coverage + mutation testing; fails unless coverage and mutation score are 100%
mvn verify
#   reports: target/site/jacoco/index.html  (coverage)
#            target/pit-reports/index.html   (mutation testing)

# runnable jar (runs the tests, not the mutation testing)
mvn -q package
java -jar target/odo-rides.jar stress

# regenerate the sample data (optional; rewrites data/ and data/EXPECTED.txt)
java -cp target/classes com.amalitech.odo.BatchTally generate
```

## Expected behaviour

On the supplied data, `run` prints exactly this and exits 0:

```
Earnings per driver (pesewas):
  DRIVER_01: 2603875
  ...
  DRIVER_12: 2618707
Pool fares collected: 2916834 (662 pool trips)
Total paid to drivers: 31961066
```

It also writes `settlement-summary.txt` with `Status: SETTLED`, control totals (trips, fares and
driver pay by type, gross fares, paid to drivers, retained by Odo) and five passed checks.

If anything is wrong (an unreadable file, a malformed or unknown record, a timeout, or a failed
reconciliation check), `run` prints `SETTLEMENT ABORTED, no payout figures produced: <reason>` to
stderr, prints no report, writes an ABORTED summary, and exits 1. For example:

```
SETTLEMENT ABORTED, no payout figures produced: data\trips_042_h17.log line 17: unknown trip type 'DELIVERY'
```

`stress` should report `0 wrong, 0 with a crashed worker` and equal numbers of readers opened and
closed, at any thread count.

## Repository history

Each commit is one logical step, and the evidence for each step is in `evidence/after/`, named
after the step:

1. `chore: import original starter`: the untouched starter
2. `docs: record original settlement failure diagnosis`: DIAGNOSIS.md and baseline evidence, before any code change
3. `fix:` readers closed → per-file isolation → loud failures
4. `refactor:` split by responsibility, `com.amalitech.odo` packages
5. `fix:` cancelled workers awaited (found by the tests) → `test:` 45 tests
6. `feat:` reconciliation summary (14 more tests)
7. `docs:` documentation
8. `refactor:` `BatchTally` split into entry point, command line, daily settlement and harness
   (step 7 evidence) → each trip type settles its own trips, so new types are added by extension
   (step 8) → summary writer's fallback made testable
9. `test:` 126 tests, 100% line, branch and mutation coverage (step 9) → `build:` `mvn verify`
   enforces both (step 10)
10. `docs:` this documentation brought up to date
