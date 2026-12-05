# Design decisions

This document explains how the settlement job was corrected and restructured, which
alternatives were rejected, and how a new trip type (deliveries) can be added without
silently breaking the totals. The defects themselves are described in
[DIAGNOSIS.md](../DIAGNOSIS.md); D1–D7 below refer to it.

## 1. What the design had to achieve

1. **Correct under load.** Every run gives the exact answer at any thread count, without
   making the threads wait on each other.
2. **Same report.** The payout report keeps the same labels, order and numbers. On the sample
   data the output is byte-identical to the corrected baseline.
3. **No silent failures.** A run either settles every trip, or produces no payout figures and
   says why.
4. **Safe to extend.** Adding deliveries must not require changing the code that already
   settles standard and pool trips, and every mistake in adding them must be caught rather
   than left to memory.
5. **Measured the same way before and after.** Up to the reconciliation summary (`f5074b6`),
   the provided stress harness (`stress`, `generate`, `openLog`, `listData`) was byte-identical
   to the original starter apart from a `package` line, and the before/after comparison in
   [TESTING_AND_EVIDENCE.md](TESTING_AND_EVIDENCE.md) uses that code. When `BatchTally` was later
   split up (`e8d9017`), the harness moved into `harness/StressHarness` and
   `harness/SampleDataGenerator` with the same checks, the same output lines and the same
   generated data (a test regenerates the data and compares it with the committed `data/`).

## 2. Structure: one responsibility per class

| Package | Class | Its one job | Changes when… |
|---|---|---|---|
| `domain` | `Trip` | What a trip is; refuses invalid state | a field is added to every trip |
| | `TripType`, `TripShare` | The contract every trip type meets: its code and its settlement rule | the contract itself changes |
| | `TripTypeRegistry` | Code → trip type; refuses duplicate or invalid codes | never, for a new type |
| `triptypes` | `StandardTripType`, `PoolTripType` | One type's money rule each (80%; 70% plus pool fare and note) | the business changes that type's share |
| `parsing` | `TripLogParser` | Log text → `Trip`, or a precise rejection | the log format changes |
| `settlement` | `FileTally` | Running totals for one thread | new totals are needed |
| | `SettlementJob` | Parallel run, failure handling, merge | the concurrency strategy changes |
| | `SettlementResult`, `SettlementStats` | Immutable outcome | the outcome gains a field |
| `reconciliation` | `Reconciliation`, `SummaryWriter` | Check the books balance; write the summary for finance | finance needs a new check or figure |
| `report` | `ReportPrinter` | The payout report format | finance changes the report |
| `app` | `CommandLine` | Choose the command; hold the list of registered trip types | a command or a trip type is added |
| | `DailySettlement` | One day's flow: settle, reconcile, summary, report | the order of those steps changes |
| | `TripLogDirectory` | List and open the day's logs, counting readers | where or how logs are stored changes |
| `harness` | `StressHarness`, `SampleDataGenerator` | The provided measuring tools | the measurement changes |
| (root) | `BatchTally` | Entry point: wires real paths, streams and clock, exits with the status | never, in practice |

The test for splitting was whether something **changes for a different reason**
(the Single Responsibility Principle). It was not done to reach a particular number of
classes. For example, the report format is a contract with finance and the share
percentages are a business rule, so they live in different classes. A request to change
one cannot accidentally touch the other.

Where the other SOLID principles actually appear, and where they deliberately do not:

- **Open/closed: followed for trip types** (section 6). Each trip type is a class that
  implements `TripType`. Adding deliveries means adding a class and registering it; the parser,
  the settlement job, the tallies, reconciliation and the report do not change.
- **Dependency inversion: used where it pays.** `SettlementJob` receives a `LogOpener`
  (a one-method interface) instead of opening files itself; `DailySettlement` passes
  `TripLogDirectory::open`, so the harness's reader counters still work, and the tests pass a
  counting or a deliberately hanging opener. `StressHarness` receives a `Settler`, so its own
  checks can be tested with chosen results. `CommandLine` and `DailySettlement` receive their
  paths, output streams and `Clock`, so the tests run them against temporary folders with a
  fixed time and read exactly what they print.
- **No interfaces with only one implementation** just for the sake of it. `TripLogParser`,
  `Reconciliation` and `ReportPrinter` are concrete classes. `TripType` has two implementations
  today and exists because a third is coming.

