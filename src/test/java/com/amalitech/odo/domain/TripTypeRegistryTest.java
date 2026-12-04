package com.amalitech.odo.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import com.amalitech.odo.triptypes.PoolTripType;
import com.amalitech.odo.triptypes.StandardTripType;

/** The registry refuses, at startup, anything that would make the TYPE column ambiguous. */
class TripTypeRegistryTest {

    /** A trip type with any code, for testing what the registry accepts. */
    private record Coded(String code) implements TripType {
        @Override public TripShare settle(Trip trip) {
            return TripShare.driverOnly(0);
        }
    }

    @Test
    void findsATypeByItsExactCode() {
        TripTypeRegistry r = TripTypeRegistry.of(new StandardTripType(), new PoolTripType());
        assertEquals(Optional.of(new PoolTripType()), r.find("POOL"));
        assertEquals(Optional.empty(), r.find("pool"));
        assertEquals(Optional.empty(), r.find("DELIVERY"));
    }

    @Test
    void listsCodesInRegistrationOrder() {
        assertEquals(List.of("POOL", "STANDARD"),
                List.copyOf(TripTypeRegistry.of(new PoolTripType(), new StandardTripType()).codes()));
    }

    @Test
    void refusesTheSameCodeTwice() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TripTypeRegistry.of(new StandardTripType(), new Coded("STANDARD")));
        assertTrue(e.getMessage().startsWith("trip type code 'STANDARD' is registered twice"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "PO OL", " POOL", "POOL\t", "PO,OL"})
    void refusesACodeThatCouldNotBeReadBackFromTheLogs(String code) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TripTypeRegistry.of(new Coded(code)));
        assertTrue(e.getMessage().startsWith("invalid trip type code '" + code + "'"), e.getMessage());
    }

    @Test
    void refusesANullCode() {
        assertThrows(IllegalArgumentException.class, () -> TripTypeRegistry.of(new Coded(null)));
    }

    @Test
    void refusesANullType() {
        assertThrows(NullPointerException.class, () -> TripTypeRegistry.of(new StandardTripType(), null));
    }

    @Test
    void cannotBeChangedAfterItIsBuilt() {
        TripTypeRegistry r = TripTypeRegistry.of(new StandardTripType());
        Set<String> codes = r.codes();
        assertThrows(UnsupportedOperationException.class, () -> codes.add("POOL"));
    }
}
