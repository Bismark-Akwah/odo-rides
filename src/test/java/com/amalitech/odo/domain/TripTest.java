package com.amalitech.odo.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** The records refuse to exist in an invalid state, whoever constructs them. */
class TripTest {

    @Test
    void rejectsEmptyDriverId() {
        assertEquals("empty driver id",
                assertThrows(IllegalArgumentException.class, () -> new StandardTrip("", "T1", 100)).getMessage());
    }

    @Test
    void rejectsEmptyTripId() {
        assertEquals("empty trip id",
                assertThrows(IllegalArgumentException.class, () -> new PoolTrip("D1", "", 100)).getMessage());
    }

    @Test
    void rejectsNegativeFare() {
        assertEquals("negative fare -1",
                assertThrows(IllegalArgumentException.class, () -> new StandardTrip("D1", "T1", -1)).getMessage());
    }

    @Test
    void acceptsZeroFare() {
        assertEquals(0, new PoolTrip("D1", "T1", 0).farePesewas());
    }
}