## 3. Concurrency: no shared mutable state (D1, D3, D7)

**The problem.** All workers wrote into one `HashMap`, one `long` and one `ArrayList`, with
read-modify-write updates and no coordination. That caused lost updates, a corrupted map,
`ConcurrentModificationException` crashes and lost notes.

**The decision: thread confinement plus `Future`.** Each file is processed by one worker into
its own `FileTally`, which no other thread can see. The worker returns that tally from a
`Callable`. The calling thread takes each result with `Future.get()` and merges them in file
order into one more `FileTally`, which only the calling thread touches.

- **Nothing is shared while workers run**, so there is no race to prevent. `FileTally` has no
  locks and needs none.
- **The hand-over is safe.** `Future.get()` guarantees (a *happens-before* edge) that the
  caller sees everything the worker wrote before it returned.
- **The work is still parallel.** Reading and parsing, which is where the time goes, run on
  all threads. Only the merge is sequential: about 150 small maps with roughly 12 entries
  each. Timing confirms this: 200 runs on 16 threads took 4–6 s before and after the change.
- **A file counts completely or not at all.** A file that fails halfway contributes nothing,
  because its tally is never merged. For a payroll system this property decided the choice.
- **The merge is deterministic.** Files are merged in sorted order, so the pool notes come out
  in the same order on every run, which the original could not guarantee.

**Alternatives rejected:**

| Alternative | Why not |
|---|---|
| `ConcurrentHashMap.merge(driver, amount, Long::sum)` + `LongAdder` + a concurrent set | It would also fix the lost updates and the crashes. But a file that fails halfway would already have added half its trips to the shared totals, so the result would be partial unless it were somehow undone. There would also be three shared structures that every future change has to use correctly. A fourth field added later as a plain `long` would bring the race back. |
| Swap `HashMap` for `ConcurrentHashMap` and keep `getOrDefault` + `put` | **Still wrong.** Each call is thread-safe on its own, but the pair is not atomic. Two threads can read the same old value, and one write overwrites the other. The probe showed both kinds of damage: lost updates *and* structural corruption. Fixing only one of them is not enough. |
| `synchronized` around every update (or `Collections.synchronizedMap`) | Correct, but every trip on every thread queues for one lock. That serialises the hot loop, which is the "barely runs" outcome the brief warns against. |
| Parallel streams | They run on the shared common pool, which ignores the harness's thread-count argument. They also make it awkward to attach a file name to an exception and to enforce a deadline. |

## 4. Failure handling: fail the whole run, loudly (D2, D5, D6)

**Business decision** (agreed with the product owner and recorded in
[ASSUMPTIONS.md](ASSUMPTIONS.md)): **one bad record aborts the whole settlement.** Paying
nobody today is recoverable. Paying drivers wrong amounts damages trust in a way that is hard
to undo, and that is the founder's main fear. The alternative was to settle the good records
and set aside the bad ones for finance. That was rejected for now, because it needs a process
for paying the rejected trips later, which nobody has defined.

How it is enforced:

- **Every failure becomes a `SettlementException`.** That covers read errors, malformed
  records, unknown trip types, worker crashes, overflow and timeout. It is a *checked*
  exception, so every caller is forced by the compiler to deal with it.
- **Precise messages:** `data\trips_042_h17.log line 17: unknown trip type 'DELIVERY'`.
  Operations can fix the file without reading any code.
- **Results are published only on success.** `SettlementResult` is built only after every
  file has merged, so a half-finished result cannot exist and cannot be read.
