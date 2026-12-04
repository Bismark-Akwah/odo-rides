package com.amalitech.odo.triptypes;

import com.amalitech.odo.domain.Trip;
import com.amalitech.odo.domain.TripShare;
import com.amalitech.odo.domain.TripType;

/** A standard ride: the driver keeps 80% of the fare. */
public record StandardTripType() implements TripType {

    public static final String CODE = "STANDARD";
    public static final int DRIVER_SHARE_PERCENT = 80;

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public TripShare settle(Trip trip) {
        return TripShare.driverOnly(TripType.percentOf(trip.farePesewas(), DRIVER_SHARE_PERCENT));
    }
}
