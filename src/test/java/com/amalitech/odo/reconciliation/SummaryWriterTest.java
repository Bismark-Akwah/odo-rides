package com.amalitech.odo.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.amalitech.odo.settlement.SettlementResult;
import com.amalitech.odo.settlement.SettlementStats;
import com.amalitech.odo.settlement.SettlementStats.TypeTotals;

class SummaryWriterTest {

    private static final Instant WHEN = Instant.parse("2026-12-04T18:00:00.123Z");
    private static final Path INPUT = Path.of("data");

    @TempDir
    Path dir;

    private static SettlementResult sample() {
        SettlementStats s = new SettlementStats(2, 2, 3, 3, 3500, 2600,
                Map.of("STANDARD", new TypeTotals(2, 1500, 1200), "POOL", new TypeTotals(1, 2000, 1400)),
                Map.of("DRIVER_01", 2L, "DRIVER_02", 1L), 0, List.of());
        return new SettlementResult(Map.of("DRIVER_01", 2200L, "DRIVER_02", 400L), 2000, Set.of("n"), s);
    }

    @Test
    void aPassingRunIsMarkedSettledWithControlTotalsAndChecks() {
        SettlementResult r = sample();
        String text = SummaryWriter.format(INPUT, r, Reconciliation.check(r), WHEN);
        List<String> lines = text.lines().toList();

        assertEquals("Odo Rides settlement summary", lines.get(0));
        assertEquals("Status:    SETTLED", lines.get(1));
        assertEquals("Generated: 2026-12-04T18:00:00Z", lines.get(2));
        assertEquals("Input:     data (2 files listed, 2 settled, 3 lines read)", lines.get(3));
        assertTrue(lines.contains("  POOL                        1                 2000                   1400"), text);
        assertTrue(lines.contains("  STANDARD                    2                 1500                   1200"), text);
        assertTrue(lines.contains("  TOTAL                       3                 3500                   2600"), text);
        assertTrue(lines.contains("  Retained by Odo                             900"), text);
        assertTrue(lines.contains("  DRIVER_01                   2                 2200"), text);
        assertEquals(5, lines.stream().filter(l -> l.startsWith("  [OK]")).count(), text);
        assertFalse(text.contains("DO NOT PAY"));
    }

    @Test
    void aFailedCheckIsMarkedAbortedAndSaysDoNotPay() {
        SettlementResult good = sample();
        SettlementResult bad = new SettlementResult(Map.of("DRIVER_01", 2199L, "DRIVER_02", 400L),
                good.poolFares(), good.poolNotes(), good.stats());
        String text = SummaryWriter.format(INPUT, bad, Reconciliation.check(bad), WHEN);

        assertTrue(text.contains("Status:    ABORTED (a reconciliation check failed)"), text);
        assertTrue(text.contains("DO NOT PAY FROM THIS RUN."), text);
        assertTrue(text.contains("[FAIL] driver earnings add up to the total paid to drivers"), text);
    }

    @Test
    void aRunThatFailedBeforeAnyResultIsMarkedAbortedWithTheReason() {
        String text = SummaryWriter.formatAborted(INPUT, "data\\trips_042_h17.log line 17: unknown trip type 'DELIVERY'", WHEN);
        assertTrue(text.contains("Status:    ABORTED"), text);
        assertTrue(text.contains("Reason:    data\\trips_042_h17.log line 17: unknown trip type 'DELIVERY'"), text);
        assertTrue(text.contains("Do not pay from any earlier summary or report."), text);
    }

    @Test
    void writeReplacesAnEarlierSummaryAndLeavesNoTemporaryFile() throws Exception {
        Path target = dir.resolve("settlement-summary.txt");
        Files.writeString(target, "yesterday: SETTLED");

        SummaryWriter.write(target, "today: ABORTED");

        assertEquals("today: ABORTED", Files.readString(target));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(List.of(target), files.toList());
        }
    }

    @Test
    void fallsBackToAnOrdinaryMoveWhereAtomicMovesAreNotSupported() throws Exception {
        Path target = dir.resolve("settlement-summary.txt");
        Files.writeString(target, "yesterday: SETTLED");
        List<List<CopyOption>> moves = new ArrayList<>();

        SummaryWriter.write(target, "today: SETTLED", (from, to, options) -> {
            moves.add(List.of(options));
            if (moves.get(moves.size() - 1).contains(StandardCopyOption.ATOMIC_MOVE)) {
                throw new AtomicMoveNotSupportedException(from.toString(), to.toString(), "not on this file system");
            }
            Files.move(from, to, options);
        });

        assertEquals(List.of(
                List.of(StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE),
                List.<CopyOption>of(StandardCopyOption.REPLACE_EXISTING)), moves);
        assertEquals("today: SETTLED", Files.readString(target));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(List.of(target), files.toList());
        }
    }

    @Test
    void aFailedMoveLeavesTheEarlierFileAndNoTemporaryFileAndIsReported() throws Exception {
        Path target = dir.resolve("settlement-summary.txt");
        Files.writeString(target, "yesterday: SETTLED");

        IOException e = assertThrows(IOException.class, () -> SummaryWriter.write(target, "today: SETTLED",
                (from, to, options) -> { throw new IOException("disk full"); }));

        assertEquals("disk full", e.getMessage());
        assertEquals("yesterday: SETTLED", Files.readString(target));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(List.of(target), files.toList());
        }
    }
}