- **One overall deadline (60 s, the original's limit).** It is applied across all
  `Future.get(remaining)` calls. The original's `awaitTermination` timeout was ignored and
  partial totals were reported. Here, a timeout aborts the run.
- **Cancelled workers are awaited.** After a failure, `shutdownNow()` interrupts the remaining
  workers, and then `run()` waits up to 10 s for them to stop. Without that wait, `run()` could
  return while a worker still held a file open. The tests found this (it failed 5 of 5
  attempts before the fix). The wait is bounded, so a read that is truly stuck cannot hang a
  run that has already failed. `ExecutorService.close()` was rejected because it waits with
  no limit.
- **Exit code 1 and no report.** `run` prints `SETTLEMENT ABORTED, no payout figures produced:
  <reason>` to stderr. A scheduler can see the failure, and nobody can pay from partial output.

**Validation rules** (in `TripLogParser`, backed by the record constructors): exactly 4
fields; driver and trip IDs not empty; the fare is a whole number of pesewas and not negative;
the type is a known code; blank lines are rejected. Type codes are case-sensitive and must not
have spaces around them, so `Standard` and ` POOL` are rejected rather than guessed at.

## 5. Resources and money

- **Readers (D4):** `try (BufferedReader r = opener.open(f))` closes the reader on every path,
  including exceptions. The harness counters show 150,000 opened and 150,000 closed over
  1,000 runs.
- **Money stays in `long` pesewas, rounded down per trip, exactly as the original did**
  (`fare * percent / 100`). A test checks this against the original formula for every fare
  from 0 to 100,000. `BigDecimal` was not used: the inputs are already whole pesewas, the
  arithmetic is exact in `long`, and changing the rounding would change what drivers are paid.
- **Overflow cannot wrap silently.** `Math.multiplyExact` and `Math.addExact` throw instead of
  wrapping to a negative number, and the run aborts. That is impossible with real fares, but
  it costs nothing to guarantee.

## 6. Trip types, and adding deliveries safely

**How trip types are represented.** A `Trip` is a record that holds its `TripType`. `TripType`
is an interface with two methods: `code()`, the text in the TYPE column of the logs, and
`settle(Trip)`, which returns a `TripShare` (what the driver earns, what counts towards pool
fares, and an optional pool note). `StandardTripType` and `PoolTripType` are its two
implementations, one class per type.

**How each type's rules are defined and selected.** Each type's rule lives in its own class:

```java
public record PoolTripType() implements TripType {
    public String code() { return "POOL"; }
    public TripShare settle(Trip trip) { ...70%, counts the fare towards pool fares, writes a note... }
}
```

The application settles exactly the types in one list, in `CommandLine`:

```java
public static final TripTypeRegistry TRIP_TYPES = TripTypeRegistry.of(new StandardTripType(), new PoolTripType());
```

`TripLogParser` looks each row's code up in that registry and builds the `Trip` with the type it
finds. `SettlementJob` then calls `trip.type().settle(trip)`. No code anywhere branches on the
kind of trip, so there is no `if`/`switch` to keep in step with the list of types.

**What happens with an unsupported type in the logs.** The registry has no entry for it, so the
parser rejects the row and the run aborts with the file and line:
`unknown trip type 'DELIVERY'`. It is never dropped or paid at a default rate.

**What happens when a developer adds deliveries.** They write one class and add it to the list:

```java
public record DeliveryTripType() implements TripType {
    public String code() { return "DELIVERY"; }
    public TripShare settle(Trip trip) { return TripShare.driverOnly(TripType.percentOf(trip.farePesewas(), ...)); }
}
```

That is a change to 2 files, one of them new. The parser, the settlement job, `FileTally`,
reconciliation, the report and the existing trip types are untouched; the summary lists the new
type under its code automatically. `evidence/after/step8-adding-a-trip-type.txt` shows this done
in a throwaway copy, with a day containing a DELIVERY row settling and passing all five checks.

Every way of getting it wrong is caught, and none depends on someone remembering:

| Mistake | What happens | Shown in |
|---|---|---|
| The class has no settlement rule | **Compile error:** "is not abstract and does not override abstract method settle(Trip)" | `step8-adding-a-trip-type.txt` (3) |
| The class is written but not added to the list | **The run aborts** on the first DELIVERY row with file and line, before anything is paid | `AddingATripTypeTest`, `step3`/`step6-failure-cases.txt` |
| Two types use the same code | **Refused at startup**: "trip type code 'DELIVERY' is registered twice"; nothing is settled | `step8-adding-a-trip-type.txt` (4), `TripTypeRegistryTest` |
| A code that cannot appear in a log (empty, a comma, whitespace) | **Refused at startup** | `TripTypeRegistryTest` |
| A wrong percentage (700 for 70) | **The run is refused:** the reconciliation check "no trip pays the driver more than its fare" fails | `evidence/after/step6-misset-share-check.txt`, `DailySettlementTest` |

Compare the original: an `if/else if` with no `else`, so a new type compiled, ran and earned
drivers nothing. That is the week of wrong totals the founder described.

**The trade-off against the earlier design.** Until `a0e54df`, `Trip` was a sealed interface
with an exhaustive `switch` in one `SettlementPolicy` class. The compiler then forced every new
type into that switch, but adding a type meant editing the sealed interface, the policy and the
parser. The registry design gives up that compile-time list in exchange for not modifying
existing classes. What the compiler no longer checks, the design checks instead: a type that is
not registered cannot be settled at all (its rows abort the run), and duplicate or invalid codes
stop the program before it reads a file. Forgetting to register is therefore loud, not silent.

**Not decided, and deliberately not invented** (recorded in [ASSUMPTIONS.md](ASSUMPTIONS.md)):
the delivery driver share, whether deliveries carry extra data such as distance or parcel size,
and whether the report needs a delivery line like the pool line. A trip type is a class, not an
`enum` constant with a percentage, so a delivery rule can be as complex as the business needs.
If deliveries need extra columns, `Trip` and the parser would have to change; that is a change
to the log format, which is a separate decision.

## 7. The improvement: a reconciliation summary

**The problem.** The finance team spot-checks totals by hand before every payout, and the brief
says this "does not scale".

**What it does.** `run` writes `settlement-summary.txt` next to the report:
- trips, fares and driver pay by type
- gross fares, paid to drivers, retained by Odo, pool fares
- trips and earnings per driver
- five checks, each comparing two figures that were **counted separately**:

1. every listed file was settled
2. every line read became exactly one settled trip (lines are counted before parsing)
3. trips, fares and driver pay by type add up to the overall totals
4. no trip pays the driver more than its fare, or less than zero
5. per-driver earnings add up to driver pay accumulated trip by trip (the kind of loss the
   original `HashMap` race caused)

If a check fails, the summary says **ABORTED / DO NOT PAY**, no report is printed, and the exit
code is 1. If the run fails before producing a result, the summary is still written as ABORTED
with the reason. Otherwise yesterday's SETTLED summary would be left looking valid. The file is
written to a temporary file and then moved into place, so nobody can open a half-written file.

**Why this improvement.** It replaces the manual step the brief names. Gross fares and trip
counts give finance figures to match against the booking system and the bank. And it catches
the one delivery mistake neither the compiler nor the registry can: a wrong number.

**Design choices and trade-offs:**
- **A separate file, not stdout.** The report must stay byte-identical.
- **Plain pesewas with no thousands separators, formatted with `Locale.ROOT`.** The figures
  match the report exactly and look the same on every machine.
- **A check that could never fail was removed.** "paid + retained = gross" holds by definition,
  because retained is computed as gross minus paid. Including it would only give false
  comfort.
- **What it does not prove.** It checks internal consistency, not agreement with an external
  system. A wrong fare in the log itself would be settled consistently and pass every check.
  Matching against the booking system is a manual step for finance, made possible by the
  control totals.
- **Cost:** a little extra counting per trip. The stress timings are unchanged.

## 8. Known limitations

- **One bad line blocks every payout for the day.** That is intended, but operations need
  a fast way to correct a file and re-run.
- **Paths and limits are fixed in code:** `data/` and `settlement-summary.txt` (in
  `BatchTally`), 60 s, 8 threads for `run`. They match the original program. The classes already
  receive the paths through their constructors, so making them configurable would only touch
  `BatchTally`, but it was not asked for.
- **`TripLogDirectory.open` uses `FileReader`, which uses the platform's default character
  set.** It is kept from the provided `openLog`. On Java 18 and later the default is UTF-8, and
  the logs are ASCII.
- **Trip types are registered in code.** Adding one needs a build and a release; a type cannot
  be switched on by configuration. For payroll rules that is deliberate.
- **Stress runs and tests show that no race appeared in the runs made; they are not a proof.**
  The argument for correctness is the design (no shared mutable state), and the evidence backs
  it up.

## 9. Quality gates

`mvn verify` fails the build unless every line, branch and bytecode instruction is covered
(JaCoCo) and every mutant PIT generates is killed (`mutationThreshold` 100). Coverage shows the
code ran; mutation testing shows the tests would notice if it were wrong. `BatchTally` is
excluded from both: it only wires real paths and streams and calls `System.exit`, which would
stop the test JVM. Everything it calls is tested through `CommandLine`. The numbers are in
[TESTING_AND_EVIDENCE.md §7](TESTING_AND_EVIDENCE.md#7-coverage-and-mutation-testing).
