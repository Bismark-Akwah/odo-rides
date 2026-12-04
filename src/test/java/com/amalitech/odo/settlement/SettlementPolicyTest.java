package com.amalitech.odo.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.amalitech.odo.domain.PoolTrip;
import com.amalitech.odo.domain.StandardTrip;

class SettlementPolicyTest {

    private final SettlementPolicy policy = new SettlementPolicy();

    @Test
    void standardTripPaysDriverEightyPercentAndNothingToPool() {
        TripSettlement s = policy.settle(new StandardTrip("DRIVER_01", "T1", 1000));
        assertEquals(new TripSettlement("DRIVER_01", "T1", "STANDARD", 1000, 800, 0, Optional.empty()), s);
    }

    @Test
    void poolTripPaysDriverSeventyPercentCountsFareAndWritesNote() {
        TripSettlement s = policy.settle(new PoolTrip("DRIVER_02", "T001-07", 4263));
        assertEquals("DRIVER_02", s.driverId());
        assertEquals(2984, s.driverEarningPesewas());          // 4263 * 70 / 100 = 2984.1, rounded down
        assertEquals(4263, s.poolFarePesewas());
        assertEquals(Optional.of("Pool trip T001-07 for DRIVER_02: fare 4263, driver share 70%"), s.poolNote());
    }

    @Test
    void sharesAreRoundedDownOnEachTrip() {
        assertEquals(0, policy.settle(new StandardTrip("D", "T", 1)).driverEarningPesewas());
        assertEquals(0, policy.settle(new PoolTrip("D", "T", 1)).driverEarningPesewas());
        assertEquals(79, policy.settle(new StandardTrip("D", "T", 99)).driverEarningPesewas());
        assertEquals(69, policy.settle(new PoolTrip("D", "T", 99)).driverEarningPesewas());
    }

    @Test
    void zeroFarePaysNothing() {
        assertEquals(0, policy.settle(new StandardTrip("D", "T", 0)).driverEarningPesewas());
        assertEquals(0, policy.settle(new PoolTrip("D", "T", 0)).driverEarningPesewas());
    }

    @Test
    void matchesTheOriginalIntegerFormulaForEveryFareUpTo100000() {
        for (long fare = 0; fare <= 100_000; fare++) {
            assertEquals(fare * 80 / 100, policy.settle(new StandardTrip("D", "T", fare)).driverEarningPesewas());
            assertEquals(fare * 70 / 100, policy.settle(new PoolTrip("D", "T", fare)).driverEarningPesewas());
        }
    }

    @Test
    void anOverflowingFareThrowsInsteadOfWrappingToANegativeAmount() {
        long huge = Long.MAX_VALUE / 10;    // * 80 does not fit in a long
        assertThrows(ArithmeticException.class, () -> policy.settle(new StandardTrip("D", "T", huge)));
        assertThrows(ArithmeticException.class, () -> policy.settle(new PoolTrip("D", "T", huge)));
    }

    @Test
    void largestSafeFareStillSettlesExactly() {
        long fare = Long.MAX_VALUE / 80;
        long share = policy.settle(new StandardTrip("D", "T", fare)).driverEarningPesewas();
        assertEquals(fare * 80 / 100, share);
        assertTrue(share > 0);
    }
}
