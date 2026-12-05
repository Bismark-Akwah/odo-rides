# Diagnosis: Odo Rides settlement job (original program)

This file was written and committed **before any change to the source code**. It describes the
original `src/main/java/BatchTally.java` as provided (commit `6d9b3ef`). Line numbers refer to
that version. The evidence is in `evidence/before/`, summarised in
[`evidence/before/baseline-observations.md`](evidence/before/baseline-observations.md).

Each finding is marked:
- **Confirmed (observed)**: reproduced in the saved evidence.
- **Confirmed (code)**: certain from reading the code, but the sample data does not trigger it.
- **Hypothesis**: plausible and consistent with the evidence, but not reproduced.

## 1. What I observed

| Run | Result |
|---|---|
| `stress` 200 × 16, four times | 200/200 wrong every time; 44–48 runs with a crashed worker; **0 correct** |
| `stress 200 1` (single-thread control) | **200/200 correct**, no crashes |
| `stress 200 4` / `200 32` / `1000 16` | every run wrong; crashes in about 20–24% of runs |
| Readers, every configuration | opened 150 per run, **closed 0** |
| `run` (8 threads) | about 43 worker crashes printed. Report still produced: grand total 26,432,492 instead of 31,961,066 (**17% short**); DRIVER_01 7,870 instead of 2,603,875. **Exit code 0** |

**What this tells us:**
- **Wrong totals: load-dependent.** They disappear completely with one thread, so the arithmetic
  is right and the shared data is the problem.
- **Crashes: intermittent.** They happen in roughly 1 run in 5, and only when there is more than one thread.
- **Reader leak: deterministic.** It happens on every run, whatever the thread count.
- **Every wrong total was an underpayment.**

## 2. Defects, ranked by risk to the business

### D1. Driver totals kept in an unsynchronised `HashMap`: **Critical**, Confirmed (observed)

**Where:** line 19 `final Map<String, Long> totals = new HashMap<>()`, updated on lines 49 and 51:
```java
totals.put(key, totals.getOrDefault(key, 0L) + value * 80 / 100);
```

**Root cause.** Every worker thread updates the same `HashMap`, and nothing coordinates them. This causes two separate problems.

1. **Lost updates.** `getOrDefault` followed by `put` is a *read-modify-write*: three steps
   (read, add, write back), not one indivisible action. Suppose two workers handle trips for
   the same driver at the same moment:
   - Both read 1,000.
   - One writes 1,000 + 300, the other writes 1,000 + 500.
   - The second write overwrites the first. One trip's earnings vanish.

   The `final` on the field (and the comment next to it) is misleading. `final` stops the
   *field* from being pointed at a different map. It does nothing to make the map's *contents*
   safe to change from several threads.
2. **Corruption of the map's internal structure.** `HashMap` is not designed for concurrent
   writes at all.
   - Its internal `size` counter is updated with the same kind of unprotected `++`.
   - Two threads inserting into the same bucket can overwrite each other's node.
   - A resize can run while another thread is reading or writing.

   The probe shows this directly: in 286 of 2,706 crash-free runs, `size()` disagreed with the
   real entry count (one example: `size()=33` for 12 drivers). A corrupted `size` can trigger
   unnecessary resizes. During a resize, a `getOrDefault` can fail to find an entry that exists,
   and the `put` that follows restarts that driver from zero. That is how DRIVER_01 ended a run
   on 7,870 instead of 2,603,875.

**Why it is load-dependent and intermittent.** A lost update needs two threads to touch the same
driver within the same few nanoseconds. Whether that happens depends on how the operating system
schedules the threads, which is different on every run.
- With 12 drivers and 9,000 updates spread over several threads, a collision is practically
  certain in every run, which is why 100% of multi-threaded runs were wrong.
- *How much* is lost varies from run to run.
- With one thread there is no interleaving, which is why the control run is always correct.
- A busy day means more trips and more files, so more chances to collide.

**Business risk.** Drivers are underpaid, **silently**: no exception, no log line, and the report
looks normal. The error lands on the busiest days, which are exactly when hand-checking is hardest.
A finance team spot-checking a few drivers can easily miss a shortfall of 100–300k pesewas spread
across twelve drivers.

### D2. Worker failures are invisible and the job reports success: **Critical**, Confirmed (observed + code)

**Where:**
- Line 72 `pool.execute(() -> processFile(f))`.
- Lines 73–74 `shutdown()` / `awaitTermination(1, MINUTES)`: the `boolean` it returns is ignored.
- `main` always returns normally.
- Lines 43–47 parse with `split`, `p[3]`, `Long.parseLong` and no validation.

**Root cause.**
- A task submitted with `execute` that throws an unchecked exception just dies. The exception goes
  to the thread's default handler, which prints a stack trace, and the executor starts a
  replacement thread. Nothing tells `tally()` that a file was only half processed.
- If `awaitTermination` times out, `tally()` adds up whatever it has so far and carries on.
- The process exits with code 0 either way.
- The same applies to a malformed line: a short row gives `ArrayIndexOutOfBoundsException`, and a
  non-numeric fare gives `NumberFormatException`. Either one silently drops the rest of that file.

