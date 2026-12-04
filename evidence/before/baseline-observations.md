# Baseline observations: original program, before any change

All runs were made against the **unmodified** starter (commit `6d9b3ef`), compiled with
`javac --release 21` and run on OpenJDK 25.0.5 on Windows 11. The raw output is in the files
next to this one; every block in them records its command, its timestamp and its exit code.

| File | Contents |
|---|---|
| `baseline-normal-run.txt` | `BatchTally run`: the ordinary report, 8 threads |
| `baseline-stress.txt` | the eight stress-harness runs in the table below |
| `hashmap-probe/` | a throwaway probe (`HashMapProbe.java`) and its output. It drives the unmodified `BatchTally` and inspects its `HashMap` after runs in which **no worker crashed** |

Expected answer (`data/EXPECTED.txt`): grand total **31,961,066** pesewas, pool fares **2,916,834**, **662** pool settlement notes.

## Stress harness

| Command | Runs × threads | Wrong | Runs with a crashed worker | Correct | Readers opened / closed |
|---|---|---|---|---|---|
| `stress` | 200 × 16 | 200 | 46 | **0** | 30,000 / 0 |
| `stress 200 1` | 200 × 1 | **0** | **0** | **200** | 30,000 / 0 |
| `stress 200 4` | 200 × 4 | 200 | 41 | 0 | 30,000 / 0 |
| `stress 200 32` | 200 × 32 | 200 | 40 | 0 | 30,000 / 0 |
| `stress 1000 16` | 1000 × 16 | 1000 | 196 | 0 | 150,000 / 0 |
| `stress` (repeat) | 200 × 16 | 200 | 44 | 0 | 30,000 / 0 |
| `stress` (repeat) | 200 × 16 | 200 | 48 | 0 | 30,000 / 0 |
| `stress` (repeat) | 200 × 16 | 200 | 47 | 0 | 30,000 / 0 |

Every process exited with code 0.

## Normal run (`BatchTally run`, 8 threads)

- About 43 `ConcurrentModificationException` stack traces were printed, all thrown from
  `BatchTally.addWarning` (line 63). Thread names go up to `pool-1-thread-43` although the pool
  has 8 threads: the executor quietly replaces each worker that dies.
- The report was still printed and the process **exited with code 0**:
  - grand total 26,432,492, which is **5,528,574 pesewas (17%) short**
  - pool fares 2,421,312 instead of 2,916,834
  - 501 pool trips instead of 662
- Three drivers are close to zero:

  | Driver | Reported | Correct (1-thread reference) |
  |---|---|---|
  | DRIVER_01 | 7,870 | 2,603,875 |
  | DRIVER_08 | 2,432 | 2,688,590 |
  | DRIVER_12 | 9,440 | 2,618,707 |

## HashMap probe (crash-free runs only)

| Runs × threads | Crash-free runs | Crash-free but wrong | `size()` ≠ real entry count | A driver below half their earnings |
|---|---|---|---|---|
| 500 × 16 | 446 | 446 | 70 | 0 |
| 500 × 4 | 440 | 440 | 137 | 0 |
| 3000 × 16 | 2706 | 2706 | 286 | 0 |

Example: `size()=33` while iterating the map yields exactly the 12 drivers.

An earlier exploratory run of the same probe, whose output was not saved, showed one
crash-free run with DRIVER_09 at 1,240,400 against 2,898,213. A driver losing most of their
earnings is therefore real but rare. The near-zero drivers in the normal run are the saved
instance of it.

## Observations

1. **Wrong totals come from threads sharing data, not from the arithmetic.** At 1 thread, 200
   out of 200 runs are correct. At 4, 16 and 32 threads, every run is wrong.
2. **Totals are wrong even when nothing crashes.** In every crash-free run, 100% of them,
   at least one driver's total was wrong. In the stress output, crash-free runs are typically
   100k–300k pesewas short, with pool notes short as well. Nothing signals this.
3. **The HashMap's own internal state gets corrupted.** Its `size()` counter drifts away from
   the real number of entries (in 286 of 2,706 crash-free runs at 16 threads). Rarely, a
   driver's entry is lost and their total starts again from zero.
4. **Pool fares are wrong less often than the driver totals.** They are frequently exact in
   crash-free runs and sometimes slightly low (for example 2,912,287). That fits lost updates
   on a value that receives only 662 updates per run, against 9,000 for the driver totals.
5. **Workers crash with `ConcurrentModificationException` in `addWarning`** in roughly 20–24%
   of runs, at about the same rate for 4, 16 and 32 threads. A crash abandons the rest of that
   file. Runs with a crash show the largest shortfalls (as low as 13,057,483, which is 59% short).
6. **Every wrong result was too low.** No observed run overpaid a driver.
7. **No log reader is ever closed:** 150 are leaked per run, at every thread count, including 1.
   On this Windows machine, 150,000 leaked readers in one process did **not** produce a
   "cannot open file" error. See DIAGNOSIS.md, D5: it is not reproduced here.
8. **The process always reports success (exit code 0)**, however many workers died.

## Classification

| Behaviour | Type |
|---|---|
| Driver totals, pool fares and note count wrong | **Load-dependent**: absent at 1 thread, present in every run at 4 or more threads. The size of the error varies from run to run. |
| Worker crashes | **Intermittent**: about 1 run in 5 at 4 or more threads, never at 1 thread |
| Reader leak | **Deterministic**: exactly 150 per run, whatever the thread count |
| Exit code 0 despite failures | **Deterministic** |
