package com.amalitech.odo.settlement;

import com.amalitech.odo.domain.PoolTrip;
import com.amalitech.odo.domain.StandardTrip;
import com.amalitech.odo.domain.Trip;

/**
 * The settlement rules: how much of each kind of trip the driver keeps, and what each kind adds
 * to the pool report. This is the only class that knows the percentages.
 *
 * <p>The {@code switch} in {@link #settle} deliberately has <b>no default branch</b>. Because
 * {@link Trip} is sealed, the compiler checks that every trip kind is handled; adding a kind
 * (for example deliveries) makes this class fail to compile until its rules are written here.
 *
 * <p>Stateless, so one instance is safe to share between threads.
 */
public final class SettlementPolicy {

    public static final int STANDARD_DRIVER_SHARE_PERCENT = 80;
    public static final int POOL_DRIVER_SHARE_PERCENT = 70;

    /** @throws ArithmeticException if the amount does not fit in a long (never silently wraps) */
    public TripSettlement settle(Trip trip) {
        return switch (trip) {
            case StandardTrip t -> TripSettlement.driverEarning(
                    t.driverId(), driverShare(t.farePesewas(), STANDARD_DRIVER_SHARE_PERCENT));
            case PoolTrip t -> TripSettlement.poolTrip(
                    t.driverId(), driverShare(t.farePesewas(), POOL_DRIVER_SHARE_PERCENT), t.farePesewas(),
                    "Pool trip " + t.tripId() + " for " + t.driverId() + ": fare " + t.farePesewas()
                            + ", driver share " + POOL_DRIVER_SHARE_PERCENT + "%");
        };
    }

    /**
     * The driver's share in whole pesewas, rounded down on each trip. This matches the original
     * program exactly ({@code fare * percent / 100} in integer arithmetic); changing the rounding
     * would change what drivers are paid.
     */
    static long driverShare(long farePesewas, int percent) {
        return Math.multiplyExact(farePesewas, percent) / 100;
    }
}
