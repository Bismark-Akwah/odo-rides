package com.amalitech.odo.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CommandLineTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-05T09:30:00Z"), ZoneOffset.UTC);
    private static final String NL = System.lineSeparator();

    @TempDir
    Path dir;

    private Path data;
    private Path summary;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    /** A small day: 1200 to DRIVER_01, 700 to DRIVER_02, 1000 of pool fares from 1 pool trip. */
    @BeforeEach
    void smallDay() throws Exception {
        data = Files.createDirectory(dir.resolve("data"));
        Files.writeString(data.resolve("trips_001.log"), "DRIVER_01,T1,STANDARD,1000\nDRIVER_02,T2,POOL,1000\n");
        Files.writeString(data.resolve("trips_002.log"), "DRIVER_01,T3,STANDARD,500\n");
        Files.writeString(data.resolve("EXPECTED.txt"), "1900,1000,1\n");
        summary = dir.resolve("settlement-summary.txt");
    }

    private int run(String... args) throws Exception {
        return new CommandLine(data, summary, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), CLOCK).run(args);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private static final String REPORT = "Earnings per driver (pesewas):" + NL
            + "  DRIVER_01: 1200" + NL
            + "  DRIVER_02: 700" + NL
            + "Pool fares collected: 1000 (1 pool trips)" + NL
            + "Total paid to drivers: 1900" + NL;

    @Test
    void withNoArgumentsItSettlesTheDayAndReturnsZero() throws Exception {
        assertEquals(0, run());
        assertEquals(REPORT, out());
        assertEquals("", err());
        assertTrue(Files.readString(summary).contains("Status:    SETTLED"));
    }

    @Test
    void runSettlesTheDay() throws Exception {
        assertEquals(0, run("run"));
        assertEquals(REPORT, out());
    }

    /** Kept from the original program: any command it does not know also means run. */
    @Test
    void anUnknownCommandAlsoSettlesTheDay() throws Exception {
        assertEquals(0, run("settle"));
        assertEquals(REPORT, out());
    }

    @Test
    void anAbortedSettlementReturnsOneAndSaysWhyOnStandardError() throws Exception {
        Path bad = Files.writeString(data.resolve("trips_003.log"), "DRIVER_01,T4,DELIVERY,900\n");

        assertEquals(CommandLine.ABORTED, run("run"));
        assertEquals(1, CommandLine.ABORTED);

        assertEquals("", out());
        assertEquals("SETTLEMENT ABORTED, no payout figures produced: " + bad
                + " line 1: unknown trip type 'DELIVERY'" + NL, err());
    }

    @Test
    void stressDefaultsTo200RunsOn16Threads() throws Exception {
        assertEquals(0, run("stress"));
        assertEquals(List.of(
                "--- 200 runs on 16 threads: 0 wrong, 0 with a crashed worker, 200 correct",
                "--- log readers opened: 400, closed: 400"), out().lines().toList());
    }

    @Test
    void stressTakesTheNumberOfRunsThenThreads() throws Exception {
        assertEquals(0, run("stress", "3", "2"));
        assertEquals(List.of(
                "--- 3 runs on 2 threads: 0 wrong, 0 with a crashed worker, 3 correct",
                "--- log readers opened: 6, closed: 6"), out().lines().toList());
    }

    @Test
    void stressWithOnlyTheNumberOfRunsUses16Threads() throws Exception {
        assertEquals(0, run("stress", "3"));
        assertTrue(out().startsWith("--- 3 runs on 16 threads: 0 wrong"), out());
    }

    @Test
    void anInvalidNumberIsNotTreatedAsAnAbortedSettlement() {
        assertThrows(NumberFormatException.class, () -> run("stress", "many"));
    }

    @Test
    void generateWritesTheSampleDataAndReturnsZero() throws Exception {
        Path fresh = dir.resolve("fresh");
        int status = new CommandLine(fresh, summary, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), CLOCK).run(new String[] {"generate"});

        assertEquals(0, status);
        assertTrue(Files.exists(fresh.resolve("EXPECTED.txt")));
        assertTrue(out().startsWith("Generated 150 files."), out());
        assertFalse(Files.exists(summary), "generate does not settle anything");
    }

    @Test
    void odoSettlesStandardAndPoolTrips() {
        assertEquals(List.of("STANDARD", "POOL"), List.copyOf(CommandLine.TRIP_TYPES.codes()));
    }
}