**Evidence.**
- Normal run: about 43 crashed workers (thread names up to `pool-1-thread-43` in an 8-thread
  pool), yet a full report was printed and the process exited with code 0.
- The timeout path is a code finding: the job finishes in milliseconds, so it was not triggered.
- The malformed-line path is also a code finding: the sample data is clean.

**Business risk.** This defect turns every other failure into a *confidently wrong payout*. A job
that crashed loudly would be safe, because nobody would pay from it. This one prints a believable
report built from partial data, and any scheduler or script sees "success".

### D3. Pool notes kept in an unsynchronised `ArrayList`, with check-then-add de-duplication: **High**, Confirmed (observed)

**Where:** line 21 `final List<String> warnings = new ArrayList<>()`. Lines 61–67 `addWarning`
loops over `warnings` (line 63) and then calls `warnings.add(msg)` (line 66).

**Root cause.**
1. **Crash.** One thread loops over the list while another thread adds to it. `ArrayList`'s
   iterator notices the structural change and throws `ConcurrentModificationException`. That is
   the crash in every stack trace we captured. Because of D2, the crash kills the worker and the
   rest of that file is never counted: both its STANDARD and its POOL trips.
2. **Silent lost notes.** `add` is itself a read-modify-write on the list's internal `size`, so
   two threads can write to the same slot. In the evidence, notes come out short even in runs
   where nothing crashed.
3. **De-duplication race (Confirmed (code), not observed).** "Check whether the note is there,
   then add it" is two steps. Two threads with the same note can both see "not present" and both
   add it. In the sample data every pool trip ID is unique, so it was not triggered.
4. **Performance (Confirmed (code)).** The duplicate check scans the whole list, so the cost grows
   with the square of the number of pool trips (O(n²)). That also widens the time window in which
   the crash can happen.

**Why it is intermittent.** The crash needs one thread to be inside the loop at the moment another
adds. Pool trips are about 1 in 14 of all trips, so this happens in roughly 1 run in 5, not every run.

**Business risk.**
- A crash abandons the remainder of a file. This produced the largest shortfalls observed: as low
  as 13,057,483, which is 59% short.
- The pool trip count in the report is wrong in every multi-threaded run.

### D4. Log readers never closed: **High**, leak Confirmed (observed); resulting failure is a Hypothesis

**Where:** line 40 `BufferedReader r = openLog(f);`. There is no `close()` and no
try-with-resources. If a line fails to parse, the reader is abandoned there as well.

**Root cause.** Each opened file holds an operating-system file handle until it is closed. The
counters show 150 opened and **0 closed** on every run, at every thread count.

**Why it is deterministic.** It does not depend on timing at all; the code simply never closes the
reader. It is a leak per run that builds up over the lifetime of the process.

**Not reproduced here.** On this Windows machine, 150,000 leaked readers in one process did not
produce a "cannot open file" error.
- **Hypothesis:** Windows allows a very large number of open handles, and when the garbage
  collector reclaims an abandoned stream, the JVM's internal cleanup eventually releases its handle.
- On a typical Linux server (often 1,024 open files per process), a long-running process would
  reach the limit and fail with "Too many open files". That matches the brief's "after a while it
  starts failing to read new trip files".
- Relying on the garbage collector to release a handle is not a fix: when it runs is unpredictable.

**Business risk.** On its own this is an outage, which is at least visible. Combined with D5,
though, an unopenable file is skipped with a single printed line, and the payout goes out without it.

### D5. Read errors swallowed: **High**, Confirmed (code)

**Where:** lines 56–57.
```java
catch (IOException e) { System.out.println("could not read " + f + ": " + e.getMessage()); }
```

**Root cause.** A file that cannot be read, for example because of the leak in D4, a permissions
problem, or a file still being written, is reported on standard output and then skipped. The
totals are printed as if the day were complete.

**Evidence:** code reading. No read error happened with the sample data.

**Business risk.** A whole file of trips, about 60 trips or roughly 200k pesewas, is left out of
the payout. The only trace is a line that is easy to miss in the log.

### D6. Unknown trip types silently ignored: **High (latent)**, Confirmed (code)

**Where:** lines 48–55. An `if (STANDARD) … else if (POOL) …` with no `else`.

**Root cause.** Any other value in the type column falls through and contributes nothing:
- a new `DELIVERY` type
- a typo
- different capitalisation, such as `Standard`

There is no warning and no error. Nothing ties the parser and the earnings rules together, so
adding a trip type means finding every `if` by hand.

**Evidence:** code reading. The sample data contains only STANDARD and POOL.

**Business risk.** This is exactly what happened the last time a trip type was added: the totals
were silently wrong for a week. Deliveries are about to launch, so this will happen on the day they
appear in the logs unless the design changes.

### D7. `poolFares` is a plain `long` updated by several threads: **Medium**, Confirmed (observed)

**Where:** line 20 `long poolFares`, line 52 `poolFares = poolFares + value;`.

