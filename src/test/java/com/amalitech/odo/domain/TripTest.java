package com.amalitech.odo.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import com.amalitech.odo.triptypes.PoolTripType;
import com.amalitech.odo.triptypes.StandardTripType;

/** The record refuses to exist in an invalid state, whoever constructs it. */
class TripTest {

    private static final TripType STANDARD = new StandardTripType();

    @Test
    void rejectsEmptyDriverId() {
        assertEquals("empty driver id",
                assertThrows(IllegalArgumentException.class, () -> new Trip("", "T1", STANDARD, 100)).getMessage());
    }

    @Test
    void rejectsEmptyTripId() {
        assertEquals("empty trip id",
                assertThrows(IllegalArgumentException.class, () -> new Trip("D1", "", STANDARD, 100)).getMessage());
    }

    @Test
    void rejectsMissingTripType() {
        assertEquals("no trip type",
                assertThrows(IllegalArgumentException.class, () -> new Trip("D1", "T1", null, 100)).getMessage());
    }

    @Test
    void rejectsNegativeFare() {
        assertEquals("negative fare -1",
                assertThrows(IllegalArgumentException.class, () -> new Trip("D1", "T1", STANDARD, -1)).getMessage());
    }

    @Test
    void acceptsZeroFare() {
        assertEquals(0, new Trip("D1", "T1", new PoolTripType(), 0).farePesewas());
    }

    @Test
    void rejectsNullDriverId() {
        assertEquals("empty driver id",
                assertThrows(IllegalArgumentException.class, () -> new Trip(null, "T1", STANDARD, 100)).getMessage());
    }

    @Test
    void rejectsNullTripId() {
        assertEquals("empty trip id",
                assertThrows(IllegalArgumentException.class, () -> new Trip("D1", null, STANDARD, 100)).getMessage());
    }
}
