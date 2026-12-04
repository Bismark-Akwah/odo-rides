package com.amalitech.odo.settlement;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * A running total of trip settlements.
 *
 * <p><b>Not thread-safe, on purpose.</b> Each instance is confined to one thread: a worker builds
 * one per file, and the calling thread builds one to merge them all. Nothing here is ever shared
 * between threads while it is being changed, so it needs no locks. The hand-over from worker to
 * caller goes through {@code Future.get()}, which guarantees the caller sees everything the
 * worker wrote.
 */
final class FileTally {

    private final Map<String, Long> driverTotals = new HashMap<>();
    private long poolFares;
    private final Set<String> poolNotes = new LinkedHashSet<>();   // de-duplicates, keeps first-seen order

    /** @throws ArithmeticException if a total would overflow */
    void add(TripSettlement s) {
        driverTotals.merge(s.driverId(), s.driverEarningPesewas(), Math::addExact);
        poolFares = Math.addExact(poolFares, s.poolFarePesewas());
        s.poolNote().ifPresent(poolNotes::add);
    }

    /** @throws ArithmeticException if a total would overflow */
    void addAll(FileTally other) {
        other.driverTotals.forEach((driver, amount) -> driverTotals.merge(driver, amount, Math::addExact));
        poolFares = Math.addExact(poolFares, other.poolFares);
        poolNotes.addAll(other.poolNotes);
    }

    SettlementResult toResult() {
        return new SettlementResult(driverTotals, poolFares, poolNotes);
    }
}