**Root cause.** The same lost-update race as D1, on a single field. A `long` is not even guaranteed
to be read or written in one step on every JVM (JLS §17.7).

**Why it is less frequent than D1.** There are only 662 pool updates per run, against 9,000 driver
updates, so collisions are rarer. In crash-free runs pool fares are often exact, but sometimes
slightly low (for example 2,912,287 against 2,916,834).

**Business risk.** The pool fares report is wrong. That misleads finance about pool revenue. It
does not change any individual driver's pay, which is why it ranks below the others.

## 3. Checked, not defects

- **The money arithmetic.** `value * 80 / 100` and `value * 70 / 100` use `long` integer
  arithmetic in pesewas, with each trip's share rounded down. That is exact and deterministic, and
  overflow is impossible at these amounts. The rounding is part of the reporting contract, so the
  fix must keep it exactly.
- **Visibility of results after the pool finishes.** When `awaitTermination` returns `true`,
  everything the workers wrote is guaranteed to be visible to the main thread. The danger is only
  the ignored timeout (D2), not visibility.
- **The `READERS_OPENED` / `READERS_CLOSED` counters** are `AtomicInteger` and correct.
- **Default character set (`FileReader`)** is not a problem for this data, which is plain ASCII.

## 4. The most dangerous defect for Odo Rides

**D1, the unsynchronised driver totals.** D2 is what lets D1 do its damage.

The founder's single requirement is that drivers are paid correctly, and losing drivers through
wrong pay is the stated biggest risk. D1 breaks that requirement in **every** multi-threaded run,
and it does so silently:
- it underpays without any error
- the size of the error changes from run to run
- it is worst on the busiest days

A crash or an outage gets noticed and fixed. A believable report that is a few percent short gets
paid out. D2 makes the crash-based defects (D3, D4 with D5) join D1 in that silent category,
because the job hides every failure and still exits with code 0. The finance team's manual spot
checks are the only thing currently standing between these defects and the drivers, and those
checks do not scale.

## 5. Not yet explained or open

- The "failing to read new trip files" symptom (D4) is not reproduced on this machine. It is
  explained by the leak and the code, but not demonstrated.
- The crash rate is roughly constant between 4 and 32 threads (40–48 runs per 200). More threads
  did not mean more crashes in these runs. Even 4 threads produce enough overlap.

---

## 6. Resolution (added after the fixes)

Everything above this line is the diagnosis as committed in `b17123b`, before any code
changed; it has not been edited. This section only records where each defect was fixed.
Design reasoning is in [docs/DESIGN_DECISIONS.md](docs/DESIGN_DECISIONS.md); numbers are in
[docs/TESTING_AND_EVIDENCE.md](docs/TESTING_AND_EVIDENCE.md).

| Defect | Fixed in | How | Evidence |
|---|---|---|---|
| D1 `HashMap` totals | `b28b296` | Each file is tallied in its own `FileTally`, confined to one worker, returned through a `Future` and merged on the calling thread. No mutable state is shared between workers. | `evidence/after/step2-isolation-stress.txt`: 0 wrong in every configuration |
| D2 invisible failures, exit 0 | `b28b296`, `06f6916`, `aa67c0f` | `Future.get()` re-throws worker failures; one overall deadline; a checked `SettlementException`; results are published only on success; `run` exits 1 with no report; cancelled workers are awaited before returning | `step3-failure-cases.txt`, `step5-tests-before-fix.txt` / `step5-regression-tests.txt` |
| D3 `ArrayList` notes | `b28b296` | Notes are collected per file and merged into a `LinkedHashSet` on one thread | 0 crashes in every configuration |
| D4 readers never closed | `21f6e7d` | try-with-resources | `step1-readers-stress.txt`: 30,000 opened, 30,000 closed |
| D5 read errors swallowed | `06f6916` | `IOException` propagates and aborts the run, naming the file | `step3-failure-cases.txt` (unreadable-file, missing-data-dir) |
| D6 unknown trip types ignored | `06f6916`, `342bea7`, `a0e54df` | An unknown type aborts the run with file and line. Since `a0e54df` each trip type is its own class, registered in one list; the parser accepts only registered codes, duplicate codes stop the program at startup, and a type without a settlement rule does not compile. (`342bea7` first used a sealed `Trip` with an exhaustive switch; that design was replaced so that new types are added without modifying existing classes.) | `step3-failure-cases.txt`, `step8-adding-a-trip-type.txt` |
| D7 `poolFares` race | `b28b296` | Summed per file, merged on one thread | pool fares exact in every run |

Found later, by the tests rather than by the stress harness: after a failed run, `run()`
returned while cancelled workers could still have files open. This was fixed in `aa67c0f`.

Later steps restructured the code without changing its results (`e8d9017`, `a0e54df`,
`ece4971`) and brought the tests to 100% line, branch and mutation coverage, enforced by
`mvn verify` (`d938620`, `fb55023`). The final code still gives 0 wrong runs and closes every
reader (`step11-final-stress.txt`).
