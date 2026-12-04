package com.amalitech.odo.domain;

/** A standard ride: one rider, one fare. */
public record StandardTrip(String driverId, String tripId, long farePesewas) implements Trip {

    public StandardTrip {
        Trip.requireValid(driverId, tripId, farePesewas);
    }
}
