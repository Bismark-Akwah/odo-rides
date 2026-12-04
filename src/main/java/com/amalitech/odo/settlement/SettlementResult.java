package com.amalitech.odo.settlement;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * The complete, immutable result of one settlement run. Only ever built after every file has
 * been counted, so holding one means the day was settled in full.
 *
 * @param driverTotals pesewas earned per driver, iterated in driver-id order
 * @param poolFares    total pool fares collected, in pesewas
 * @param poolNotes    unique pool settlement notes, in file order
 * @param stats        control figures for the reconciliation checks and summary
 */
public record SettlementResult(Map<String, Long> driverTotals, long poolFares, Set<String> poolNotes,
                               SettlementStats stats) {

    public SettlementResult {
        // Defensive, sorted, read-only copies: nobody can change a result after it is built.
        driverTotals = Collections.unmodifiableSortedMap(new TreeMap<>(driverTotals));
        poolNotes = Collections.unmodifiableSet(new LinkedHashSet<>(poolNotes));
        Objects.requireNonNull(stats, "stats");
    }

    /** Total paid to all drivers. @throws ArithmeticException on overflow */
    public long grandTotal() {
        long grand = 0;
        for (long v : driverTotals.values()) grand = Math.addExact(grand, v);
        return grand;
    }
}
