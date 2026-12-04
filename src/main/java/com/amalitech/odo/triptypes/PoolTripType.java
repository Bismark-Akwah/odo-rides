package com.amalitech.odo.triptypes;

import java.util.Optional;

import com.amalitech.odo.domain.Trip;
import com.amalitech.odo.domain.TripShare;
import com.amalitech.odo.domain.TripType;

/**
 * A pool ride: the fare is shared between riders and the driver keeps 70%. Every pool fare counts
 * towards "Pool fares collected", and each trip writes a settlement note for the pool report.
 */
public record PoolTripType() implements TripType {

    public static final String CODE = "POOL";
    public static final int DRIVER_SHARE_PERCENT = 70;

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public TripShare settle(Trip trip) {
        long fare = trip.farePesewas();
        return new TripShare(TripType.percentOf(fare, DRIVER_SHARE_PERCENT), fare,
                Optional.of("Pool trip " + trip.tripId() + " for " + trip.driverId() + ": fare " + fare
                        + ", driver share " + DRIVER_SHARE_PERCENT + "%"));
    }
}
