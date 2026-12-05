package com.amalitech.odo.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.amalitech.odo.domain.Trip;
import com.amalitech.odo.domain.TripType;
import com.amalitech.odo.triptypes.PoolTripType;
import com.amalitech.odo.triptypes.StandardTripType;

class FileTallyTest {

    private static final TripType STANDARD = new StandardTripType();
    private static final TripType POOL = new PoolTripType();

    /** Settles one trip the way the settlement job does: by the trip type's own rule. */
    private static TripSettlement settle(TripType type, String driverId, String tripId, long fare) {
        Trip trip = new Trip(driverId, tripId, type, fare);
        return TripSettlement.of(trip, type.settle(trip));
    }

    @Test
    void multipleTripsForTheSameDriverAddUp() {
        FileTally t = new FileTally();
        t.add(settle(STANDARD, "DRIVER_01", "T1", 1000));   // 800
        t.add(settle(STANDARD, "DRIVER_01", "T2", 2000));   // 1600
        t.add(settle(POOL, "DRIVER_01", "T3", 1000));       // 700
        t.add(settle(STANDARD, "DRIVER_02", "T4", 500));    // 400
        SettlementResult r = t.toResult(0);
        assertEquals(Map.of("DRIVER_01", 3100L, "DRIVER_02", 400L), r.driverTotals());
        assertEquals(1000, r.poolFares());
        assertEquals(3500, r.grandTotal());
    }

    /**
     * Same rule as the original program: the pool fare is counted every time, but an identical
     * settlement note is only listed once.
     */
    @Test
    void duplicateNotesAreListedOnceWhilePoolFaresStillCountEveryTrip() {
        FileTally t = new FileTally();
        TripSettlement same = settle(POOL, "DRIVER_01", "T1", 1000);
        t.add(same);
        t.add(same);
        SettlementResult r = t.toResult(0);
        assertEquals(1, r.poolNotes().size());
        assertEquals(2000, r.poolFares());
        assertEquals(1400, r.driverTotals().get("DRIVER_01"));
    }

    @Test
    void mergingTalliesAddsEverythingAndDeduplicatesNotesAcrossFiles() {
        FileTally a = new FileTally();
        a.add(settle(POOL, "DRIVER_01", "T1", 1000));
        FileTally b = new FileTally();
        b.add(settle(POOL, "DRIVER_01", "T1", 1000));
        b.add(settle(STANDARD, "DRIVER_02", "T2", 1000));
        FileTally merged = new FileTally();
        merged.addAll(a);
        merged.addAll(b);
        SettlementResult r = merged.toResult(0);
        assertEquals(Map.of("DRIVER_01", 1400L, "DRIVER_02", 800L), r.driverTotals());
        assertEquals(2000, r.poolFares());
        assertEquals(1, r.poolNotes().size());
    }

    @Test
    void anEmptyTallyIsAnEmptyResult() {
        SettlementResult r = new FileTally().toResult(0);
        assertEquals(Map.of(), r.driverTotals());
        assertEquals(0, r.poolFares());
        assertEquals(Set.of(), r.poolNotes());
        assertEquals(0, r.grandTotal());
    }

    @Test
    void driverTotalOverflowThrowsInsteadOfWrapping() {
        FileTally t = new FileTally();
        t.add(new TripSettlement("D", "T1", "STANDARD", Long.MAX_VALUE, Long.MAX_VALUE, 0, java.util.Optional.empty()));
        assertThrows(ArithmeticException.class,
                () -> t.add(new TripSettlement("D", "T2", "STANDARD", 1, 1, 0, java.util.Optional.empty())));
    }

    @Test
    void resultIsSortedByDriverAndCannotBeChanged() {
        Map<String, Long> source = new HashMap<>(Map.of("DRIVER_10", 1L, "DRIVER_02", 2L, "DRIVER_01", 3L));
        Set<String> notes = new LinkedHashSet<>(List.of("b", "a"));
        SettlementResult r = new SettlementResult(source, 0, notes, SettlementStats.empty());

        assertEquals(List.of("DRIVER_01", "DRIVER_02", "DRIVER_10"), List.copyOf(r.driverTotals().keySet()));
        assertEquals(List.of("b", "a"), List.copyOf(r.poolNotes()));          // first-seen order kept
        assertThrows(UnsupportedOperationException.class, () -> r.driverTotals().put("X", 1L));
        assertThrows(UnsupportedOperationException.class, () -> r.poolNotes().add("c"));

        source.put("DRIVER_99", 99L);                                         // changing the input later
        notes.add("c");
        assertEquals(3, r.driverTotals().size());                            // does not change the result
        assertEquals(2, r.poolNotes().size());
    }

