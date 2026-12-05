package com.amalitech.odo.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.amalitech.odo.app.CommandLine;
import com.amalitech.odo.parsing.TripLogParser;

class SettlementJobTest {

    private static final TripLogParser PARSER = new TripLogParser(CommandLine.TRIP_TYPES);

    @TempDir
    Path dir;

    // ------------------------------------------------------------------ helpers

    /** Opens real files and counts every reader opened and closed. */
    static final class CountingOpener implements SettlementJob.LogOpener {
        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();

        @Override
        public BufferedReader open(Path file) throws IOException {
            BufferedReader real = Files.newBufferedReader(file);
            opened.incrementAndGet();
            return new BufferedReader(real) {
                @Override
                public void close() throws IOException {
                    closed.incrementAndGet();
                    super.close();
                }
            };
        }
    }

    private Path write(String name, String... lines) throws IOException {
        return Files.writeString(dir.resolve(name), String.join("\n", lines) + "\n");
    }

    private static List<Path> logsIn(Path folder) throws IOException {
        try (Stream<Path> s = Files.list(folder)) {
            return s.filter(p -> p.toString().endsWith(".log")).sorted().toList();
        }
    }

    // ------------------------------------------------------------------ basic behaviour

    @Test
    void settlesSeveralFilesAndAddsTheSameDriverAcrossThem() throws Exception {
        write("a.log", "DRIVER_01,T1,STANDARD,1000", "DRIVER_02,T2,POOL,1000");
        write("b.log", "DRIVER_01,T3,POOL,2000", "DRIVER_02,T4,STANDARD,500");
        CountingOpener opener = new CountingOpener();

        SettlementResult r = new SettlementJob(opener, PARSER).run(logsIn(dir), 4);

        assertEquals(Map.of("DRIVER_01", 800L + 1400L, "DRIVER_02", 700L + 400L), r.driverTotals());
        assertEquals(3000, r.poolFares());
        assertEquals(2, r.poolNotes().size());
        assertEquals(3300, r.grandTotal());
        assertEquals(2, opener.opened.get());
        assertEquals(2, opener.closed.get());
    }

    @Test
    void noFilesGiveAnEmptyResult() throws Exception {
        SettlementResult r = new SettlementJob(new CountingOpener(), PARSER).run(List.of(), 4);
        assertEquals(0, r.grandTotal());
        assertEquals(0, r.poolFares());
        assertTrue(r.driverTotals().isEmpty());
        assertTrue(r.poolNotes().isEmpty());
    }

    @Test
    void anEmptyFileContributesNothing() throws Exception {
        write("a.log", "DRIVER_01,T1,STANDARD,1000");
        Files.writeString(dir.resolve("b.log"), "");
        SettlementResult r = new SettlementJob(new CountingOpener(), PARSER).run(logsIn(dir), 2);
        assertEquals(800, r.grandTotal());
    }

    // ------------------------------------------------------------------ failures are loud and complete

    @Test
    void oneBadRecordAbortsTheWholeRunAndNamesFileAndLine() throws Exception {
        for (int i = 0; i < 50; i++) write(String.format("f%02d.log", i), "DRIVER_01,T" + i + ",STANDARD,1000");
        Path bad = write("f25.log", "DRIVER_01,T1,STANDARD,1000", "DRIVER_01,T2,STANDARD,1000", "DRIVER_01,T3,DELIVERY,900");

        SettlementException e = assertThrows(SettlementException.class,
                () -> new SettlementJob(new CountingOpener(), PARSER).run(logsIn(dir), 8));
        assertEquals(bad + " line 3: unknown trip type 'DELIVERY'", e.getMessage());
    }

    @Test
    void anUnreadableFileAbortsTheRunInsteadOfBeingSkipped() throws Exception {
        write("a.log", "DRIVER_01,T1,STANDARD,1000");
        Path missing = dir.resolve("gone.log");             // listed but deleted before it is read
        List<Path> files = new ArrayList<>(logsIn(dir));
        files.add(missing);

        SettlementException e = assertThrows(SettlementException.class,
                () -> new SettlementJob(new CountingOpener(), PARSER).run(files, 2));
        assertTrue(e.getMessage().startsWith("could not read " + missing), e.getMessage());
    }

