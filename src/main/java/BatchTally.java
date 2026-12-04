import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

// Odo Rides: daily driver settlement.
// Reads the day's trip logs, split across many files, and totals what each driver
// earned, in pesewas. On a standard ride the driver keeps 80% of the fare; on a pool
// ride, where the fare is split between riders, the driver keeps 70%. It works most
// days. Run "stress" to see the trouble the finance team keeps hitting.
public class BatchTally {

    static final int FILES = 150;
    static final int RECORDS_PER_FILE = 60;
    static final Path DATA = Paths.get("data");

    // Results of the last tally(). Written only by the thread that calls tally(), after every
    // worker has finished; workers never touch these (see FileTally).
    final Map<String, Long> totals = new HashMap<>();   // pesewas earned per driver
    long poolFares = 0;                                   // pool fares collected, for the pool report
    final List<String> warnings = new ArrayList<>();     // one settlement note per pool trip

    // Counts every log reader opened and closed. The stress mode reports them.
    static final AtomicInteger READERS_OPENED = new AtomicInteger();
    static final AtomicInteger READERS_CLOSED = new AtomicInteger();

    public static void main(String[] args) throws Exception {
        String cmd = args.length > 0 ? args[0] : "run";
        switch (cmd) {
            case "generate" -> generate();
            case "stress" -> stress(args.length > 1 ? Integer.parseInt(args[1]) : 200,
                                    args.length > 2 ? Integer.parseInt(args[2]) : 16);
            default -> {
                try {
                    new BatchTally().runOnce();
                } catch (SettlementException e) {
                    System.err.println("SETTLEMENT ABORTED, no payout figures produced: " + e.getMessage());
                    System.exit(1);
                }
            }
        }
    }

    // How long a whole tally may take before it is abandoned (the original's one-minute limit).
    static final long TALLY_TIMEOUT_SECONDS = 60;

    // A settlement run that could not be completed correctly. Checked, so no caller can ignore it:
    // the one thing this job must never do is report totals built from partial data.
    static final class SettlementException extends Exception {
        private static final long serialVersionUID = 1L;
        SettlementException(String message, Throwable cause) { super(message, cause); }
    }

    // One line of a trip log that is not a valid DRIVER,TRIP_ID,TYPE,FARE record.
    static final class MalformedRecordException extends Exception {
        private static final long serialVersionUID = 1L;
        MalformedRecordException(Path file, int lineNo, String reason) {
            super(file + " line " + lineNo + ": " + reason);
        }
    }

    // Everything one file contributes. Built by exactly one worker thread, then handed
    // back whole through its Future, so no two threads ever share it.
    static final class FileTally {
        final Map<String, Long> totals = new HashMap<>();
        long poolFares = 0;
        final Set<String> notes = new LinkedHashSet<>();
    }

    // Read one log file into its own FileTally. Touches no shared state. Any read error or
    // invalid record is thrown, never skipped: a file is counted completely or not at all.
    FileTally processFile(Path f) throws IOException, MalformedRecordException {
        FileTally t = new FileTally();
        try (BufferedReader r = openLog(f)) {
            String line;
            int lineNo = 0;
            while ((line = r.readLine()) != null) {
                lineNo++;
                if (line.isBlank()) throw new MalformedRecordException(f, lineNo, "blank line");
                String[] p = line.split(",", -1);   // -1 keeps trailing empty fields, so "a,b,c,d," is caught
                if (p.length != 4) {
                    throw new MalformedRecordException(f, lineNo,
                            "expected 4 fields DRIVER,TRIP_ID,TYPE,FARE but found " + p.length + ": '" + line + "'");
                }
                String key = p[0];
                String id = p[1];
                String type = p[2];
                if (key.isEmpty()) throw new MalformedRecordException(f, lineNo, "empty driver id");
                if (id.isEmpty()) throw new MalformedRecordException(f, lineNo, "empty trip id");
                long value;
                try {
                    value = Long.parseLong(p[3]);
                } catch (NumberFormatException e) {
                    throw new MalformedRecordException(f, lineNo, "fare is not a whole number of pesewas: '" + p[3] + "'");
                }
                if (value < 0) throw new MalformedRecordException(f, lineNo, "negative fare " + value);
                try {
                    if (type.equals("STANDARD")) {
                        t.totals.merge(key, Math.multiplyExact(value, 80) / 100, Math::addExact);
                    } else if (type.equals("POOL")) {
                        t.totals.merge(key, Math.multiplyExact(value, 70) / 100, Math::addExact);
                        t.poolFares = Math.addExact(t.poolFares, value);
                        t.notes.add("Pool trip " + id + " for " + key + ": fare " + value + ", driver share 70%");
                    } else {
                        throw new MalformedRecordException(f, lineNo, "unknown trip type '" + type + "'");
                    }
                } catch (ArithmeticException e) {
                    throw new MalformedRecordException(f, lineNo, "amount overflows: fare " + value);
                }
            }
        }
        return t;
    }

