# Java concepts used in this project

A reference for the Java ideas behind the fixes, each explained against this code rather than
in the abstract. Part A covers what the corrected program actually uses. Part B covers what
was considered and **not** used, and why. That matters too, because reviewers often ask
"why didn't you just use X?".

Each concept follows the same shape: **what it is → where it is here → the problem it solves →
how it works → a small example → why this over the alternative → a common mistake → how to
say it in the review.**

---

## Part A: concepts used

### A1. Threads and the thread pool (`ExecutorService`)

**What it is.** A *thread* is an independent path of execution; several threads run at the same
time on different CPU cores. An `ExecutorService` is a pool of reusable threads you hand tasks
to, so you don't create and destroy a thread per task.

**Where.** `SettlementJob.run` creates `Executors.newFixedThreadPool(threads)` and submits one
task per log file. `run` uses 8 threads; the harness passes 1–64.

**The problem it solves.** Reading 150 files one after another wastes time; reading them in
parallel uses every core.

**How it works.** A fixed pool keeps N threads and a queue of tasks. Each idle thread takes the
next task from the queue. With 150 files and 16 threads, each thread processes about 9 files.

```java
ExecutorService pool = Executors.newFixedThreadPool(16);
Future<FileTally> f = pool.submit(() -> settleFile(path));   // runs on a pool thread
```

**Common mistake.** Thinking a thread pool makes code thread-safe. It only runs code in
parallel; whatever the tasks share is still unprotected. That was the original's bug: a
correct pool, with tasks writing into the same `HashMap`.

**In the review.** "The pool was fine. The bug was what the tasks shared."

### A2. Race conditions and read-modify-write

**What it is.** A *race condition* is when the result depends on the exact timing of threads.
The classic form is *read-modify-write*: read a value, compute a new one, write it back. If
another thread writes in between, one update is lost.

**Where (the original bug, D1 and D7).**
```java
totals.put(key, totals.getOrDefault(key, 0L) + value * 80 / 100);   // read, add, write
poolFares = poolFares + value;                                       // read, add, write
```

**How it goes wrong, step by step:**
```
Thread A reads DRIVER_01 = 1000        Thread B reads DRIVER_01 = 1000
Thread A writes 1000 + 300 = 1300      Thread B writes 1000 + 500 = 1500   ← A's 300 is lost
```

**Why it is intermittent.** It only happens when two threads touch the same driver within
nanoseconds of each other. Whether they do depends on how the operating system schedules
them, which is different on every run. With 12 drivers and 9,000 updates a collision happens
in essentially every multi-threaded run, but *how much* is lost varies. With one thread there
is no interleaving, so the 1-thread control run was always correct.

**Common mistake.** "Each line of code is simple, so it must be atomic." `x = x + v` is three
machine steps. Even reading or writing a `long` is not guaranteed to happen in one step on
every JVM (JLS §17.7).

**In the review.** "Every update was read, add, write. Two workers on the same driver both
read the old total, and one write overwrote the other. On one thread it never happens, which is
why the 1-thread stress run was the control."

### A3. Non-thread-safe collections and fail-fast iterators

**What it is.** `HashMap` and `ArrayList` are designed for one thread at a time. Their
internal bookkeeping, such as the size counter and the bucket array, is updated without any
coordination.

**Where (the original, D1 and D3).**
- The `HashMap` of totals did more than lose updates. Its internal state was corrupted: the
  probe saw `size()=33` for 12 entries, and a driver's whole entry could disappear and restart
  from zero (DRIVER_01 at 7,870).
- The `ArrayList` of notes was looped over in `addWarning` while other threads appended to it.

**Fail-fast iterators.** An `ArrayList` keeps a modification counter. Its iterator remembers
the counter's value when it starts, and throws `ConcurrentModificationException` (CME) if the
counter changes during the loop. That was the crash in every stack trace. Note that CME is a
best-effort *detector*, not a safety mechanism: the same race also silently lost notes without
throwing.