    @Test
    void everyReaderIsClosedAfterSuccess() throws Exception {
        for (int i = 0; i < 40; i++) write(String.format("f%02d.log", i), "DRIVER_01,T" + i + ",POOL,1000");
        CountingOpener opener = new CountingOpener();
        new SettlementJob(opener, PARSER).run(logsIn(dir), 8);
        assertEquals(40, opener.opened.get());
        assertEquals(40, opener.closed.get());
    }

    /**
     * After a failed run, run() must not return while workers still hold files open: every
     * reader that was opened has been closed by the time the exception reaches the caller.
     */
    @Test
    void everyReaderIsClosedAfterAFailureToo() throws Exception {
        write("a00.log", "DRIVER_01,T0,STANDARD,abc");       // fails immediately
        for (int i = 1; i < 200; i++) {
            List<String> lines = new ArrayList<>();
            for (int j = 0; j < 500; j++) lines.add("DRIVER_01,T" + i + "-" + j + ",STANDARD,1000");
            write(String.format("a%03d.log", i), lines.toArray(String[]::new));
        }
        for (int attempt = 0; attempt < 20; attempt++) {
            CountingOpener opener = new CountingOpener();
            assertThrows(SettlementException.class, () -> new SettlementJob(opener, PARSER).run(logsIn(dir), 16));
            assertEquals(opener.opened.get(), opener.closed.get(),
                    "attempt " + attempt + ": a reader was still open when run() returned");
        }
    }

    @Test
    void aRunThatExceedsTheDeadlineFailsInsteadOfReportingPartialTotals() throws Exception {
        write("a.log", "DRIVER_01,T1,STANDARD,1000");
        write("b.log", "DRIVER_01,T2,STANDARD,1000");
        CountDownLatch never = new CountDownLatch(1);
        SettlementJob.LogOpener hangsOnB = f -> {
            if (f.getFileName().toString().equals("b.log")) {
                try {
                    never.await();                           // simulates a stuck network read
                } catch (InterruptedException e) {
                    throw new InterruptedIOException("cancelled");
                }
            }
            return Files.newBufferedReader(f);
        };
        SettlementJob job = new SettlementJob(hangsOnB, PARSER,
                Duration.ofMillis(300));

        SettlementException e = assertThrows(SettlementException.class, () -> job.run(logsIn(dir), 2));
        assertTrue(e.getMessage().startsWith("not finished within"), e.getMessage());
        assertTrue(e.getMessage().contains("b.log"), e.getMessage());
    }

    // ------------------------------------------------------------------ concurrency

    /**
     * High contention on purpose: 300 files over only 3 drivers, so many workers handle the
     * same driver at the same moment. The expected totals are computed here, independently of
     * the code under test. The original program lost money on this kind of input every time.
     * A finite number of passes cannot prove the absence of races; it shows they did not appear.
     */
    @Test
    void resultIsExactAndIdenticalAtEveryThreadCountUnderContention() throws Exception {
        Random rnd = new Random(7);
        Map<String, Long> expectedTotals = new HashMap<>();
        long expectedPoolFares = 0;
        Set<String> expectedNotes = new HashSet<>();
        for (int i = 0; i < 300; i++) {
            List<String> lines = new ArrayList<>();
            for (int j = 0; j < 40; j++) {
                String driver = "DRIVER_0" + (rnd.nextInt(3) + 1);
                String trip = "T" + i + "-" + j;
                long fare = 1 + rnd.nextInt(9000);
                boolean pool = rnd.nextInt(5) == 0;
                lines.add(driver + "," + trip + "," + (pool ? "POOL" : "STANDARD") + "," + fare);
                expectedTotals.merge(driver, pool ? fare * 70 / 100 : fare * 80 / 100, Long::sum);
                if (pool) {
                    expectedPoolFares += fare;
                    expectedNotes.add(trip);
                }
            }
            write(String.format("t%03d.log", i), lines.toArray(String[]::new));
        }
        List<Path> files = logsIn(dir);

        for (int threads : new int[] {1, 2, 8, 32, 64}) {
            for (int run = 0; run < 10; run++) {
                CountingOpener opener = new CountingOpener();
                SettlementResult r = new SettlementJob(opener, PARSER).run(files, threads);
                String where = threads + " threads, run " + run;
                assertEquals(expectedTotals, r.driverTotals(), where);
                assertEquals(expectedPoolFares, r.poolFares(), where);
                assertEquals(expectedNotes.size(), r.poolNotes().size(), where);
                assertEquals(300, opener.closed.get(), where);
            }
        }
    }