    // Tally every file in parallel, then merge on this thread. Either every file is counted and
    // the fields hold the complete result, or a SettlementException is thrown and they stay empty.
    long tally(int threads) throws SettlementException, InterruptedException {
        totals.clear(); poolFares = 0; warnings.clear();
        List<Path> files;
        try {
            files = listData();
        } catch (IOException e) {
            throw new SettlementException("cannot list trip logs in " + DATA + ": " + e, e);
        }
        Map<String, Long> mergedTotals = new HashMap<>();
        long mergedPoolFares = 0;
        Set<String> notes = new LinkedHashSet<>();          // de-duplicates, keeps first-seen order
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<FileTally>> futures = new ArrayList<>();
            for (Path f : files) futures.add(pool.submit(() -> processFile(f)));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TALLY_TIMEOUT_SECONDS);
            for (int i = 0; i < files.size(); i++) {         // merge in file order: deterministic
                Path f = files.get(i);
                FileTally t;
                try {
                    // waits for this file; re-throws its failure; one deadline across all files
                    t = futures.get(i).get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    String why = cause instanceof MalformedRecordException ? cause.getMessage()
                            : cause instanceof IOException ? "could not read " + f + ": " + cause.getMessage()
                            : f + ": " + cause;
                    throw new SettlementException(why, cause);
                } catch (TimeoutException e) {
                    throw new SettlementException("not finished within " + TALLY_TIMEOUT_SECONDS
                            + "s (still waiting on " + f + ")", e);
                }
                t.totals.forEach((driver, amount) -> mergedTotals.merge(driver, amount, Math::addExact));
                mergedPoolFares = Math.addExact(mergedPoolFares, t.poolFares);
                notes.addAll(t.notes);
            }
        } finally {
            pool.shutdownNow();     // all tasks done on success; on failure, cancel what's left
        }
        // Every file succeeded: only now publish the result.
        totals.putAll(mergedTotals);
        poolFares = mergedPoolFares;
        warnings.addAll(notes);
        long grand = 0;
        for (long v : totals.values()) grand = Math.addExact(grand, v);
        return grand;
    }

    void runOnce() throws Exception {
        long grand = tally(8);
        System.out.println("Earnings per driver (pesewas):");
        new TreeMap<>(totals).forEach((k, v) -> System.out.println("  " + k + ": " + v));
        System.out.println("Pool fares collected: " + poolFares + " (" + warnings.size() + " pool trips)");
        System.out.println("Total paid to drivers: " + grand);
    }

    static BufferedReader openLog(Path f) throws IOException {
        READERS_OPENED.incrementAndGet();
        return new BufferedReader(new FileReader(f.toFile())) {
            @Override public void close() throws IOException {
                READERS_CLOSED.incrementAndGet();
                super.close();
            }
        };
    }

    static List<Path> listData() throws IOException {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(DATA, "*.log")) {
            for (Path p : ds) out.add(p);
        }
        out.sort(Comparator.naturalOrder());
        return out;
    }

    // ---------------------------------------------------------------- generate
    static void generate() throws IOException {
        Files.createDirectories(DATA);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(DATA, "*.log")) {
            for (Path p : ds) Files.delete(p);
        }
        Random rnd = new Random(42);
        long expectedGrand = 0, expectedScalar = 0;
        Set<String> expectedWarnings = new HashSet<>();
        for (int i = 0; i < FILES; i++) {
            StringBuilder sb = new StringBuilder();
            int hour = i % 15 + 6;
            for (int j = 0; j < RECORDS_PER_FILE; j++) {
                String driver = String.format("DRIVER_%02d", rnd.nextInt(12) + 1);
                String trip = String.format("T%03d-%02d", i + 1, j + 1);
                long fare = 1500 + rnd.nextInt(6000);
                if (rnd.nextInt(14) == 0) {
                    sb.append(driver).append(',').append(trip).append(",POOL,").append(fare).append('\n');
                    expectedGrand += fare * 70 / 100;
                    expectedScalar += fare;
                    expectedWarnings.add("Pool trip " + trip + " for " + driver + ": fare " + fare + ", driver share 70%");
                } else {
                    sb.append(driver).append(',').append(trip).append(",STANDARD,").append(fare).append('\n');
                    expectedGrand += fare * 80 / 100;
                }
            }
            Files.writeString(DATA.resolve(String.format("trips_%03d_h%02d.log", i + 1, hour)), sb.toString());
        }
        Files.writeString(DATA.resolve("EXPECTED.txt"),
                expectedGrand + "," + expectedScalar + "," + expectedWarnings.size() + "\n");
        System.out.println("Generated " + FILES + " files. Expected: grand total " + expectedGrand
                + ", pool fares " + expectedScalar + ", " + expectedWarnings.size() + " pool settlement notes.");
    }

    // ---------------------------------------------------------------- stress
    static void stress(int runs, int threads) throws Exception {
        String[] e = Files.readString(DATA.resolve("EXPECTED.txt")).trim().split(",");
        long expGrand = Long.parseLong(e[0]), expScalar = Long.parseLong(e[1]);
        int expWarnings = Integer.parseInt(e[2]);
        AtomicInteger crashedWorkers = new AtomicInteger();
        Thread.setDefaultUncaughtExceptionHandler((t, ex) -> crashedWorkers.incrementAndGet());
        READERS_OPENED.set(0);
        READERS_CLOSED.set(0);
        int wrong = 0, crashedRuns = 0, shown = 0;
        for (int i = 0; i < runs; i++) {
            int before = crashedWorkers.get();
            BatchTally job = new BatchTally();
            long grand = job.tally(threads);
            boolean crashed = crashedWorkers.get() > before;
            boolean bad = grand != expGrand || job.poolFares != expScalar || job.warnings.size() != expWarnings;
            if (crashed) crashedRuns++;
            if (bad) wrong++;
            if ((crashed || bad) && shown++ < 10) {
                System.out.println("run " + i + ": grand " + grand + " (expected " + expGrand + "), pool fares "
                        + job.poolFares + " (expected " + expScalar + "), pool settlement notes " + job.warnings.size()
                        + " (expected " + expWarnings + ")" + (crashed ? ", a worker thread crashed" : ""));
            }
        }
        System.out.println("--- " + runs + " runs on " + threads + " threads: " + wrong + " wrong, "
                + crashedRuns + " with a crashed worker, " + (runs - wrong) + " correct");
        System.out.println("--- log readers opened: " + READERS_OPENED.get() + ", closed: " + READERS_CLOSED.get());
    }
}