**Common mistake.** Thinking CME only happens with several threads. It also happens on one
thread if you remove from a list inside a for-each loop over it.

**In the review.** "HashMap isn't just at risk of lost updates; its structure breaks. My probe
filtered out every run that crashed, and the totals were still wrong in 100% of them, with the
map's size counter corrupted."

### A4. Thread confinement: the core of the fix

**What it is.** If an object is only ever used by one thread, it cannot have a race, so it needs
no locks at all. This is the simplest form of thread safety: don't share.

**Where.** `FileTally`. Each worker creates its own `FileTally` for its file, and the calling
thread creates one more to merge into. No `FileTally` is ever touched by two threads while it
is being changed. The class's Javadoc says "not thread-safe, on purpose".

**The problem it solves.** It removes D1, D3 and D7 at the root. With no shared mutable state,
no interleaving of threads can lose or corrupt anything.

```java
FileTally settleFile(Path f) {
    FileTally tally = new FileTally();       // created here, used only by this thread
    ...  tally.add(policy.settle(trip));      // plain HashMap, plain long: safe, nobody else sees it
    return tally;                             // handed over once, through the Future
}
```

**Why this over shared concurrent collections.** See Part B1. In short: nothing to get wrong,
no contention, and a file that fails halfway contributes nothing.

**Common mistake.** Leaking a confined object: for example, storing a worker's tally in a
shared field before the worker finishes. Here a tally only leaves the worker as its return
value.

**In the review.** "I didn't make the shared map safe. I removed the sharing. Each worker owns
its tally; the main thread merges them after."

### A5. `Callable` vs `Runnable`, `submit` vs `execute`

**What it is.** A `Runnable`'s `run()` returns nothing and cannot throw checked exceptions. A
`Callable<T>`'s `call()` returns a `T` and may throw any exception. `execute(Runnable)` gives
you nothing back; `submit(Callable)` gives you a `Future<T>`.

**Where.** The original used `pool.execute(() -> processFile(f))`: no result, and an exception
just killed the worker. Now: `pool.submit(() -> settleFile(f))`. The lambda returns a
`FileTally` and may throw `IOException`, so Java treats it as a `Callable<FileTally>`.

**The problem it solves.** The worker can hand back its result, and its failure.

**Common mistake.** Calling `submit` with a task and never calling `get()`. The exception is
then stored in the `Future` and never seen, which is even quieter than `execute`.

**In the review.** "execute is fire-and-forget. submit gives me a receipt, the Future, that
carries either the result or the exception."

### A6. `Future`, exception propagation and timeouts

**What it is.** A `Future<T>` is a placeholder for a result that will exist later.
- `get()` waits for the task, then returns its result or throws `ExecutionException`, which
  wraps whatever the task threw.
- `get(timeout, unit)` gives up with `TimeoutException`.

**Where.** `SettlementJob.run`:
```java
fileTally = futures.get(i).get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
} catch (ExecutionException e) {          // the worker threw: e.getCause() is the real exception
    throw new SettlementException(describe(f, e.getCause()), e.getCause());
} catch (TimeoutException e) {            // the whole run is past its deadline
    throw new SettlementException("not finished within ...", e);
```

**The problem it solves (D2).** In the original a worker's failure vanished and the totals were
reported anyway. Now every worker failure arrives on the main thread with the file name
attached, and the whole run fails. One deadline is shared across all files (rather than 60 s
per file), so the original one-minute limit still holds, but a timeout now fails the run
instead of reporting partial totals.

**Common mistake.** Reporting `ExecutionException`'s own message, which is just the cause's
class name and message. Unwrap with `getCause()`.

**In the review.** "Future.get either gives me the file's tally or re-throws its exception on my
thread. A failure can't disappear any more."

### A7. Happens-before: why the merge needs no `volatile` or locks

