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
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.amalitech.odo.domain.Trip;
import com.amalitech.odo.domain.TripShare;
import com.amalitech.odo.domain.TripType;
import com.amalitech.odo.domain.TripTypeRegistry;
import com.amalitech.odo.settlement.SettlementException;
import com.amalitech.odo.settlement.SettlementResult;
import com.amalitech.odo.triptypes.PoolTripType;

class DailySettlementTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-05T09:30:15.750Z"), ZoneOffset.UTC);
    private static final String NL = System.lineSeparator();

    @TempDir
    Path dir;

    private Path data;
    private Path summary;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void dayWithTwoLogs() throws Exception {
        data = Files.createDirectory(dir.resolve("data"));
        Files.writeString(data.resolve("trips_001.log"), "DRIVER_01,T1,STANDARD,1000\nDRIVER_02,T2,POOL,1000\n");
        Files.writeString(data.resolve("trips_002.log"), "DRIVER_01,T3,STANDARD,500\n");
        summary = dir.resolve("settlement-summary.txt");
    }

    private DailySettlement settlement(TripTypeRegistry types, Path summaryFile) {
        return new DailySettlement(new TripLogDirectory(data), types, summaryFile,
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8), CLOCK);
    }

    private DailySettlement settlement() {
        return settlement(CommandLine.TRIP_TYPES, summary);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void settleReturnsTheWholeDay() throws Exception {
        SettlementResult r = settlement().settle(3);
        assertEquals(Map.of("DRIVER_01", 800L + 400L, "DRIVER_02", 700L), r.driverTotals());
        assertEquals(2, r.stats().filesSettled());
    }

    @Test
    void aSettledRunPrintsTheReportAndWritesASettledSummary() throws Exception {
        settlement().run();

        assertEquals("Earnings per driver (pesewas):" + NL
                + "  DRIVER_01: 1200" + NL
                + "  DRIVER_02: 700" + NL
                + "Pool fares collected: 1000 (1 pool trips)" + NL
                + "Total paid to drivers: 1900" + NL, out());
        String text = Files.readString(summary);
        assertTrue(text.contains("Status:    SETTLED"), text);
        assertTrue(text.contains("Generated: 2026-12-05T09:30:15Z"), text);
        assertTrue(text.contains("Input:     " + data + " (2 files listed, 2 settled, 3 lines read)"), text);
        assertEquals("", err());
    }

    @Test
    void aBadRecordAbortsPrintsNothingAndReplacesAnEarlierSettledSummary() throws Exception {
        Files.writeString(summary, "Status:    SETTLED (yesterday)");
        Path bad = Files.writeString(data.resolve("trips_003.log"), "DRIVER_01,T4,DELIVERY,900\n");

        SettlementException e = assertThrows(SettlementException.class, () -> settlement().run());

        assertEquals(bad + " line 1: unknown trip type 'DELIVERY'", e.getMessage());
        assertEquals("", out());
        String text = Files.readString(summary);
        assertTrue(text.contains("Status:    ABORTED"), text);
        assertTrue(text.contains("Reason:    " + e.getMessage()), text);
        assertTrue(text.contains("Generated: 2026-12-05T09:30:15Z"), text);
    }

    @Test
    void aMissingDataFolderAbortsTheRun() throws Exception {
        Files.delete(data.resolve("trips_001.log"));
        Files.delete(data.resolve("trips_002.log"));
        Files.delete(data);

        SettlementException e = assertThrows(SettlementException.class, () -> settlement().run());

        assertTrue(e.getMessage().startsWith("cannot list trip logs in " + data + ": "), e.getMessage());
        assertTrue(Files.readString(summary).contains("Status:    ABORTED"));
    }

    /** A trip type whose rule waits until its worker is cancelled, so the run cannot finish on its own. */
    private record WaitsUntilCancelled() implements TripType {
        @Override public String code() {
            return "STANDARD";
        }

        @Override public TripShare settle(Trip trip) {
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return TripShare.driverOnly(0);
        }
    }

    @Test
    void aFailureThatIsNotASettlementExceptionIsRecordedAndPassedOn() throws Exception {
        TripTypeRegistry neverFinishes = TripTypeRegistry.of(new WaitsUntilCancelled(), new PoolTripType());
        Thread.currentThread().interrupt();                  // the caller is interrupted while it waits
        try {
            assertThrows(InterruptedException.class, () -> settlement(neverFinishes, summary).run());
        } finally {
            Thread.interrupted();                            // never leak the interrupt into the next test
        }
        assertTrue(Files.readString(summary).contains("Reason:    java.lang.InterruptedException"));
        assertEquals("", out());
    }

    @Test
    void ifTheAbortedSummaryCannotBeWrittenTheOriginalFailureStillReachesTheCaller() throws Exception {
        Files.writeString(data.resolve("trips_003.log"), "DRIVER_01,T4,DELIVERY,900\n");
        Path unwritable = dir.resolve("no-such-folder").resolve("settlement-summary.txt");

        SettlementException e = assertThrows(SettlementException.class,
                () -> settlement(CommandLine.TRIP_TYPES, unwritable).run());

        assertTrue(e.getMessage().endsWith("unknown trip type 'DELIVERY'"), e.getMessage());
        assertTrue(err().startsWith("could not write " + unwritable + ": "), err());
    }

    @Test
    void withoutASummaryThereIsNoReport() throws Exception {
        Path unwritable = dir.resolve("no-such-folder").resolve("settlement-summary.txt");

        SettlementException e = assertThrows(SettlementException.class,
                () -> settlement(CommandLine.TRIP_TYPES, unwritable).run());

        assertTrue(e.getMessage().startsWith("could not write " + unwritable + " ("), e.getMessage());
        assertTrue(e.getMessage().endsWith("); without the reconciliation summary the payout is not confirmed"),
                e.getMessage());
        assertEquals("", out());
    }

    /** A trip type whose rule pays the driver seven times the fare: the run must not pay from it. */
    private record OverpayingType() implements TripType {
        @Override public String code() {
            return "STANDARD";
        }

        @Override public TripShare settle(Trip trip) {
            return TripShare.driverOnly(TripType.percentOf(trip.farePesewas(), 700));
        }
    }

    @Test
    void aFailedReconciliationCheckAbortsWithoutAReport() throws Exception {
        TripTypeRegistry misconfigured = TripTypeRegistry.of(new OverpayingType(), new PoolTripType());

        SettlementException e = assertThrows(SettlementException.class,
                () -> settlement(misconfigured, summary).run());

        assertTrue(e.getMessage().startsWith(
                "reconciliation check failed: no trip pays the driver more than its fare, or less than zero (2 trips out of range"),
                e.getMessage());
        assertTrue(e.getMessage().endsWith("); see " + summary), e.getMessage());
        assertEquals("", out());
        String text = Files.readString(summary);
        assertTrue(text.contains("Status:    ABORTED (a reconciliation check failed)"), text);
        assertFalse(text.contains("SETTLED"), text);
    }

    @Test
    void theNormalRunUsesEightThreadsAsTheOriginalDid() {
        assertEquals(8, DailySettlement.RUN_THREADS);
    }
}
