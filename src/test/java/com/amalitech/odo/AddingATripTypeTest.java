package com.amalitech.odo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.amalitech.odo.app.CommandLine;
import com.amalitech.odo.domain.Trip;
import com.amalitech.odo.domain.TripShare;
import com.amalitech.odo.domain.TripType;
import com.amalitech.odo.domain.TripTypeRegistry;
import com.amalitech.odo.parsing.TripLogParser;
import com.amalitech.odo.reconciliation.Reconciliation;
import com.amalitech.odo.settlement.SettlementException;
import com.amalitech.odo.settlement.SettlementJob;
import com.amalitech.odo.settlement.SettlementResult;
import com.amalitech.odo.settlement.SettlementStats.TypeTotals;
import com.amalitech.odo.triptypes.PoolTripType;
import com.amalitech.odo.triptypes.StandardTripType;

/**
 * Shows that a new trip type is added by extension: a third type, defined only in this test,
 * is registered and settled end to end without any change to production code. Its rule (85%)
 * is invented for the test; the real delivery rules are still a business decision.
 */
class AddingATripTypeTest {

    /** A delivery as Odo might define it. Exists only in this test. */
    record TestDeliveryType() implements TripType {
        @Override public String code() {
            return "DELIVERY";
        }

        @Override public TripShare settle(Trip trip) {
            return TripShare.driverOnly(TripType.percentOf(trip.farePesewas(), 85));
        }
    }

    @TempDir
    Path dir;

    private List<Path> dayWithADelivery() throws Exception {
        Path log = dir.resolve("trips_001.log");
        Files.writeString(log, """
                DRIVER_01,T1,STANDARD,1000
                DRIVER_01,T2,POOL,1000
                DRIVER_02,T3,DELIVERY,1000
                """);
        return List.of(log);
    }

    @Test
    void aRegisteredDeliveryTypeIsSettledByItsOwnRule() throws Exception {
        TripTypeRegistry withDeliveries = TripTypeRegistry.of(
                new StandardTripType(), new PoolTripType(), new TestDeliveryType());

        SettlementResult r = new SettlementJob(Files::newBufferedReader, new TripLogParser(withDeliveries))
                .run(dayWithADelivery(), 2);

        assertEquals(Map.of("DRIVER_01", 800L + 700L, "DRIVER_02", 850L), r.driverTotals());
        assertEquals(1000, r.poolFares());                     // deliveries add nothing to the pool report
        assertEquals(new TypeTotals(1, 1000, 850), r.stats().byType().get("DELIVERY"));
        assertTrue(Reconciliation.check(r).passed());           // the books still balance with three types
    }

    @Test
    void untilItIsRegisteredADeliveryRowStillAbortsTheRun() throws Exception {
        SettlementException e = assertThrows(SettlementException.class,
                () -> new SettlementJob(Files::newBufferedReader, new TripLogParser(CommandLine.TRIP_TYPES))
                        .run(dayWithADelivery(), 2));
        assertTrue(e.getMessage().endsWith("line 3: unknown trip type 'DELIVERY'"), e.getMessage());
    }
}