**What it is.** In Java, one thread's writes are not automatically visible to another thread.
Values may sit in a CPU cache or be reordered by the compiler. The Java Memory Model defines
*happens-before* relationships. If action A happens-before action B, then B is guaranteed to
see everything A wrote.

**Where.** A worker fills in its `FileTally`, and the main thread later reads it. The rule that
makes this safe: *everything a task does happens-before the return of `Future.get()` for that
task*. So the main thread sees the complete tally, with no `volatile` or `synchronized`.

**The problem it solves.** It is why thread confinement plus `Future` is enough, and nothing
more is needed.

**Common mistake.** Handing results between threads through a plain shared field or list with
no synchronising action. The reader may see stale or half-written data.

**In the review.** "The Future is not just a box for the result; get() is also the memory
barrier. Everything the worker wrote is visible after get() returns."

### A8. Shutting a pool down: `shutdown`, `shutdownNow`, `awaitTermination`, interruption

**What it is.**
- `shutdown()` stops accepting new tasks and lets the queued ones finish.
- `shutdownNow()` also removes the queued tasks and *interrupts* the running ones (a polite
  request to stop).
- `awaitTermination(t)` waits until all tasks are done, or the time runs out.

**Where.** The `finally` block in `SettlementJob.run`:
```java
} finally {
    pool.shutdownNow();     // on failure, cancel what's left (on success, all tasks are done)
    awaitWorkers(pool);     // bounded awaitTermination: never return while a worker holds a file
}
```

**The problem it solves.**
- **On success** every task has already finished, so this is instant.
- **On failure** it cancels the remaining work. Then it **waits** for the interrupted workers
  to close their files. Without the wait, `run()` returned while workers still held files
  open. The tests caught this on 5 of 5 attempts.
- **The wait is bounded (10 s)**, so a read that is truly stuck cannot hang a run that has
  already failed.

**Interruption etiquette.** When `awaitTermination` is itself interrupted, the code restores
the flag with `Thread.currentThread().interrupt()`, so whoever called it still knows. Swallowing
an interrupt is a classic bug.

**Common mistake.** Believing `shutdownNow()` stops threads immediately. It only *asks*. A
thread blocked in ordinary file I/O won't even notice until the read returns.

**In the review.** "shutdownNow is a request, not a stop. My test showed readers still open
after a failure, so I added a bounded awaitTermination."

### A9. try-with-resources and `AutoCloseable`

**What it is.** Any object implementing `AutoCloseable` can be declared in `try ( ... )`. Java
then calls `close()` when the block exits, by any route: normal completion, `return`, or an
exception.

**Where (D4).** `SettlementJob.settleFile`:
```java
try (BufferedReader r = opener.open(f)) {     // closed on every path
    ...
}
```
The original opened a reader per file and never closed it: 150 leaked file handles per run.

**How it works.** The compiler expands it into a `try/finally` that calls `close()`. If `close()`
also throws while another exception is already in flight, the close exception is attached as a
*suppressed* exception rather than hiding the original one.

**Why this over a manual `finally`.** It is shorter and handles the awkward cases correctly:
- `open` itself throwing (there is then nothing to close)
- `close` throwing on top of an earlier exception

**Common mistake.** Opening the resource *before* the `try` and only using it inside. Then a
failure between the open and the `try` leaks it.

**In the review.** "The harness showed 150,000 opened and 0 closed. With try-with-resources it's
150,000 and 150,000, including runs where a worker crashed, so it closes on the exception path
too."

### A10. Checked and unchecked exceptions, and custom exceptions

**What it is.**
- *Checked* exceptions (subclasses of `Exception` but not `RuntimeException`) must be caught or
  declared; the compiler enforces it.
- *Unchecked* ones (`RuntimeException`, such as `NumberFormatException` or
  `ArithmeticException`) need not be.

