package com.amalitech.odo.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.amalitech.odo.domain.PoolTrip;
import com.amalitech.odo.domain.StandardTrip;

class FileTallyTest {

    private final SettlementPolicy policy = new SettlementPolicy();

    @Test
    void multipleTripsForTheSameDriverAddUp() {
        FileTally t = new FileTally();
        t.add(policy.settle(new StandardTrip("DRIVER_01", "T1", 1000)));   // 800
        t.add(policy.settle(new StandardTrip("DRIVER_01", "T2", 2000)));   // 1600
        t.add(policy.settle(new PoolTrip("DRIVER_01", "T3", 1000)));       // 700
        t.add(policy.settle(new StandardTrip("DRIVER_02", "T4", 500)));    // 400
        SettlementResult r = t.toResult();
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
        TripSettlement same = policy.settle(new PoolTrip("DRIVER_01", "T1", 1000));
        t.add(same);
        t.add(same);
        SettlementResult r = t.toResult();
        assertEquals(1, r.poolNotes().size());
        assertEquals(2000, r.poolFares());
        assertEquals(1400, r.driverTotals().get("DRIVER_01"));
    }

    @Test
    void mergingTalliesAddsEverythingAndDeduplicatesNotesAcrossFiles() {
        FileTally a = new FileTally();
        a.add(policy.settle(new PoolTrip("DRIVER_01", "T1", 1000)));
        FileTally b = new FileTally();
        b.add(policy.settle(new PoolTrip("DRIVER_01", "T1", 1000)));
        b.add(policy.settle(new StandardTrip("DRIVER_02", "T2", 1000)));
        FileTally merged = new FileTally();
        merged.addAll(a);
        merged.addAll(b);
        SettlementResult r = merged.toResult();
        assertEquals(Map.of("DRIVER_01", 1400L, "DRIVER_02", 800L), r.driverTotals());
        assertEquals(2000, r.poolFares());
        assertEquals(1, r.poolNotes().size());
    }

    @Test
    void anEmptyTallyIsAnEmptyResult() {
        SettlementResult r = new FileTally().toResult();
        assertEquals(Map.of(), r.driverTotals());
        assertEquals(0, r.poolFares());
        assertEquals(Set.of(), r.poolNotes());
        assertEquals(0, r.grandTotal());
    }

    @Test
    void driverTotalOverflowThrowsInsteadOfWrapping() {
        FileTally t = new FileTally();
        t.add(new TripSettlement("D", Long.MAX_VALUE, 0, java.util.Optional.empty()));
        assertThrows(ArithmeticException.class,
                () -> t.add(new TripSettlement("D", 1, 0, java.util.Optional.empty())));
    }

    @Test
    void resultIsSortedByDriverAndCannotBeChanged() {
        Map<String, Long> source = new HashMap<>(Map.of("DRIVER_10", 1L, "DRIVER_02", 2L, "DRIVER_01", 3L));
        Set<String> notes = new LinkedHashSet<>(List.of("b", "a"));
        SettlementResult r = new SettlementResult(source, 0, notes);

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
    void grandTotalOverflowThrows() {
        SettlementResult r = new SettlementResult(Map.of("A", Long.MAX_VALUE, "B", 1L), 0, Set.of());
        assertThrows(ArithmeticException.class, r::grandTotal);
    }
}
