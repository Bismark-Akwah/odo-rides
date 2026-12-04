# Live review guide

A walkthrough to talk from, in the order a reviewer is likely to go. The aim is to explain the
project in your own words. The bold lines are the sentences worth being able to say without
looking.

## 1. The project in 30 seconds

Odo Rides pays drivers from a nightly job that totals the day's trips across 150 log files. The
job used a thread pool, and every worker wrote into the same `HashMap`, `long` and `ArrayList`
with no coordination. On every multi-threaded run the totals came out short. Workers crashed in
about one run in five. No file reader was ever closed. And every failure was silent: the job
still printed a believable report and exited 0.

**I diagnosed it with the stress harness before changing anything. I fixed it by removing
shared state instead of locking it, made every failure stop the payout, restructured it so a
new trip type can't be forgotten, and added a reconciliation summary that replaces finance's
manual spot-checks.**

## 2. How the original worked, and how it went wrong

Flow: list `data/*.log` → one task per file on an 8-thread pool (`execute`) → each task parses
lines and updates the **shared** `totals`, `poolFares` and `warnings` → `awaitTermination(1 min)`
→ sum and print.

Walk through the defects in order of risk (from DIAGNOSIS.md):

1. **Lost updates on the `HashMap` (D1), the most dangerous.**
   `totals.put(key, totals.getOrDefault(key, 0L) + share)` is read, add, write. Two workers on
   the same driver both read 1,000; one writes 1,300, the other 1,500, and 300 is gone. On top
   of that, `HashMap` isn't built for concurrent writes, so its internal state broke as well.
   The probe saw `size()=33` with 12 drivers, and one driver's entry vanished and restarted
   from zero (DRIVER_01: 7,870 instead of 2,603,875).
   **It underpays silently, on every busy day, and nothing signals it.**
2. **Failures were invisible (D2).** `execute` loses exceptions; the pool quietly replaces the
   dead thread; the timeout result was ignored; the exit code was always 0.
   **This is what turned every other bug into a confident, wrong payout.**
3. **`ArrayList` notes (D3).** One thread looped over the list in `addWarning` while another
   appended to it, which threw `ConcurrentModificationException`. That killed the worker, and
   the rest of its file was never counted, giving the biggest shortfalls (59% short in one run).
4. **Readers never closed (D4).** 150 leaked per run: 30,000 opened, 0 closed per stress run.
5. **`IOException` printed and skipped (D5).** An unreadable file was simply left out of the
   payout.
6. **Unknown trip types ignored (D6).** An `if/else if` with no `else`. This is how the last new
   trip type went wrong for a week.
7. **`poolFares` racy `long` (D7).** The same lost update, but it only affects the pool report,
   not driver pay, so it ranks lowest.

## 3. Why the failures were intermittent, and only under load

- **A race needs two threads at the same place within nanoseconds.** Whether that happens
  depends on how the operating system schedules threads, which is different on every run.
- **The 1-thread control run was always correct (200/200),** so the arithmetic was right and
  sharing was the problem. At 4, 16 and 32 threads every run was wrong. 12 drivers and 9,000
  updates make a collision almost certain; *how much* was lost varied from run to run.
- **The crash needed one thread to be inside the loop over the list at the moment another
  appended.** Pool trips are about 1 in 14 trips, so it happened in roughly 1 run in 5.
- **The leak was not intermittent at all.** It happened 150 times per run, at every thread
  count, including 1. It's deterministic but slow to show: on Linux a long-running process hits
  the open-file limit eventually, which matches "after a while it fails to read new files". On
  this Windows machine the limit was never reached, and I say so in the docs rather than claim
  I saw it.
- **Busy days mean more trips and more files, so more chances to collide.** That's why the
  founder saw it on the busy days.

## 4. Why each fix works