**Where.**
- `SettlementException` and `MalformedRecordException` are **checked**, on purpose. Every
  caller of `SettlementJob.run` is forced by the compiler to decide what a failed settlement
  means. In `BatchTally` that decision is: print the reason, write an ABORTED summary, exit 1.
- Unchecked exceptions from the libraries are caught at the point where context is known, and
  wrapped with that context. For example, `NumberFormatException` becomes "fare is not a whole
  number of pesewas: '45.50'" with the file and line. The original exception is kept as the
  *cause*.

**Why checked here.** The whole lesson of the original was that failures got lost. A checked
exception cannot be ignored by accident.

**Common mistake.** `catch (Exception e) { print(e); }` and carrying on. That is exactly the
original's `IOException` handling (D5).

**In the review.** "A failed settlement is a checked exception, so the compiler makes every
caller deal with it."

### A11. Sealed interfaces

**What it is.** A `sealed` interface lists every class allowed to implement it, in `permits`.
No other class can implement it, so the compiler knows the complete set.

**Where.** `public sealed interface Trip permits StandardTrip, PoolTrip`.

**The problem it solves (D6, and the delivery requirement).** Because the set is closed, a
`switch` over a `Trip` can be checked for completeness (A13). Add `DeliveryTrip` to `permits`,
and every switch that doesn't handle it stops compiling. The real compiler errors are in
`evidence/after/step4-delivery-compile-check.txt`.

**Why this over an `enum`.** An enum gives a closed set too. But every constant shares one
shape, and deliveries may need their own data (distance, parcel size). Records under a sealed
interface can each have their own fields.

**Common mistake.** Adding a `default` branch to the switch "to be safe". That turns the
compile-time check off: the new type would fall into `default` silently. That is the original
bug in a new form.

**In the review.** "Sealed means the compiler knows every trip kind, so it can tell me when I've
forgotten one."

### A12. Records, compact constructors and immutability

**What it is.** A `record` is a class whose purpose is to hold values. It is declared in one
line. Java generates the constructor, the accessor methods, `equals`, `hashCode` and
`toString`, and every field is `final`. A *compact constructor* lets you validate or normalise
the values.

**Where.**
- `StandardTrip`, `PoolTrip` and `TripSettlement` are records.
- `SettlementResult`, `SettlementStats` and `ReconciliationReport` are records too.
- Validation happens in the compact constructor:
```java
public record StandardTrip(String driverId, String tripId, long farePesewas) implements Trip {
    public StandardTrip { Trip.requireValid(driverId, tripId, farePesewas); }   // no invalid trip can exist
}
```

**Defensive copies.** A record's fields are `final`, but a final field holding a *mutable* map
can still have its contents changed. `SettlementResult`'s compact constructor therefore copies
its inputs into new, read-only collections. The test `resultIsSortedByDriverAndCannotBeChanged`
proves that changing the source map afterwards doesn't change the result, and that the result
can't be modified directly.

**Common mistake.** Thinking `final` means immutable. The original's comment made exactly this
mistake: "These are final, so they are safe to share... right?". `final` fixes the *reference*,
not the *contents*.

**In the review.** "A result, once built, can't change, not even through the map that was passed
in."

### A13. Pattern-matching `switch` and exhaustiveness

**What it is.** Since Java 21, a `switch` can match on type (`case PoolTrip t ->`) and bind a
variable. Used as an *expression* (one that returns a value) over a sealed type, it must cover
every permitted subtype, or it does not compile.

**Where.** `SettlementPolicy.settle`:
```java
return switch (trip) {
    case StandardTrip t -> TripSettlement.of(t, STANDARD,
            driverShare(t.farePesewas(), STANDARD_DRIVER_SHARE_PERCENT), 0, Optional.empty());
    case PoolTrip t -> TripSettlement.of(t, POOL,
            driverShare(t.farePesewas(), POOL_DRIVER_SHARE_PERCENT), t.farePesewas(), Optional.of(/* note */ ...));
};
```

