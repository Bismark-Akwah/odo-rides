package com.amalitech.odo.settlement;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A running total of trip settlements, plus the control figures used to reconcile them.
 *
 * <p><b>Not thread-safe, on purpose.</b> Each instance is confined to one thread: a worker builds
 * one per file, and the calling thread builds one to merge them all. Nothing here is ever shared
 * between threads while it is being changed, so it needs no locks. The hand-over from worker to
 * caller goes through {@code Future.get()}, which guarantees the caller sees everything the
 * worker wrote.
 */
final class FileTally {

    private static final int MAX_VIOLATION_EXAMPLES = 5;

    /** Mutable per-type counters, private to one tally. */
    private static final class TypeCounter {
        long trips;
        long fares;
        long driverPay;
    }

    // What the report shows
    private final Map<String, Long> driverTotals = new HashMap<>();
    private long poolFares;
    private final Set<String> poolNotes = new LinkedHashSet<>();   // de-duplicates, keeps first-seen order

    // Control figures for reconciliation, each counted independently of the totals above
    private int filesSettled;
    private long linesRead;
    private long tripsSettled;
    private long grossFares;
    private long totalDriverPay;
    private final Map<String, TypeCounter> byType = new HashMap<>();
    private final Map<String, Long> tripsByDriver = new HashMap<>();
    private long shareViolations;
    private final List<String> shareViolationExamples = new ArrayList<>();

    void lineRead() {
        linesRead++;
    }

    void fileSettled() {
        filesSettled++;
    }

    /** @throws ArithmeticException if a total would overflow */
    void add(TripSettlement s) {
        driverTotals.merge(s.driverId(), s.driverEarningPesewas(), Math::addExact);
        poolFares = Math.addExact(poolFares, s.poolFarePesewas());
        s.poolNote().ifPresent(poolNotes::add);

        tripsSettled++;
        grossFares = Math.addExact(grossFares, s.farePesewas());
        totalDriverPay = Math.addExact(totalDriverPay, s.driverEarningPesewas());
        TypeCounter type = byType.computeIfAbsent(s.tripType(), k -> new TypeCounter());
        type.trips++;
        type.fares = Math.addExact(type.fares, s.farePesewas());
        type.driverPay = Math.addExact(type.driverPay, s.driverEarningPesewas());
        tripsByDriver.merge(s.driverId(), 1L, Long::sum);
        if (s.driverEarningPesewas() < 0 || s.driverEarningPesewas() > s.farePesewas()) {
            shareViolations++;
            if (shareViolationExamples.size() < MAX_VIOLATION_EXAMPLES) {
                shareViolationExamples.add(s.tripType() + " trip " + s.tripId() + " for " + s.driverId()
                        + ": fare " + s.farePesewas() + ", driver share " + s.driverEarningPesewas());
            }
        }
    }

    /** @throws ArithmeticException if a total would overflow */
    void addAll(FileTally other) {
        other.driverTotals.forEach((driver, amount) -> driverTotals.merge(driver, amount, Math::addExact));
        poolFares = Math.addExact(poolFares, other.poolFares);
        poolNotes.addAll(other.poolNotes);

        filesSettled += other.filesSettled;
        linesRead += other.linesRead;
        tripsSettled += other.tripsSettled;
        grossFares = Math.addExact(grossFares, other.grossFares);
        totalDriverPay = Math.addExact(totalDriverPay, other.totalDriverPay);
        other.byType.forEach((label, theirs) -> {
            TypeCounter mine = byType.computeIfAbsent(label, k -> new TypeCounter());
            mine.trips += theirs.trips;
            mine.fares = Math.addExact(mine.fares, theirs.fares);
            mine.driverPay = Math.addExact(mine.driverPay, theirs.driverPay);
        });
        other.tripsByDriver.forEach((driver, n) -> tripsByDriver.merge(driver, n, Long::sum));
        shareViolations += other.shareViolations;
        for (String example : other.shareViolationExamples) {
            if (shareViolationExamples.size() >= MAX_VIOLATION_EXAMPLES) break;
            shareViolationExamples.add(example);
        }
    }

    SettlementResult toResult(int filesListed) {
        Map<String, SettlementStats.TypeTotals> types = new HashMap<>();
        byType.forEach((label, c) -> types.put(label, new SettlementStats.TypeTotals(c.trips, c.fares, c.driverPay)));
        SettlementStats stats = new SettlementStats(filesListed, filesSettled, linesRead, tripsSettled,
                grossFares, totalDriverPay, types, tripsByDriver, shareViolations, shareViolationExamples);
        return new SettlementResult(driverTotals, poolFares, poolNotes, stats);
    }
}
