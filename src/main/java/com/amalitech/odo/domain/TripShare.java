package com.amalitech.odo.domain;

import java.util.Objects;
import java.util.Optional;

/**
 * What a {@link TripType}'s rule decides for one trip. The trip's driver, ID and fare are not
 * part of it: the settlement job takes those from the trip itself, so a rule cannot misreport
 * them.
 *
 * @param driverEarningPesewas the driver's share of the fare
 * @param poolFarePesewas      the fare counted towards "Pool fares collected"; 0 for non-pool trips
 * @param poolNote             the settlement note for the pool report, if this trip produces one
 */
public record TripShare(long driverEarningPesewas, long poolFarePesewas, Optional<String> poolNote) {

    public TripShare {
        Objects.requireNonNull(poolNote, "poolNote");
    }

    /** A trip that pays the driver and adds nothing to the pool report. */
    public static TripShare driverOnly(long driverEarningPesewas) {
        return new TripShare(driverEarningPesewas, 0, Optional.empty());
    }
}
