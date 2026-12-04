package com.amalitech.odo.settlement;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Control figures gathered while settling, used by the reconciliation checks and the summary.
 * Each figure is counted on its own, separately from the totals it is compared with, so that a
 * check can actually disagree when something has gone wrong.
 *
 * @param filesListed            files the run was asked to settle
 * @param filesSettled           files read to the end and counted
 * @param linesRead              lines read from the logs (counted before parsing)
 * @param tripsSettled           trips that went through the settlement policy
 * @param grossFares             sum of every fare, in pesewas
 * @param totalDriverPay         sum of every driver share, accumulated per trip (not from the per-driver map)
 * @param byType                 trips, fares and driver pay per trip-type label
 * @param tripsByDriver          trips per driver
 * @param shareViolations        trips whose driver share was negative or more than the fare
 * @param shareViolationExamples up to five of those trips, described
 */
public record SettlementStats(int filesListed, int filesSettled, long linesRead, long tripsSettled,
                              long grossFares, long totalDriverPay, Map<String, TypeTotals> byType,
                              Map<String, Long> tripsByDriver, long shareViolations,
                              List<String> shareViolationExamples) {

    /** Trips, fares and driver pay for one trip type, in pesewas. */
    public record TypeTotals(long trips, long fares, long driverPay) {
    }

    public SettlementStats {
        byType = Collections.unmodifiableSortedMap(new TreeMap<>(byType));
        tripsByDriver = Collections.unmodifiableSortedMap(new TreeMap<>(tripsByDriver));
        shareViolationExamples = List.copyOf(shareViolationExamples);
    }

    public static SettlementStats empty() {
        return new SettlementStats(0, 0, 0, 0, 0, 0, Map.of(), Map.of(), 0, List.of());
    }
}
