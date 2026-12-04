package com.amalitech.odo.domain;

/** A pool ride: the fare is shared between riders and the driver's share differs from a standard ride. */
public record PoolTrip(String driverId, String tripId, long farePesewas) implements Trip {

    public PoolTrip {
        Trip.requireValid(driverId, tripId, farePesewas);
    }
}
