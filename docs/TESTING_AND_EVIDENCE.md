# Testing and evidence

Every number in this document comes from a raw output file in `evidence/`. Each raw file
records the command, the time (UTC), the commit it ran against and the exit code. Nothing
here is typed in from memory.

**Environment:** Windows 11, OpenJDK 25.0.5 running code compiled with `--release 21`; Maven
3.10.1 on JDK 21 for the tests. The data is the supplied `data/` folder: 150 files and 9,000
trips (8,338 STANDARD, 662 POOL) across 12 drivers. The expected answer is in
`data/EXPECTED.txt`: grand total **31,961,066**, pool fares **2,916,834**, **662** pool notes.

## 1. The stress harness, before and after

The same provided harness, unchanged, with the same configurations.
- **Before:** the original starter (`6d9b3ef`), from `evidence/before/baseline-stress.txt`.
- **After:** the final code (`f5074b6`), from `evidence/after/step6-reconciliation-stress.txt`.

| Runs × threads | Before: wrong / crashed runs / correct | After: wrong / crashed runs / correct | Readers opened / closed, before → after |
|---|---|---|---|
| 200 × 16 (default), run 1 | 200 / 46 / **0** | 0 / 0 / **200** | 30,000 / **0** → 30,000 / **30,000** |
| 200 × 16, run 2 | 200 / 44 / 0 | 0 / 0 / 200 | 30,000 / 0 → 30,000 / 30,000 |
| 200 × 16, run 3 | 200 / 48 / 0 | 0 / 0 / 200 | 30,000 / 0 → 30,000 / 30,000 |
| 200 × 16, run 4 (before only) | 200 / 47 / 0 | — | 30,000 / 0 |
| 200 × 1 (control) | 0 / 0 / 200 | 0 / 0 / 200 | 30,000 / 0 → 30,000 / 30,000 |
| 200 × 4 | 200 / 41 / 0 | 0 / 0 / 200 | 30,000 / 0 → 30,000 / 30,000 |
| 200 × 32 | 200 / 40 / 0 | 0 / 0 / 200 | 30,000 / 0 → 30,000 / 30,000 |
| 1000 × 16 | 1000 / 196 / 0 | 0 / 0 / **1000** | 150,000 / 0 → 150,000 / 150,000 |

**Speed:** 200 runs on 16 threads took 5–6 s before and 4–6 s after; 1,000 runs took 24 s before
and 17 s after. The fix did not make the job slower.

**One subtlety for reading the "after" column.** The harness counts a crashed worker only when
an exception reaches the thread's default handler. In the corrected code a worker's exception
travels back through `Future.get()` and would abort the stress run with a stack trace. So
"0 crashed" here means no exception was thrown at all; if one had been, the run would have
stopped loudly rather than counting it quietly.

### Progress step by step (200 × 16)

| Step | Commit | Wrong | Crashed runs | Readers closed | Evidence |
|---|---|---|---|---|---|
| Original | `6d9b3ef` | 200 | 44–48 | 0 | `before/baseline-stress.txt` |
| Readers closed | `21f6e7d` | 200 | 20 | 30,000 | `after/step1-readers-stress.txt` |
| Per-file isolation | `b28b296` | **0** | **0** | 30,000 | `after/step2-isolation-stress.txt` |
| Loud failures | `06f6916` | 0 | 0 | 30,000 | `after/step3-loud-failures-stress.txt` |
| Refactor, sealed types | `342bea7` | 0 | 0 | 30,000 | `after/step4-refactor-stress.txt` |
| Package rename | `4d3e556` | 0 | 0 | 30,000 | `after/step4b-package-rename-stress.txt` |
| Await cancelled workers | `aa67c0f` | 0 | 0 | 30,000 | `after/step5-shutdown-fix-stress.txt` |
| Entry point moved | `9d7b7ce` | 0 | 0 | 30,000 | `after/step5b-entrypoint-move-stress.txt` |
| Reconciliation summary | `f5074b6` | 0 | 0 | 30,000 | `after/step6-reconciliation-stress.txt` |

The step 1 crash count (20, against 40–48 before) is timing noise, not a fix. Closing files
changes the timing slightly; the crashing code was untouched until step 2.

## 2. The normal report

| | Before (`baseline-normal-run.txt`) | After (`step6-reconciliation-normal-run.txt`) |
|---|---|---|
| Grand total | 26,432,492 (**5,528,574 short, 17%**) | **31,961,066** |
| DRIVER_01 | 7,870 | 2,603,875 |
| Pool fares | 2,421,312 (501 notes) | 2,916,834 (662 notes) |
| Worker crashes | about 43 stack traces | none |
| Exit code | **0** | 0 |