**Why this over the original `if/else if`.** An `if` chain has no idea what the complete set is,
so a missing branch compiles and silently does nothing. The switch fails to compile instead.

**Common mistake.** Using it as a *statement* (no value returned) over a non-sealed type. Then
exhaustiveness isn't required, and the safety is lost.

**In the review.** "The settlement rules are one switch with no default. Add deliveries and this
line won't compile until someone writes the delivery rule."

### A14. Interfaces, functional interfaces, lambdas and method references

**What it is.** A *functional interface* has exactly one abstract method, so a lambda or a
method reference can implement it.

**Where.**
- `SettlementJob.LogOpener`: `BufferedReader open(Path)`.
  - `BatchTally` passes `BatchTally::openLog`, the harness's counting opener.
  - Tests pass a counting opener, or one that hangs on purpose to test the deadline.
  - This is *dependency inversion*: the job depends on "something that opens a file", not on a
    particular file API.
- `TripLogParser.TripFactory`: the table `Map.of("STANDARD", StandardTrip::new, "POOL", PoolTrip::new)`
  uses record constructors as factories.
- `Math::addExact`, `Long::sum` and `poolNotes::add` are method references passed to `merge`
  and `ifPresent`.

**Common mistake.** Introducing an interface for every class "for flexibility". Here interfaces
exist only where there are genuinely different implementations: real files, counting readers,
and the hanging test reader.

**In the review.** "The job takes a LogOpener, so the harness can count readers and the tests can
simulate a stuck file, without the job knowing."

### A15. The collections chosen, and `Map.merge`

| Collection | Where | Why this one |
|---|---|---|
| `HashMap` | inside `FileTally` | fastest map, safe because each tally is confined to one thread |
| `TreeMap` | inside `SettlementResult`, `SettlementStats` | sorted by key, so drivers print in order (the original sorted with a `TreeMap` at print time) |
| `LinkedHashSet` | pool notes | removes duplicates in O(1) and keeps the order notes were first seen. The original scanned the whole list for every note (O(n²)). |
| `Collections.unmodifiable…` | results | read-only views over private copies |

`map.merge(key, value, Math::addExact)` means: if the key is absent, store `value`; otherwise
store `addExact(old, value)`. It replaces the original's `getOrDefault` followed by `put`. In
this code it tidies things up rather than adding safety, because the maps are confined (A4).
On a shared `ConcurrentHashMap`, `merge` *would* also be atomic (B1).

### A16. Money in integer arithmetic, with exact overflow checks

**What it is.**
- Amounts are `long` pesewas, so they are whole numbers and exact. `double` cannot represent
  most decimal fractions exactly, so it is never used for money here.
- Integer division rounds toward zero, so `fare * 80 / 100` rounds the driver's share down.
- `Math.multiplyExact` and `Math.addExact` throw `ArithmeticException` instead of silently
  wrapping around to a negative number when a value doesn't fit.

**Where.** `SettlementPolicy.driverShare` and every running total in `FileTally`,
`SettlementResult` and `Reconciliation`.

**Why the rounding was kept.** It is part of the reporting contract. The test
`matchesTheOriginalIntegerFormulaForEveryFareUpTo100000` pins it.

**Common mistake.** Reaching for `BigDecimal` by reflex (Part B5), or computing
`fare * 0.8` in `double` and rounding afterwards.

**In the review.** "Pesewas in a long, rounded down per trip exactly as before, and it can't
overflow silently."

### A17. `Optional`

**Where.** `TripSettlement.poolNote` is `Optional<String>`: a pool trip has a note, other trips
don't. `FileTally` does `s.poolNote().ifPresent(poolNotes::add)`.

**Why.** It says "may be absent" in the type itself, instead of using a `null` that someone
forgets to check.

### A18. Atomic file replacement

