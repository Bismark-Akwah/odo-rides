package com.amalitech.odo.domain;

/**
 * One trip from a day's log.
 *
 * <p>This interface is <b>sealed</b>: the compiler knows the complete list of trip kinds. Any
 * {@code switch} over a {@code Trip} that has no {@code default} branch stops compiling as soon as
 * a new kind is added to {@code permits} and the switch does not handle it. That is how a new trip
 * type (deliveries are next) cannot be silently left out of settlement.
 *
 * <p>To add a trip type:
 * <ol>
 *   <li>create a record in this package that implements {@code Trip};</li>
 *   <li>add it to the {@code permits} clause below;</li>
 *   <li>fix every compile error that follows (the settlement policy);</li>
 *   <li>register its type code in {@code TripLogParser}; {@code TripLogParserTest} fails until you do.</li>
 * </ol>
 */
public sealed interface Trip permits StandardTrip, PoolTrip {

    String driverId();

    String tripId();

    /** The fare the rider paid, in pesewas. Never negative. */
    long farePesewas();

    /** Invariants shared by every trip kind; called from each record's constructor. */
    static void requireValid(String driverId, String tripId, long farePesewas) {
        if (driverId == null || driverId.isEmpty()) throw new IllegalArgumentException("empty driver id");
        if (tripId == null || tripId.isEmpty()) throw new IllegalArgumentException("empty trip id");
        if (farePesewas < 0) throw new IllegalArgumentException("negative fare " + farePesewas);
    }
}
