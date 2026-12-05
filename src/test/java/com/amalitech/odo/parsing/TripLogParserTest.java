package com.amalitech.odo.parsing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.amalitech.odo.app.CommandLine;
import com.amalitech.odo.domain.Trip;
import com.amalitech.odo.triptypes.PoolTripType;
import com.amalitech.odo.triptypes.StandardTripType;

class TripLogParserTest {

    private static final Path FILE = Path.of("data", "trips_042_h17.log");
    private final TripLogParser parser = new TripLogParser(CommandLine.TRIP_TYPES);

    @Test
    void parsesAStandardTrip() throws Exception {
        assertEquals(new Trip("DRIVER_03", "T001-01", new StandardTripType(), 4263),
                parser.parse("DRIVER_03,T001-01,STANDARD,4263", FILE, 1));
    }

    @Test
    void parsesAPoolTrip() throws Exception {
        assertEquals(new Trip("DRIVER_09", "T001-02", new PoolTripType(), 7470),
                parser.parse("DRIVER_09,T001-02,POOL,7470", FILE, 2));
    }

    /** Every registered type is reachable from the logs by its own code, and to nothing else. */
    @Test
    void everyRegisteredCodeParsesToItsOwnType() throws Exception {
        for (String code : CommandLine.TRIP_TYPES.codes()) {
            assertEquals(code, parser.parse("D1,T1," + code + ",100", FILE, 1).type().code());
        }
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

    @Test
    void aZeroFareIsAccepted() throws Exception {
        assertEquals(0, parser.parse("DRIVER_01,T1,STANDARD,0", FILE, 1).farePesewas());
    }
}
