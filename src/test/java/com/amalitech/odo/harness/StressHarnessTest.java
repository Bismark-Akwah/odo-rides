package com.amalitech.odo.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.amalitech.odo.app.TripLogDirectory;
import com.amalitech.odo.settlement.SettlementException;
import com.amalitech.odo.settlement.SettlementResult;
import com.amalitech.odo.settlement.SettlementStats;

/**
 * The harness's own logic: comparing each run with EXPECTED.txt, counting wrong runs and crashed
 * workers, and reporting readers. Settlement is replaced by a fake that returns chosen results.
 */
class StressHarnessTest {

    @TempDir
    Path dir;

    private TripLogDirectory logs;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    @BeforeEach
    void expectedAnswer() throws Exception {
        Files.writeString(dir.resolve("EXPECTED.txt"), "1900,1000,1\n");
        logs = new TripLogDirectory(dir);
    }

    /** A result with the given grand total (one driver), pool fares and number of pool notes. */
    private static SettlementResult result(long grand, long poolFares, int notes) {
        Set<String> noteSet = new java.util.HashSet<>();
        for (int i = 0; i < notes; i++) noteSet.add("note " + i);
        return new SettlementResult(Map.of("DRIVER_01", grand), poolFares, noteSet, SettlementStats.empty());
    }

    private static final SettlementResult RIGHT = result(1900, 1000, 1);

    private List<String> stress(int runs, int threads, StressHarness.Settler settler) throws Exception {
        new StressHarness(logs, settler, new PrintStream(out, true, StandardCharsets.UTF_8)).stress(runs, threads);
        return out.toString(StandardCharsets.UTF_8).lines().toList();
    }

    @Test
    void correctRunsAreCountedAsCorrect() throws Exception {
        AtomicInteger threadsSeen = new AtomicInteger();
        List<String> lines = stress(3, 7, t -> {
            threadsSeen.set(t);
            return RIGHT;
        });
        assertEquals(List.of(
                "--- 3 runs on 7 threads: 0 wrong, 0 with a crashed worker, 3 correct",
                "--- log readers opened: 0, closed: 0"), lines);
        assertEquals(7, threadsSeen.get());
    }

    @Test
    void aWrongGrandTotalIsAWrongRun() throws Exception {
        List<String> lines = stress(1, 2, t -> result(1899, 1000, 1));
        assertEquals("run 0: grand 1899 (expected 1900), pool fares 1000 (expected 1000), "
                + "pool settlement notes 1 (expected 1)", lines.get(0));
        assertEquals("--- 1 runs on 2 threads: 1 wrong, 0 with a crashed worker, 0 correct", lines.get(1));
    }

    @Test
    void wrongPoolFaresAreAWrongRun() throws Exception {
        List<String> lines = stress(1, 2, t -> result(1900, 999, 1));
        assertEquals("--- 1 runs on 2 threads: 1 wrong, 0 with a crashed worker, 0 correct", lines.get(1));
    }

    @Test
    void aWrongNumberOfPoolNotesIsAWrongRun() throws Exception {
        List<String> lines = stress(1, 2, t -> result(1900, 1000, 2));
        assertEquals("--- 1 runs on 2 threads: 1 wrong, 0 with a crashed worker, 0 correct", lines.get(1));
    }

    @Test
    void onlyWrongRunsAreSubtractedFromTheCorrectCount() throws Exception {
        AtomicInteger run = new AtomicInteger();
        List<String> lines = stress(4, 2, t -> run.getAndIncrement() % 2 == 0 ? RIGHT : result(0, 1000, 1));
        assertEquals(List.of("run 1", "run 3"), lines.subList(0, 2).stream().map(l -> l.substring(0, 5)).toList());
        assertEquals("--- 4 runs on 2 threads: 2 wrong, 0 with a crashed worker, 2 correct", lines.get(2));
    }

    @Test
    void atMostTenProblemRunsAreShown() throws Exception {
        List<String> lines = stress(12, 2, t -> result(0, 0, 0));
        assertEquals(12, lines.size(), "10 run lines, the summary line, then the readers line");
        assertEquals("run 9: ", lines.get(9).substring(0, 7));
        assertEquals("--- 12 runs on 2 threads: 12 wrong, 0 with a crashed worker, 0 correct", lines.get(10));
    }

    /** A run during which another thread dies with an uncaught exception, as the original workers did. */
    @Test
    void aRunDuringWhichAThreadCrashesIsCountedEvenIfItsResultIsRight() throws Exception {
        AtomicInteger run = new AtomicInteger();
        List<String> lines = stress(3, 2, t -> {
            if (run.getAndIncrement() == 1) {
                Thread crashing = new Thread(() -> {
                    throw new IllegalStateException("worker crash");
                });
                crashing.start();
                crashing.join();
            }
            return RIGHT;
        });
        assertEquals("run 1: grand 1900 (expected 1900), pool fares 1000 (expected 1000), "
                + "pool settlement notes 1 (expected 1), a worker thread crashed", lines.get(0));
        assertEquals("--- 3 runs on 2 threads: 0 wrong, 1 with a crashed worker, 3 correct", lines.get(1));
    }

    @Test
    void readersAreCountedFromZeroForEachStressRun() throws Exception {
        Path f = Files.writeString(dir.resolve("a.log"), "x\n");
        StressHarness.Settler opensOneFile = t -> {
            try {
                logs.open(f).close();
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
            return RIGHT;
        };
        stress(2, 1, opensOneFile);
        out.reset();
        List<String> lines = stress(3, 1, opensOneFile);
        assertEquals("--- log readers opened: 3, closed: 3", lines.get(1));
    }

    @Test
    void theJvmsCrashHandlerIsPutBackAfterwardsEvenIfARunFails() {
        Thread.UncaughtExceptionHandler before = (t, e) -> { };
        Thread.setDefaultUncaughtExceptionHandler(before);
        try {
            assertThrows(SettlementException.class, () -> stress(1, 1, t -> {
                throw new SettlementException("broken day", null);
            }));
            assertSame(before, Thread.getDefaultUncaughtExceptionHandler());
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(null);
        }
    }
}
