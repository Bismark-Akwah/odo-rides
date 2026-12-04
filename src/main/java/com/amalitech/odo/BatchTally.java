package com.amalitech.odo;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import com.amalitech.odo.reconciliation.Reconciliation;
import com.amalitech.odo.reconciliation.ReconciliationReport;
import com.amalitech.odo.reconciliation.ReconciliationReport.Check;
import com.amalitech.odo.reconciliation.SummaryWriter;
import com.amalitech.odo.report.ReportPrinter;
import com.amalitech.odo.settlement.SettlementException;
import com.amalitech.odo.settlement.SettlementJob;
import com.amalitech.odo.settlement.SettlementResult;

// Odo Rides: daily driver settlement.
// Reads the day's trip logs, split across many files, and totals what each driver
// earned, in pesewas. Under com.amalitech.odo: the settlement rules live in
// settlement.SettlementPolicy, the parallel run in settlement.SettlementJob, the
// report in report.ReportPrinter, and the finance checks and summary in reconciliation.
// This class is the command-line entry point and keeps the provided stress harness and
// data generator unchanged, so results before and after the fixes are measured the same way.
public class BatchTally {

    static final int FILES = 150;
    static final int RECORDS_PER_FILE = 60;
    static final Path DATA = Paths.get("data");
    // Control totals and check results for finance, written by "run" next to where it runs.
    static final Path SUMMARY = Paths.get("settlement-summary.txt");

    // Results of the last tally(), read by the stress harness. Written only by the thread that
    // calls tally(), after the whole run has succeeded; worker threads never touch these.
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

    // Settle every log in DATA on the given number of threads. Either returns the complete
    // result or throws; never a partial one.
    SettlementResult settle(int threads) throws SettlementException, InterruptedException {
        List<Path> files;
        try {
            files = listData();
        } catch (IOException e) {
            throw new SettlementException("cannot list trip logs in " + DATA + ": " + e, e);
        }
        return new SettlementJob(BatchTally::openLog).run(files, threads);
    }

    // The stress harness's view of a run: fills the fields above and returns the grand total.
    long tally(int threads) throws SettlementException, InterruptedException {
        totals.clear(); poolFares = 0; warnings.clear();
        SettlementResult result = settle(threads);
        totals.putAll(result.driverTotals());
        poolFares = result.poolFares();
        warnings.addAll(result.poolNotes());
        return result.grandTotal();
    }

    // One settlement run: settle, reconcile, write the summary for finance, and only if every
    // check passed print the report. Any failure, of any kind, leaves an ABORTED summary, so an
    // earlier day's SETTLED summary can never be mistaken for today's.
    void runOnce() throws Exception {
        SettlementResult result;
        try {
            result = settle(8);
        } catch (Exception e) {
            String reason = e instanceof SettlementException ? e.getMessage() : e.toString();
            try {
                SummaryWriter.write(SUMMARY, SummaryWriter.formatAborted(DATA, reason, Instant.now()));
            } catch (IOException io) {
                System.err.println("could not write " + SUMMARY + ": " + io);
            }
            throw e;
        }
        ReconciliationReport checks = Reconciliation.check(result);
        try {
            SummaryWriter.write(SUMMARY, SummaryWriter.format(DATA, result, checks, Instant.now()));
        } catch (IOException e) {
            throw new SettlementException("could not write " + SUMMARY + " (" + e
                    + "); without the reconciliation summary the payout is not confirmed", e);
        }
        if (!checks.passed()) {
            Check failed = checks.firstFailure().orElseThrow();
            throw new SettlementException("reconciliation check failed: " + failed.description()
                    + " (" + failed.detail() + "); see " + SUMMARY, null);
        }
        ReportPrinter.print(result, System.out);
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
