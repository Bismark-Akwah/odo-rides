package com.amalitech.odo.parsing;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import com.amalitech.odo.domain.PoolTrip;
import com.amalitech.odo.domain.StandardTrip;
import com.amalitech.odo.domain.Trip;

/**
 * Turns one log line, {@code DRIVER,TRIP_ID,TYPE,FARE}, into a {@link Trip}, or rejects it.
 *
 * <p>Nothing is ever skipped: a line that cannot be fully understood throws
 * {@link MalformedRecordException} naming the file, the line and the reason.
 *
 * <p>Stateless, so one instance is safe to share between threads.
 */
public final class TripLogParser {

    @FunctionalInterface
    private interface TripFactory {
        Trip create(String driverId, String tripId, long farePesewas);
    }

    /**
     * The type codes that may appear in the TYPE column. This is the one place the text in the
     * logs is tied to a trip kind. The compiler cannot check a text-to-type mapping, so
     * {@code TripLogParserTest} checks that every permitted {@link Trip} kind is reachable from here.
     */
    private static final Map<String, TripFactory> TYPES = Map.of(
            "STANDARD", StandardTrip::new,
            "POOL", PoolTrip::new);

    /** The type codes this parser accepts. */
    public static Set<String> supportedTypeCodes() {
        return TYPES.keySet();
    }

    public Trip parse(String line, Path file, int lineNo) throws MalformedRecordException {
        if (line.isBlank()) throw new MalformedRecordException(file, lineNo, "blank line");
        String[] p = line.split(",", -1);   // -1 keeps trailing empty fields, so "a,b,c,d," is caught
        if (p.length != 4) {
            throw new MalformedRecordException(file, lineNo,
                    "expected 4 fields DRIVER,TRIP_ID,TYPE,FARE but found " + p.length + ": '" + line + "'");
        }
        String driverId = p[0];
        String tripId = p[1];
        String type = p[2];
        if (driverId.isEmpty()) throw new MalformedRecordException(file, lineNo, "empty driver id");
        if (tripId.isEmpty()) throw new MalformedRecordException(file, lineNo, "empty trip id");
        long fare;
        try {
            fare = Long.parseLong(p[3]);
        } catch (NumberFormatException e) {
            throw new MalformedRecordException(file, lineNo, "fare is not a whole number of pesewas: '" + p[3] + "'");
        }
        if (fare < 0) throw new MalformedRecordException(file, lineNo, "negative fare " + fare);
        TripFactory factory = TYPES.get(type);
        if (factory == null) throw new MalformedRecordException(file, lineNo, "unknown trip type '" + type + "'");
        return factory.create(driverId, tripId, fare);
    }
}