    // ------------------------------------------------------------------ the real sample data

    /** The supplied data must settle to the supplied answer, exactly as the stress harness checks. */
    @Test
    void sampleDataMatchesExpectedTotals() throws Exception {
        String[] expected = Files.readString(Path.of("data", "EXPECTED.txt")).trim().split(",");
        SettlementResult r = new SettlementJob(new CountingOpener(), PARSER).run(logsIn(Path.of("data")), 16);
        assertEquals(Long.parseLong(expected[0]), r.grandTotal());
        assertEquals(Long.parseLong(expected[1]), r.poolFares());
        assertEquals(Integer.parseInt(expected[2]), r.poolNotes().size());
    }

    // ------------------------------------------------------------------ amounts that do not fit

    @Test
    void aFareTooLargeToSettleAbortsWithFileAndLine() throws Exception {
        long huge = Long.MAX_VALUE / 10;                     // * 80 does not fit in a long
        Path f = write("a.log", "DRIVER_01,T1,STANDARD,1000", "DRIVER_01,T2,STANDARD," + huge);

        SettlementException e = assertThrows(SettlementException.class,
                () -> new SettlementJob(new CountingOpener(), PARSER).run(List.of(f), 1));
        assertEquals(f + " line 2: amount overflows: fare " + huge, e.getMessage());
    }

    @Test
    void totalsThatOnlyOverflowWhenFilesAreMergedAbortTheRun() throws Exception {
        long fare = Long.MAX_VALUE / 100;                    // each file alone fits; two together do not
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 70; i++) lines.add("DRIVER_01,T" + i + ",STANDARD," + fare);
        Path a = write("a.log", lines.toArray(String[]::new));
        Path b = write("b.log", lines.toArray(String[]::new));

        SettlementException e = assertThrows(SettlementException.class,
                () -> new SettlementJob(new CountingOpener(), PARSER).run(List.of(a, b), 2));
        assertEquals("totals overflow while adding " + b, e.getMessage());
    }

    // ------------------------------------------------------------------ unexpected failures

    @Test
    void anUnexpectedWorkerFailureAbortsAndNamesTheFile() throws Exception {
        Path f = write("a.log", "DRIVER_01,T1,STANDARD,1000");
        SettlementJob.LogOpener broken = file -> {
            throw new IllegalStateException("opener bug");
        };

        SettlementException e = assertThrows(SettlementException.class,
                () -> new SettlementJob(broken, PARSER).run(List.of(f), 1));
        assertEquals(f + ": java.lang.IllegalStateException: opener bug", e.getMessage());
    }

    /**
     * If the caller is interrupted while it waits for cancelled workers to stop, it stops waiting,
     * still reports the failure, and keeps the interrupt for its own caller instead of losing it.
     */
    @Test
    void anInterruptWhileWaitingForWorkersIsKeptForTheCaller() throws Exception {
        Path f = write("a.log", "DRIVER_01,T1,STANDARD,1000");
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean cancelRequested = new AtomicBoolean();
        SettlementJob.LogOpener ignoresCancel = file -> {   // a worker that will not stop when asked
            while (true) {
                try {
                    release.await();
                    return Files.newBufferedReader(file);
                } catch (InterruptedException e) {
                    cancelRequested.set(true);
                }
            }
        };
        SettlementJob job = new SettlementJob(ignoresCancel, PARSER, Duration.ofMillis(100));
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicBoolean interruptKept = new AtomicBoolean();
        Thread caller = new Thread(() -> {
            try {
                job.run(List.of(f), 1);
            } catch (Throwable t) {
                thrown.set(t);
            }
            interruptKept.set(Thread.currentThread().isInterrupted());
        });

        long start = System.nanoTime();
        caller.start();
        while (!cancelRequested.get()) Thread.sleep(5);     // the run timed out and cancelled the worker
        caller.interrupt();                                  // now interrupt the caller while it waits
        caller.join(5_000);
        long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        release.countDown();

        assertTrue(thrown.get() instanceof SettlementException, String.valueOf(thrown.get()));
        assertTrue(thrown.get().getMessage().startsWith("not finished within 100 ms"), thrown.get().getMessage());
        assertTrue(interruptKept.get(), "the interrupt must be kept for the caller");
        assertTrue(tookMs < SettlementJob.WORKER_STOP_GRACE.toMillis(), "stopped waiting when interrupted: " + tookMs + " ms");
    }
}
