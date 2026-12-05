package com.amalitech.odo.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.amalitech.odo.app.CommandLine;
import com.amalitech.odo.parsing.TripLogParser;
import com.amalitech.odo.reconciliation.ReconciliationReport.Check;
import com.amalitech.odo.settlement.SettlementJob;
import com.amalitech.odo.settlement.SettlementResult;
import com.amalitech.odo.settlement.SettlementStats;
import com.amalitech.odo.settlement.SettlementStats.TypeTotals;

class ReconciliationTest {

    /** One STANDARD trip of 1000 for D1, paying 800: every figure agrees. */
    private static SettlementResult consistent() {
        return result(Map.of("D1", 800L), stats(1, 1, 1, 1, 1000, 800,
                Map.of("STANDARD", new TypeTotals(1, 1000, 800)), Map.of("D1", 1L), 0, List.of()));
    }

    private static SettlementResult result(Map<String, Long> driverTotals, SettlementStats stats) {
        return new SettlementResult(driverTotals, 0, Set.of(), stats);
    }

    private static SettlementStats stats(int listed, int settled, long lines, long trips, long gross, long pay,
                                         Map<String, TypeTotals> byType, Map<String, Long> byDriver,
                                         long violations, List<String> examples) {
        return new SettlementStats(listed, settled, lines, trips, gross, pay, byType, byDriver, violations, examples);
    }

    /** Exactly one check fails, and it is the expected one: the checks are independent of each other. */
    private static void onlyThisCheckFails(SettlementResult r, String description) {
        ReconciliationReport report = Reconciliation.check(r);
        assertFalse(report.passed());
        List<String> failed = report.checks().stream().filter(c -> !c.passed()).map(Check::description).toList();
        assertEquals(List.of(description), failed);
    }

    @Test
    void aConsistentResultPassesEveryCheck() {
        ReconciliationReport report = Reconciliation.check(consistent());
        assertTrue(report.passed());
        assertEquals(5, report.checks().size());
        assertTrue(report.firstFailure().isEmpty());
    }

    @Test
    void anUnsettledFileFails() {
        SettlementStats s = stats(2, 1, 1, 1, 1000, 800,
                Map.of("STANDARD", new TypeTotals(1, 1000, 800)), Map.of("D1", 1L), 0, List.of());
        onlyThisCheckFails(result(Map.of("D1", 800L), s), "every listed file was settled");
    }

    @Test
    void aLineThatDidNotBecomeATripFails() {
        SettlementStats s = stats(1, 1, 2, 1, 1000, 800,
                Map.of("STANDARD", new TypeTotals(1, 1000, 800)), Map.of("D1", 1L), 0, List.of());
        onlyThisCheckFails(result(Map.of("D1", 800L), s), "every line read became exactly one settled trip");
    }

    @Test
    void aTypeBreakdownThatDoesNotAddUpFails() {
        SettlementStats s = stats(1, 1, 1, 1, 1000, 800,
                Map.of("STANDARD", new TypeTotals(1, 999, 800)), Map.of("D1", 1L), 0, List.of());
        onlyThisCheckFails(result(Map.of("D1", 800L), s), "trips, fares and driver pay by type add up to the totals");
    }

    @Test
    void aShareOutsideTheFareFailsAndShowsTheTrip() {
        SettlementStats s = stats(1, 1, 1, 1, 1000, 800,
                Map.of("STANDARD", new TypeTotals(1, 1000, 800)), Map.of("D1", 1L), 1,
                List.of("DELIVERY trip T9 for D1: fare 1000, driver share 8000"));
        onlyThisCheckFails(result(Map.of("D1", 800L), s), "no trip pays the driver more than its fare, or less than zero");
        assertTrue(Reconciliation.check(result(Map.of("D1", 800L), s)).firstFailure().orElseThrow()
                .detail().contains("DELIVERY trip T9 for D1: fare 1000, driver share 8000"));
    }

    /** The kind of loss the original HashMap race caused: per-driver totals short of what was paid out trip by trip. */
    @Test
    void perDriverTotalsThatDoNotMatchDriverPayFail() {
        SettlementResult r = result(Map.of("D1", 799L), consistent().stats());
        onlyThisCheckFails(r, "driver earnings add up to the total paid to drivers");
    }

