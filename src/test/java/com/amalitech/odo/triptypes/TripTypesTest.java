package com.amalitech.odo.triptypes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.amalitech.odo.domain.Trip;
import com.amalitech.odo.domain.TripShare;
import com.amalitech.odo.domain.TripType;

/** The settlement rules of Odo's two trip types, unchanged from the original program. */
class TripTypesTest {

    private static final TripType STANDARD = new StandardTripType();
    private static final TripType POOL = new PoolTripType();

    private static TripShare settle(TripType type, String driverId, String tripId, long fare) {
        return type.settle(new Trip(driverId, tripId, type, fare));
    }

    private static long share(TripType type, long fare) {
        return settle(type, "D", "T", fare).driverEarningPesewas();
    }

    @Test
    void codesAreTheTextInTheLogs() {
        assertEquals("STANDARD", STANDARD.code());
        assertEquals("POOL", POOL.code());
    }

    @Test
    void standardTripPaysDriverEightyPercentAndNothingToPool() {
        assertEquals(new TripShare(800, 0, Optional.empty()), settle(STANDARD, "DRIVER_01", "T1", 1000));
    }

    @Test
    void poolTripPaysDriverSeventyPercentCountsFareAndWritesNote() {
        TripShare s = settle(POOL, "DRIVER_02", "T001-07", 4263);
        assertEquals(2984, s.driverEarningPesewas());          // 4263 * 70 / 100 = 2984.1, rounded down
        assertEquals(4263, s.poolFarePesewas());
        assertEquals(Optional.of("Pool trip T001-07 for DRIVER_02: fare 4263, driver share 70%"), s.poolNote());
    }

    @Test
    void sharesAreRoundedDownOnEachTrip() {
        assertEquals(0, share(STANDARD, 1));
        assertEquals(0, share(POOL, 1));
        assertEquals(79, share(STANDARD, 99));
        assertEquals(69, share(POOL, 99));
    }

    @Test
    void zeroFarePaysNothing() {
        assertEquals(0, share(STANDARD, 0));
        assertEquals(0, share(POOL, 0));
    }

    @Test
    void matchesTheOriginalIntegerFormulaForEveryFareUpTo100000() {
        for (long fare = 0; fare <= 100_000; fare++) {
            assertEquals(fare * 80 / 100, share(STANDARD, fare));
            assertEquals(fare * 70 / 100, share(POOL, fare));
        }
    }

    @Test
    void anOverflowingFareThrowsInsteadOfWrappingToANegativeAmount() {
        long huge = Long.MAX_VALUE / 10;    // * 80 does not fit in a long
        assertThrows(ArithmeticException.class, () -> share(STANDARD, huge));
        assertThrows(ArithmeticException.class, () -> share(POOL, huge));
    }

    @Test
    void largestSafeFareStillSettlesExactly() {
        long fare = Long.MAX_VALUE / 80;
        long share = share(STANDARD, fare);
        assertEquals(fare * 80 / 100, share);
        assertTrue(share > 0);
    }
}