The report printed after each step was compared byte for byte (`cmp`) with the step 2 report,
and it is identical at every later step. Each driver's figure equals the single-threaded run of
the original, which was the only configuration in which the original was correct.

## 3. Why the original was wrong: the `HashMap` probe

`evidence/before/hashmap-probe/` holds a throwaway program that drives the **unmodified**
original and looks only at runs in which **no worker crashed**. This separates the map's own
damage from the damage caused by crashes.

| Runs × threads | Crash-free runs | Crash-free but wrong | `size()` ≠ real entry count |
|---|---|---|---|
| 500 × 16 | 446 | 446 | 70 |
| 500 × 4 | 440 | 440 | 137 |
| 3000 × 16 | 2,706 | 2,706 | 286 |

So the totals were wrong even without any crash (lost updates), and the map's internal state
was corrupted (for example `size()=33` with 12 drivers). Both have to be fixed, which is why
"use a thread-safe map" alone was not enough. See
[DESIGN_DECISIONS.md §3](DESIGN_DECISIONS.md#3-concurrency-no-shared-mutable-state-d1-d3-d7).

## 4. Bad data: the original paid without it, the corrected job refuses

Ten defects were injected, one at a time, into scratch copies of `data/` (the repository's data
was never modified). Each scratch folder also started with a stale summary saying `SETTLED`.
The results are in `evidence/after/step6-failure-cases.txt`; the messages are identical in
steps 3, 4 and 6.

| Injected | Message (stderr) | Exit | Summary |
|---|---|---|---|
| `DELIVERY` type | `data\trips_042_h17.log line 17: unknown trip type 'DELIVERY'` | 1 | ABORTED |
| `Standard` (wrong case) | `...trips_080_h10.log line 20: unknown trip type 'Standard'` | 1 | ABORTED |
| fare `45.50` | `...line 5: fare is not a whole number of pesewas: '45.50'` | 1 | ABORTED |
| 3 fields | `...line 9: expected 4 fields DRIVER,TRIP_ID,TYPE,FARE but found 3: ...` | 1 | ABORTED |
| 5 fields | `...line 3: expected 4 fields ... but found 5: ...` | 1 | ABORTED |
| fare `-4000` | `...line 12: negative fare -4000` | 1 | ABORTED |
| blank line | `...trips_150_h20.log line 30: blank line` | 1 | ABORTED |
| empty driver | `...trips_001_h06.log line 2: empty driver id` | 1 | ABORTED |
| unreadable file | `could not read data\trips_151_h06.log: ... (Access is denied)` | 1 | ABORTED |
| no `data/` folder | `cannot list trip logs in data: java.nio.file.NoSuchFileException: data` | 1 | ABORTED |

All 10 exit with code 1, print no report, and replace the stale SETTLED summary (0 left behind).
On the same inputs, the original would have silently dropped the trip (unknown or wrong-case
type), killed a worker and lost the rest of the file (bad fare, short line, blank line), or
printed one line and paid without the file (unreadable file). It would have exited 0 in every
case.

## 5. Adding a trip type: the compiler catches what is forgotten

`evidence/after/step4-delivery-compile-check.txt`, run on a scratch copy of the source:

| Scenario | Result |
|---|---|
| A. `DeliveryTrip` created but not added to `permits` | `error: class is not allowed to extend sealed class: Trip` |
| B. Added to `permits`, settlement rules not written | `SettlementPolicy.java:24: error: the switch expression does not cover all possible input values` |

Not forgetting the parser is covered by a test (§6). A wrong percentage is covered by the
reconciliation check:

`evidence/after/step6-misset-share-check.txt`: `POOL_DRIVER_SHARE_PERCENT = 700` (a typo for
70) **compiles**. The run then fails the check "no trip pays the driver more than its fare"
(662 trips out of range), prints no report, exits 1, and replaces the earlier SETTLED summary
with ABORTED. Paid, it would have cost **18,376,361 pesewas** too much in one day.

The summary's own figures were checked independently with `awk` over the raw logs: gross fares
40,320,534; STANDARD 8,338 trips, 37,403,700 fares, 29,919,589 driver pay; POOL 662 trips,
2,916,834 fares, 2,041,477 driver pay; DRIVER_01 730 trips. They all match
`evidence/after/step6-settlement-summary.txt`.

## 6. Automated tests

`mvn test` runs **59 tests, 0 failures** (`evidence/after/step6-regression-tests.txt`).

| Test class | Tests | What it shows |
|---|---|---|
| `SettlementPolicyTest` | 7 | 80% and 70%; rounding down per trip (fare 1 → 0, 99 → 79 / 69); zero fare; **matches the original formula for every fare 0–100,000**; overflow throws instead of wrapping |
| `TripLogParserTest` | 16 | valid STANDARD and POOL; 12 kinds of invalid line, each with its exact message; **every trip kind in `permits` has a type code** (the delivery guard) |
| `TripTest` | 4 | records refuse empty IDs and negative fares; zero is accepted |
| `FileTallyTest` | 10 | totals for the same driver add up; a duplicate note is listed once while its pool fare still counts every time (the original rule); merging across files; result is sorted and immutable; overflow; control figures; share violations, with examples capped at five |
| `SettlementJobTest` | 10 | several files; empty file; no files; a bad record aborts the run with file and line; an unreadable file aborts; **every reader is closed after success and after failure**; the deadline; **exact totals at 1, 2, 8, 32 and 64 threads, 10 runs each, under heavy contention** (300 files, 3 drivers); sample data equals `EXPECTED.txt` |
| `ReconciliationTest` | 7 | a consistent result passes all five checks; **each check fails on its own** when its figure is wrong; the sample data reconciles |
| `SummaryWriterTest` | 4 | SETTLED layout; ABORTED with DO NOT PAY; ABORTED-before-result with reason; the atomic write replaces the old file and leaves no temporary file |
| `ReportPrinterTest` | 1 | the exact original report format |

**The tests found a real bug.** `everyReaderIsClosedAfterAFailureToo` failed on **5 of 5**
attempts against the code at that point (`evidence/after/step5-tests-before-fix.txt`: up to 6
readers still open when `run()` returned). After the fix in `aa67c0f` it passed **5 of 5**
(`step5-regression-tests.txt`). The stress harness could not have found this, because it only
uses valid data and valid data never fails.

## 7. What this evidence proves, and what it does not

**It proves:**
- The original was wrong in every multi-threaded run, crashed intermittently, and leaked every
  reader. The corrected job gave the exact answer in **2,200 harness runs** on the final
  code (§1) and in every earlier step after isolation, with every reader closed.
- The report format did not change (byte comparison).
- Every injected bad input stops the payout with a precise reason.
- A forgotten trip type is caught by the compiler or a test, and a wrong percentage by
  reconciliation.

**It does not prove:**
- **That no race can ever occur.** A finite number of runs shows that no race *appeared*. The
  argument that none can occur is the design: workers share no mutable state, and the results
  are handed over through `Future.get()`. The tests and stress runs support that argument;
  they do not replace it.
- **That the log data itself is right.** Reconciliation checks internal consistency. A wrong
  fare in the log would be settled consistently and pass.
- **The "cannot open new files" symptom of the leak.** It was not reproduced on this machine,
  because Windows allows a very large number of open handles. The leak itself was measured
  (0 of 150,000 readers closed) and fixed (150,000 of 150,000).
- **Performance at much larger volumes.** Only the supplied volume (9,000 trips) and the
  test's 12,000 trips were measured.

## 8. Commands

```bash
javac --release 21 -d target/classes $(find src/main/java -name '*.java')
java -cp target/classes com.amalitech.odo.BatchTally run
java -cp target/classes com.amalitech.odo.BatchTally stress            # 200 × 16
java -cp target/classes com.amalitech.odo.BatchTally stress 200 1
java -cp target/classes com.amalitech.odo.BatchTally stress 200 4
java -cp target/classes com.amalitech.odo.BatchTally stress 200 32
java -cp target/classes com.amalitech.odo.BatchTally stress 1000 16
mvn test
```

To reproduce the "before" numbers, check out the original starter, where the class is in the
default package:

```bash
git checkout 6d9b3ef
javac -d target/classes src/main/java/BatchTally.java
java -cp target/classes BatchTally stress
git checkout main
```

## 9. Evidence index

| File | What it is |
|---|---|
| `before/baseline-stress.txt` | original, 8 stress configurations |
| `before/baseline-normal-run.txt` | original `run` |
| `before/baseline-observations.md` | summary written at diagnosis time |
| `before/hashmap-probe/` | probe source and output |
| `after/step1-*` … `after/step6-*` | stress, `run`, failure cases and tests after each step, named after the step |
| `after/step4-delivery-compile-check.txt` | compiler errors for an incomplete delivery change |
| `after/step5-tests-before-fix.txt`, `step5-regression-tests.txt` | the test suite failing, then passing |
| `after/step6-misset-share-check.txt` | a wrong percentage refused |
| `after/step6-settlement-summary.txt` | the summary written for the sample data |
