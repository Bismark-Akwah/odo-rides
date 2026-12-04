# Odo Rides: Daily Driver Settlement

Odo Rides is a ride-hailing startup. At the end of each day this job reads the day's trip
logs (many files), works out what each driver earned, and prints the payout report that
drivers are paid from.

The original program was a single class. It was **wrong under load**: totals were short on
every multi-threaded run, workers crashed in about one run in five, and log readers were
never closed. Every failure was silent, and the process still exited with code 0. This
repository holds the diagnosis, the corrected program, before-and-after evidence from the
provided stress harness, automated tests, and one improvement: a reconciliation summary
for finance.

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
| [docs/TESTING_AND_EVIDENCE.md](docs/TESTING_AND_EVIDENCE.md) | Before/after stress results, tests, failure cases, what the evidence proves and what it does not |
| [docs/JAVA_CONCEPTS.md](docs/JAVA_CONCEPTS.md) | The Java concepts used, explained against this code |
| [docs/LIVE_REVIEW_GUIDE.md](docs/LIVE_REVIEW_GUIDE.md) | A walkthrough for the live review, with likely questions |
| [docs/ASSUMPTIONS.md](docs/ASSUMPTIONS.md) | What the brief states, what was decided where it is silent, and open business questions |

## Technology

- Java 21 (compiled with `--release 21`; tested on OpenJDK 25 and with Maven on JDK 21)
- Maven. The application has no runtime dependencies; JUnit 5 is used for tests only.

## Architecture

```
src/main/java/com/amalitech/odo/
├── BatchTally.java            entry point (run | stress | generate); keeps the provided stress harness unchanged
├── domain/
│   ├── Trip.java              sealed interface: the complete list of trip kinds
│   ├── StandardTrip.java      record
│   └── PoolTrip.java          record
├── parsing/
│   ├── TripLogParser.java     one log line -> Trip, or a MalformedRecordException naming file and line
│   └── MalformedRecordException.java
├── settlement/
│   ├── SettlementPolicy.java  the only class that knows the shares (80% / 70%): exhaustive switch over Trip
│   ├── TripSettlement.java    what one trip contributes
│   ├── FileTally.java         per-file running total, confined to one thread (no locks needed)
│   ├── SettlementJob.java     parallel run: one task per file, results via Future, merged on the calling thread
│   ├── SettlementResult.java  immutable final result
│   ├── SettlementStats.java   control figures for reconciliation
│   └── SettlementException.java
├── reconciliation/
│   ├── Reconciliation.java    five checks that the books balance
│   ├── ReconciliationReport.java
│   └── SummaryWriter.java     writes settlement-summary.txt (atomically)
└── report/
    └── ReportPrinter.java     the payout report, in exactly the original format
```

How a run flows: `BatchTally` lists `data/*.log` → `SettlementJob` submits one task per file →
each task reads its file with `TripLogParser`, prices each trip with `SettlementPolicy` and adds
it to its own `FileTally` → the calling thread collects each `FileTally` through its `Future` and
merges them in file order → `Reconciliation` checks the result → `SummaryWriter` writes
`settlement-summary.txt` → `ReportPrinter` prints the report. Any failure at any step stops the
run: no report is printed, the summary says ABORTED, and the exit code is 1.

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

# automated tests (59)
mvn test

# runnable jar (runs the tests too)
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
4. `refactor:` split by responsibility, sealed trip types, `com.amalitech.odo` packages
5. `fix:` cancelled workers awaited (found by the tests) → `test:` 45 tests
6. `feat:` reconciliation summary (14 more tests)
7. `docs:` this documentation