| Defect | Fix | Why it is the right tool |
|---|---|---|
| D1, D3, D7 | Each file tallied into its own `FileTally` by one worker, returned through a `Future`, merged on the main thread | **No shared mutable state, so nothing to race on.** `Future.get()` guarantees the main thread sees everything the worker wrote. A failed file contributes nothing. The reading and parsing stay fully parallel. |
| D4 | try-with-resources | Closes on every path, including exceptions. 150,000 opened, 150,000 closed. |
| D2 | `submit` + `Future.get()` + one overall deadline + checked `SettlementException` + exit 1 + bounded wait for cancelled workers | A worker's exception reaches the main thread; a timeout fails the run instead of reporting partial totals |
| D5 | `IOException` propagates with the file name | A missing file stops the payout instead of shrinking it |
| D6 | Unknown type rejected with file and line; sealed `Trip` + exhaustive switch | Caught at run time *and* at compile time |

**Why not just `ConcurrentHashMap`?** It would fix the lost updates *only if* you also change
`getOrDefault` + `put` to `merge`; swapping the map class alone still loses updates. Even then, a
file failing halfway would leave half its trips in the shared totals. Confinement makes a file
all-or-nothing.

**Why not `synchronized`?** Correct, but every trip on every thread queues for one lock. That's
"correct by serialising everything", which the brief warns against. The timings show the
corrected job is as fast as the original (200 runs in 4–6 s).

## 5. The architecture, and adding deliveries

`domain` (sealed `Trip` + records) → `parsing` (`TripLogParser`) → `settlement`
(`SettlementPolicy` rules, `FileTally`, `SettlementJob`) → `reconciliation` → `report`.
`BatchTally` is the entry point. Its harness code is byte-identical to the starter, so the
before and after numbers come from the same tool.

**Adding deliveries, and what catches each mistake:**
1. Create `DeliveryTrip` as a record. If it isn't added to `permits`, it's a **compile error**.
2. Add it to `permits`. Until the rule is written, `SettlementPolicy` **won't compile**: "the
   switch expression does not cover all possible input values".
3. Write the rule there. The share percentage is a business decision; I haven't invented one.
4. Register the `DELIVERY` code in the parser. If that's forgotten, **a test fails**; and at run
   time the rows are rejected loudly, never dropped.
5. If the percentage is wrong (700 for 70), **reconciliation refuses the run**: "no trip pays
   the driver more than its fare".

**In the original, the same mistake compiled, ran, paid nothing for deliveries, and exited 0.
Now every step is caught by the compiler, a test, or the run itself.**

## 6. What the stress harness proves, and what it doesn't

- **Before:** 200 × 16 → 200 wrong, 44–48 runs with a crashed worker, 0 correct; readers
  30,000 / 0.
- **After:** 0 wrong, 0 crashed, 200 correct at every thread count, including 1,000 × 16;
  readers balanced.
- **What it does not prove:** that a race is impossible. Finite runs only show that no race
  appeared. **The correctness argument is the design: workers share nothing while they run.
  The runs back that argument up; they are not a proof.**
- **What it cannot see:** anything about bad data, because the harness only uses valid data.
  That is why there are injected-failure cases and unit tests. And the tests found a bug the
  harness couldn't: after a failure, `run()` returned with readers still open. The test failed
  5 of 5 attempts; after the fix it passed 5 of 5.

## 7. The improvement: the reconciliation summary

- **Problem:** finance spot-checks every payout by hand, and the brief says that doesn't scale.
- **What it does:** `run` writes `settlement-summary.txt` with control totals (trips, fares and
  driver pay by type, gross fares, retained by Odo, per-driver trips) and five checks. Each
  check compares two figures counted separately: lines read against trips settled, the type
  breakdown against the totals, every share between 0 and the fare, and per-driver earnings
  against driver pay accumulated trip by trip.
- **If a check fails,** the summary says ABORTED / DO NOT PAY, no report is printed, and the exit
  code is 1. If the run fails for any other reason, the summary still says ABORTED, so
  yesterday's SETTLED file can't be mistaken for today's. The file is written atomically.
- **Why it matters:** it catches the one delivery mistake the compiler can't, a wrong number. I
  showed a 700% typo being refused; it would have overpaid 18,376,361 pesewas in a day.
