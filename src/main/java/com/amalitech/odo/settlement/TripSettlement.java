package com.amalitech.odo.settlement;

import java.util.Objects;
import java.util.Optional;

/**
 * What one trip contributes to the day's settlement: the driver's earning, plus anything that
 * feeds the pool report. Produced only by {@link SettlementPolicy}.
 *
 * @param driverId             driver who earned it
 * @param driverEarningPesewas the driver's share of the fare
 * @param poolFarePesewas      the fare counted towards "Pool fares collected"; 0 for non-pool trips
 * @param poolNote             the settlement note for the pool report, if this trip produces one
 */
public record TripSettlement(String driverId, long driverEarningPesewas, long poolFarePesewas,
                             Optional<String> poolNote) {

    public TripSettlement {
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(poolNote, "poolNote");
    }

    static TripSettlement driverEarning(String driverId, long earningPesewas) {
        return new TripSettlement(driverId, earningPesewas, 0, Optional.empty());
    }

    static TripSettlement poolTrip(String driverId, long earningPesewas, long farePesewas, String note) {
        return new TripSettlement(driverId, earningPesewas, farePesewas, Optional.of(note));
    }
}
