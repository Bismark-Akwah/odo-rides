package com.amalitech.odo.settlement;

import java.util.Objects;
import java.util.Optional;

import com.amalitech.odo.domain.Trip;

/**
 * What one trip contributes to the day's settlement: the driver's earning, plus anything that
 * feeds the pool report and the reconciliation summary. Produced only by {@link SettlementPolicy}.
 *
 * @param driverId             driver who earned it
 * @param tripId               the trip, for pointing at a specific record when a check fails
 * @param tripType             label for this kind of trip in the summary (set by the policy)
 * @param farePesewas          the fare the rider paid
 * @param driverEarningPesewas the driver's share of the fare
 * @param poolFarePesewas      the fare counted towards "Pool fares collected"; 0 for non-pool trips
 * @param poolNote             the settlement note for the pool report, if this trip produces one
 */
public record TripSettlement(String driverId, String tripId, String tripType, long farePesewas,
                             long driverEarningPesewas, long poolFarePesewas, Optional<String> poolNote) {

    public TripSettlement {
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(tripId, "tripId");
        Objects.requireNonNull(tripType, "tripType");
        Objects.requireNonNull(poolNote, "poolNote");
    }

    static TripSettlement of(Trip trip, String tripType, long earningPesewas, long poolFarePesewas,
                             Optional<String> poolNote) {
        return new TripSettlement(trip.driverId(), trip.tripId(), tripType, trip.farePesewas(),
                earningPesewas, poolFarePesewas, poolNote);
    }
}