**Where.** `SummaryWriter.write`. The summary is written to a temporary file in the same folder,
then `Files.move(tmp, target, REPLACE_EXISTING, ATOMIC_MOVE)` swaps it in, in one step. If the
file system can't do an atomic move, it falls back to a plain replace.

**The problem it solves.** Finance can never open a half-written summary. And because the old
file is replaced, never appended to, a stale SETTLED summary cannot survive a failed run.

### A19. Locale-independent formatting

**Where.** `SummaryWriter` formats with `String.format(Locale.ROOT, ...)`.

**Why.** Plain `String.format` uses the machine's locale. Some locales print digits or
separators differently, so the same run would produce different files on different machines.

### A20. SOLID, applied where it is real

- **Single responsibility:** each class has one reason to change. Parsing, money rules,
  concurrency, report format and reconciliation are separate classes. See
  [DESIGN_DECISIONS.md §2](DESIGN_DECISIONS.md#2-structure-one-responsibility-per-class).
- **Dependency inversion:** `SettlementJob` depends on the `LogOpener` abstraction (A14).
- **Open/closed: deliberately not used for trip types.** Adding a type *requires* editing
  `SettlementPolicy`, and the compiler insists on it. A plugin registry would be "open for
  extension", but it would let someone forget to register a rule, which is the silent failure
  the business fears most.

### A21. Testing with JUnit 5

**Where.** `src/test/java`, 59 tests, run by `mvn test`.
- `@Test` marks a test.
- `@ParameterizedTest` with `@CsvSource` runs one test over 12 invalid lines, each with its
  expected message.
- `@TempDir` gives each test a fresh folder for its log files.
- `assertThrows` checks that the right exception is thrown and lets you inspect its message.

**A test that walks the sealed hierarchy.** `Trip.class.getPermittedSubclasses()` returns the
classes listed in `permits`. The parser test checks that the parser can produce each of them.
That covers the one link the compiler cannot check.

---

## Part B: considered and not used

### B1. `ConcurrentHashMap`, `AtomicLong` / `LongAdder`, concurrent sets

They would fix D1, D3 and D7 if used correctly. They were not used because a file that fails
halfway would already have added part of its trips to the shared totals, and because three
shared structures must be used correctly forever. Two points the reviewer may probe:
- **`ConcurrentHashMap` with `getOrDefault` + `put` is still wrong.** Each call is safe, but the
  pair isn't atomic, so updates are still lost. The atomic forms are `merge`, `compute` and
  `computeIfAbsent`.
- **`LongAdder` beats `AtomicLong`** when many threads add to one counter. It keeps one counter
  per thread and adds them up when read. `AtomicLong` makes every thread fight over one memory
  location.

`AtomicInteger` *is* in the code, but only in the provided harness's reader counters, which
were already correct.

### B2. `synchronized` and locks

Correct, but locking every update makes every thread queue for one lock on every trip, which
serialises the hot loop. The brief explicitly warns against being "made correct by serializing
everything".

### B3. `volatile`

`volatile` makes a single read or write visible to other threads. It does **not** make
`x = x + v` atomic, so it would not have fixed the original. Visibility here comes from
`Future.get()` (A7).

### B4. Parallel streams

They run on the shared common pool and ignore the harness's thread count. They also make it
awkward to report which file failed and to enforce a deadline.

### B5. `BigDecimal`

It is for decimal amounts that need explicit rounding rules. The inputs are already whole
pesewas, and `long` arithmetic is exact. `BigDecimal` would add cost and give a chance to
change the rounding by accident.

### B6. An `enum` strategy for trip types

`enum TripType { STANDARD(80), POOL(70) }` is closed and compile-checked too. It was rejected
because all trip types would share one shape, and deliveries may need their own fields.

### B7. `ExecutorService.close()` (Java 19+)

It shuts the pool down and waits until it finishes, but with **no time limit**, so it would
defeat the deadline if a read hung. A bounded `awaitTermination` was used instead (A8).
