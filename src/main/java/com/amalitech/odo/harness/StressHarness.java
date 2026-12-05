package com.amalitech.odo.harness;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import com.amalitech.odo.app.TripLogDirectory;
import com.amalitech.odo.settlement.SettlementException;
import com.amalitech.odo.settlement.SettlementResult;

/**
 * The stress harness provided with the starter: settles the same day many times and compares
 * every result with {@code EXPECTED.txt}. The checks and the output lines are the starter's,
 * unchanged, so results before and after the fixes are measured the same way. It now reads each
 * result from a {@link Settler} (in production, {@code DailySettlement::settle}) instead of from
 * fields of the old single class.
 */
public final class StressHarness {

    /** Settles the day once on the given number of threads. */
    @FunctionalInterface
    public interface Settler {
        SettlementResult settle(int threads) throws SettlementException, InterruptedException;
    }

    private final TripLogDirectory logs;
    private final Settler settler;
    private final PrintStream out;

    public StressHarness(TripLogDirectory logs, Settler settler, PrintStream out) {
        this.logs = Objects.requireNonNull(logs, "logs");
        this.settler = Objects.requireNonNull(settler, "settler");
        this.out = Objects.requireNonNull(out, "out");
    }

    public void stress(int runs, int threads) throws IOException, SettlementException, InterruptedException {
        String[] e = Files.readString(logs.path().resolve("EXPECTED.txt")).trim().split(",");
        long expGrand = Long.parseLong(e[0]), expScalar = Long.parseLong(e[1]);
        int expWarnings = Integer.parseInt(e[2]);
        AtomicInteger crashedWorkers = new AtomicInteger();
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, ex) -> crashedWorkers.incrementAndGet());
        try {
            logs.resetReaderCounts();
            int wrong = 0, crashedRuns = 0, shown = 0;
            for (int i = 0; i < runs; i++) {
                int before = crashedWorkers.get();
                SettlementResult result = settler.settle(threads);
                long grand = result.grandTotal();
                long poolFares = result.poolFares();
                int warnings = result.poolNotes().size();
                boolean crashed = crashedWorkers.get() > before;
                boolean bad = grand != expGrand || poolFares != expScalar || warnings != expWarnings;
                if (crashed) crashedRuns++;
                if (bad) wrong++;
                if ((crashed || bad) && shown++ < 10) {
                    out.println("run " + i + ": grand " + grand + " (expected " + expGrand + "), pool fares "
                            + poolFares + " (expected " + expScalar + "), pool settlement notes " + warnings
                            + " (expected " + expWarnings + ")" + (crashed ? ", a worker thread crashed" : ""));
                }
            }
            out.println("--- " + runs + " runs on " + threads + " threads: " + wrong + " wrong, "
                    + crashedRuns + " with a crashed worker, " + (runs - wrong) + " correct");
            out.println("--- log readers opened: " + logs.readersOpened() + ", closed: " + logs.readersClosed());
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous);   // leave the JVM as we found it
        }
    }
}
