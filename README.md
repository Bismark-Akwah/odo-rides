# Odo Rides: Daily Driver Settlement

Starter repository for the **Java Advanced** applied lab. Read the lab brief
alongside this repository; it explains the business, what you must deliver, and how
your work is assessed.

## What this is

This is the settlement job that reads the day's trip logs and totals what each driver earned, at different shares for standard and pool rides. It passes casual use, but under load it is unreliable: the totals are
sometimes wrong, now and then it crashes, and it leaks resources the longer it runs.
Your job is to work out why, fix it properly, and prove it is fixed, without changing
what it reports.

## Running it

Plain Java, no external dependencies. You need JDK 21. Sample data is already in `data/`.

```bash
# compile (either one)
mvn -q compile
javac --release 21 -d target/classes $(find src/main/java -name '*.java')

# run the job once and print the driver earnings; also writes settlement-summary.txt
# (control totals and reconciliation checks for finance; SETTLED or ABORTED)
java -cp target/classes com.amalitech.odo.BatchTally run

# reproduce the failures: runs the job many times and compares each result
# with the known correct answer (default 200 runs on 16 threads)
java -cp target/classes com.amalitech.odo.BatchTally stress
java -cp target/classes com.amalitech.odo.BatchTally stress 500 8     # runs, then threads

# regenerate the sample data (optional; rewrites data/ and the expected answer)
java -cp target/classes com.amalitech.odo.BatchTally generate

# or build a runnable jar (also runs the tests) and use it the same way
mvn -q package
java -jar target/odo-rides.jar stress
```

Run `stress` first, before changing anything. It is your evidence: note how many runs
come out wrong, how many had a worker thread crash, and the count of log readers opened
and closed. Run it again after each fix.

## What to hand in

See the lab brief: DIAGNOSIS.md, committed before your first code change and using the
stress results as evidence; a corrected version that is right under load, with before and
after stress results; a short design rationale; and one improvement. You will talk
through your work in a live review.
