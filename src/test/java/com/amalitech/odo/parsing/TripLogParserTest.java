package com.amalitech.odo.parsing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.amalitech.odo.domain.PoolTrip;
import com.amalitech.odo.domain.StandardTrip;
import com.amalitech.odo.domain.Trip;

class TripLogParserTest {

    private static final Path FILE = Path.of("data", "trips_042_h17.log");
    private final TripLogParser parser = new TripLogParser();

    @Test
    void parsesAStandardTrip() throws Exception {
        assertEquals(new StandardTrip("DRIVER_03", "T001-01", 4263),
                parser.parse("DRIVER_03,T001-01,STANDARD,4263", FILE, 1));
    }

    @Test
    void parsesAPoolTrip() throws Exception {
        assertEquals(new PoolTrip("DRIVER_09", "T001-02", 7470),
                parser.parse("DRIVER_09,T001-02,POOL,7470", FILE, 2));
    }

    /**
     * The DELIVERY guard for the parser. The compiler forces SettlementPolicy to handle every
     * permitted Trip kind, but it cannot check the text-to-kind mapping here. This test can: it
     * fails if a Trip kind is added to the sealed interface's permits list without a type code.
     */
    @Test
    void everyPermittedTripKindHasATypeCode() throws Exception {
        Set<Class<?>> produced = new HashSet<>();
        for (String code : TripLogParser.supportedTypeCodes()) {
            produced.add(parser.parse("D1,T1," + code + ",100", FILE, 1).getClass());
        }
        assertEquals(Set.of(Trip.class.getPermittedSubclasses()), produced,
                "every kind in Trip's permits list needs a type code in TripLogParser");
    }

    @ParameterizedTest(name = "[{index}] {1}")
    @CsvSource(delimiter = '|', value = {
            "DRIVER_01,T1,DELIVERY,100      | unknown trip type 'DELIVERY'",
            "DRIVER_01,T1,Standard,100      | unknown trip type 'Standard'",
            "DRIVER_01,T1, POOL,100         | unknown trip type ' POOL'",
            "DRIVER_01,T1,STANDARD,45.50    | fare is not a whole number of pesewas: '45.50'",
            "DRIVER_01,T1,STANDARD,         | fare is not a whole number of pesewas: ''",
            "DRIVER_01,T1,STANDARD,-4000    | negative fare -4000",
            ",T1,STANDARD,100               | empty driver id",
            "DRIVER_01,,STANDARD,100        | empty trip id",
            "DRIVER_01,T1,STANDARD          | expected 4 fields DRIVER,TRIP_ID,TYPE,FARE but found 3: 'DRIVER_01,T1,STANDARD'",
            "DRIVER_01,T1,STANDARD,100,X    | expected 4 fields DRIVER,TRIP_ID,TYPE,FARE but found 5: 'DRIVER_01,T1,STANDARD,100,X'",
            "DRIVER_01,T1,STANDARD,100,     | expected 4 fields DRIVER,TRIP_ID,TYPE,FARE but found 5: 'DRIVER_01,T1,STANDARD,100,'",
            "'   '                          | blank line",
    })
    void rejectsInvalidLinesNamingFileLineAndReason(String line, String reason) {
        MalformedRecordException e = assertThrows(MalformedRecordException.class, () -> parser.parse(line, FILE, 17));
        assertEquals(FILE + " line 17: " + reason, e.getMessage());
    }

    @Test
    void rejectsAnEmptyLine() {
        MalformedRecordException e = assertThrows(MalformedRecordException.class, () -> parser.parse("", FILE, 3));
        assertEquals(FILE + " line 3: blank line", e.getMessage());
    }
}