- **What I removed:** a "paid + retained = gross" check, because retained is computed from those
  two numbers, so it could never fail. **A check that can't fail is false comfort.**

## 8. Trade-offs to own

- **One bad line blocks the whole day's payout.** That was the product owner's choice: a delay is
  recoverable, wrong pay isn't. The alternative (settle and set aside) needs a process for the
  set-aside trips, which doesn't exist yet.
- **Reconciliation checks internal consistency, not the truth of the logs.** A wrong fare in the
  log passes. The control totals let finance compare against the booking system.
- **Paths, the timeout and the thread count are fixed in code,** as in the original.
- **The leak's "can't open files" symptom wasn't reproduced** on Windows; the leak itself was
  measured.

## 9. Likely questions, and answers

**"Walk me through exactly how a driver lost money in the original."**
Two workers process files that both contain trips for DRIVER_01. Both call `getOrDefault` and
read the same total. Each adds its own trip and calls `put`. The second `put` overwrites the
first, so one trip's earnings disappear. Nothing throws, so the report looks normal. Separately,
concurrent inserts corrupted the map's internals: in one saved run DRIVER_01's entry was lost
and restarted from zero.

**"How do you know the wrong totals weren't just caused by the crashes?"**
The probe skipped every run where a worker crashed. In 2,706 crash-free runs, 100% were still
wrong, and 286 had a corrupted `size()`. So the map was broken on its own.

**"`final` fields — aren't those thread-safe?"**
`final` stops the field from pointing at a different map. It does nothing for the map's
contents. The original's comment was a deliberate trap.

**"Why is your `FileTally` a plain `HashMap` with no locks?"**
Only one thread ever touches each `FileTally`. A worker builds one for its file and hands it
over through `Future.get()`, which guarantees the main thread sees all of it. Locks protect
shared state, and there is none.

**"Isn't merging on one thread a bottleneck?"**
It merges about 150 maps of roughly 12 entries each, which takes microseconds. The parallel part
is the reading and parsing, which is where the time goes. 200 runs take 4–6 s before and after.

**"What happens if a worker throws?"**
`Future.get()` throws `ExecutionException` on the main thread. I unwrap it, attach the file name,
and throw a checked `SettlementException`. The remaining tasks are cancelled; I wait (bounded)
for them to close their files; no report is printed; the summary says ABORTED; the exit code is 1.

**"Why checked exceptions?"**
The original's whole problem was failures getting lost. A checked exception can't be ignored by
accident; the compiler makes every caller decide.

**"Why a sealed interface instead of an enum or the strategy pattern?"**
Sealed plus a switch with no default means the compiler lists what I forgot. An enum would work
for a percentage, but deliveries may need their own fields. A strategy registry is "open for
extension", but it lets you forget to register, which is the silent failure we're preventing.

**"How did you check the report didn't change?"**
I compared it byte for byte (`cmp`) after every step against the first correct report, and a
unit test pins the exact format.

**"Why didn't you use `BigDecimal`?"**
Amounts are already whole pesewas, and `long` is exact. I kept the original per-trip rounding
because changing it changes pay. A test checks every fare from 0 to 100,000 against the original
formula. Overflow throws instead of wrapping.

**"Why `awaitTermination` after `shutdownNow`?"**
`shutdownNow` only interrupts; it doesn't wait. My test showed readers still open after a failed
run. The wait is bounded at 10 s, so a stuck read can't hang a run that has already failed.

**"What would you do next?"**
1. Get the delivery share from the business, then add it in the four places above.
2. Make the paths and thread count configurable.
3. Decide with finance whether bad records should be set aside instead of blocking the day.
4. Check repeated trip IDs, which today would be paid twice.

**"What did AI do, and what did you do?"**
Answer this honestly in your own words. A fair description of how this repository was built:
- You ran and read every stage, chose the policy decisions (concurrency approach, abort on bad
  data, negative fares, package names, where the summary goes), and approved every change.
- The commit history and the evidence files show the order things happened in.
- Be ready to explain any line. If there is one you can't, read it again before the review.