    @Test
    void theRealSampleDataReconciles() throws Exception {
        List<Path> files;
        try (Stream<Path> s = Files.list(Path.of("data"))) {
            files = s.filter(p -> p.toString().endsWith(".log")).sorted().toList();
        }
        SettlementResult r = new SettlementJob(Files::newBufferedReader, new TripLogParser(CommandLine.TRIP_TYPES)).run(files, 16);
        ReconciliationReport report = Reconciliation.check(r);
        assertTrue(report.passed(), () -> report.checks().toString());
        assertEquals(150, r.stats().filesSettled());
        assertEquals(9000, r.stats().linesRead());
        assertEquals(8338, r.stats().byType().get("STANDARD").trips());
        assertEquals(662, r.stats().byType().get("POOL").trips());
    }

    private static final String BY_TYPE = "trips, fares and driver pay by type add up to the totals";
    private static final String PER_DRIVER = "driver earnings add up to the total paid to drivers";

    private static Check check(SettlementResult r, String description) {
        return Reconciliation.check(r).checks().stream().filter(c -> c.description().equals(description))
                .findFirst().orElseThrow();
    }

    @Test
    void everyCheckExplainsItsFigures() {
        List<String> details = Reconciliation.check(consistent()).checks().stream().map(Check::detail).toList();
        assertEquals(List.of(
                "1 of 1",
                "1 trips from 1 lines",
                "by type: 1 trips, 1000 fares, 800 driver pay; totals: 1 trips, 1000 fares, 800 driver pay",
                "0 trips out of range",
                "per-driver earnings 800, paid trip by trip 800; per-driver trips 1 of 1"), details);
    }

    @Test
    void aTypeBreakdownWithTheWrongTripCountFails() {
        SettlementStats s = stats(1, 1, 1, 1, 1000, 800,
                Map.of("STANDARD", new TypeTotals(2, 1000, 800)), Map.of("D1", 1L), 0, List.of());
        onlyThisCheckFails(result(Map.of("D1", 800L), s), BY_TYPE);
    }

    @Test
    void aTypeBreakdownWithTheWrongDriverPayFails() {
        SettlementStats s = stats(1, 1, 1, 1, 1000, 800,
                Map.of("STANDARD", new TypeTotals(1, 1000, 799)), Map.of("D1", 1L), 0, List.of());
        onlyThisCheckFails(result(Map.of("D1", 800L), s), BY_TYPE);
    }

    @Test
    void typeTotalsThatOverflowFailInsteadOfWrapping() {
        SettlementStats s = stats(1, 1, 2, 2, 0, 0,
                Map.of("STANDARD", new TypeTotals(1, Long.MAX_VALUE, 0), "POOL", new TypeTotals(1, Long.MAX_VALUE, 0)),
                Map.of("D1", 2L), 0, List.of());
        onlyThisCheckFails(result(Map.of("D1", 0L), s), BY_TYPE);
    }

    @Test
    void perDriverTripCountsThatDoNotMatchFail() {
        SettlementStats s = stats(1, 1, 1, 1, 1000, 800,
                Map.of("STANDARD", new TypeTotals(1, 1000, 800)), Map.of("D1", 2L), 0, List.of());
        onlyThisCheckFails(result(Map.of("D1", 800L), s), PER_DRIVER);
        assertEquals("per-driver earnings 800, paid trip by trip 800; per-driver trips 2 of 1",
                check(result(Map.of("D1", 800L), s), PER_DRIVER).detail());
    }

    @Test
    void perDriverEarningsThatOverflowFailInsteadOfWrapping() {
        SettlementResult r = result(Map.of("D1", Long.MAX_VALUE, "D2", 1L), consistent().stats());
        onlyThisCheckFails(r, PER_DRIVER);
        assertEquals("per-driver earnings overflow, paid trip by trip 800; per-driver trips 1 of 1",
                check(r, PER_DRIVER).detail());
    }
}
