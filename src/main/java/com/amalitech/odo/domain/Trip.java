package com.amalitech.odo.domain;

/**
 * One trip from a day's log. What kind of trip it is, and so how it is settled, is its
 * {@link TripType}. The record refuses to exist in an invalid state, whoever constructs it.
 *
 * @param driverId    the driver who made the trip; never empty
 * @param tripId      the trip's ID; never empty
 * @param type        the kind of trip; never null
 * @param farePesewas the fare the rider paid, in pesewas; never negative
 */
public record Trip(String driverId, String tripId, TripType type, long farePesewas) {

    public Trip {
        if (driverId == null || driverId.isEmpty()) throw new IllegalArgumentException("empty driver id");
        if (tripId == null || tripId.isEmpty()) throw new IllegalArgumentException("empty trip id");
        if (type == null) throw new IllegalArgumentException("no trip type");
        if (farePesewas < 0) throw new IllegalArgumentException("negative fare " + farePesewas);
    }
}