    @Test
    void controlFiguresAreCountedPerTripTypeAndDriver() {
        FileTally t = new FileTally();
        t.lineRead();
        t.add(settle(STANDARD, "DRIVER_01", "T1", 1000));
        t.lineRead();
        t.add(settle(POOL, "DRIVER_01", "T2", 2000));
        t.lineRead();
        t.add(settle(STANDARD, "DRIVER_02", "T3", 500));
        t.fileSettled();
        SettlementStats s = t.toResult(1).stats();

        assertEquals(1, s.filesListed());
        assertEquals(1, s.filesSettled());
        assertEquals(3, s.linesRead());
        assertEquals(3, s.tripsSettled());
        assertEquals(3500, s.grossFares());
        assertEquals(800 + 1400 + 400, s.totalDriverPay());
        assertEquals(Map.of(StandardTripType.CODE, new SettlementStats.TypeTotals(2, 1500, 1200),
                PoolTripType.CODE, new SettlementStats.TypeTotals(1, 2000, 1400)), s.byType());
        assertEquals(Map.of("DRIVER_01", 2L, "DRIVER_02", 1L), s.tripsByDriver());
        assertEquals(0, s.shareViolations());
    }

    /** A mis-set percentage (say 800 instead of 80) must show up, with examples capped at five. */
    @Test
    void sharesAboveTheFareOrBelowZeroAreCountedAsViolations() {
        FileTally t = new FileTally();
        for (int i = 0; i < 7; i++) {
            t.add(new TripSettlement("D", "T" + i, "STANDARD", 1000, 8000, 0, java.util.Optional.empty()));
        }
        t.add(new TripSettlement("D", "TN", "POOL", 1000, -1, 0, java.util.Optional.empty()));
        t.add(new TripSettlement("D", "OK", "STANDARD", 1000, 1000, 0, java.util.Optional.empty()));  // equal is allowed
        SettlementStats s = t.toResult(0).stats();
        assertEquals(8, s.shareViolations());
        assertEquals(5, s.shareViolationExamples().size());
        assertEquals("STANDARD trip T0 for D: fare 1000, driver share 8000", s.shareViolationExamples().get(0));
    }

    @Test
    void mergingAddsControlFiguresToo() {
        FileTally a = new FileTally();
        a.lineRead();
        a.add(settle(STANDARD, "DRIVER_01", "T1", 1000));
        a.fileSettled();
        FileTally b = new FileTally();
        b.lineRead();
        b.add(settle(STANDARD, "DRIVER_01", "T2", 1000));
        b.fileSettled();
        FileTally merged = new FileTally();
        merged.addAll(a);
        merged.addAll(b);
        SettlementStats s = merged.toResult(2).stats();
        assertEquals(2, s.filesSettled());
        assertEquals(2, s.linesRead());
        assertEquals(2, s.tripsSettled());
        assertEquals(new SettlementStats.TypeTotals(2, 2000, 1600), s.byType().get(StandardTripType.CODE));
        assertEquals(Map.of("DRIVER_01", 2L), s.tripsByDriver());
    }

    @Test
    void grandTotalOverflowThrows() {
        SettlementResult r = new SettlementResult(Map.of("A", Long.MAX_VALUE, "B", 1L), 0, Set.of(), SettlementStats.empty());
        assertThrows(ArithmeticException.class, r::grandTotal);
    }

    @Test
    void aZeroFareTripPaysNothingAndIsNotAViolation() {
        FileTally t = new FileTally();
        t.add(settle(STANDARD, "D", "T1", 0));
        t.add(settle(POOL, "D", "T2", 0));
        SettlementStats s = t.toResult(1).stats();
        assertEquals(0, s.shareViolations());
        assertEquals(List.of(), s.shareViolationExamples());
    }

    private static FileTally withViolations(String prefix, int n) {
        FileTally t = new FileTally();
        for (int i = 0; i < n; i++) {
            t.add(new TripSettlement("D", prefix + i, "STANDARD", 100, 101, 0, java.util.Optional.empty()));
        }
        return t;
    }

    @Test
    void mergingAddsViolationCountsAndKeepsTheFirstFiveExamples() {
        FileTally merged = new FileTally();
        merged.addAll(withViolations("A", 3));
        merged.addAll(withViolations("B", 4));

        SettlementStats s = merged.toResult(2).stats();
        assertEquals(7, s.shareViolations());
        assertEquals(List.of("A0", "A1", "A2", "B0", "B1"),
                s.shareViolationExamples().stream().map(e -> e.split(" ")[2]).toList());
    }
}
