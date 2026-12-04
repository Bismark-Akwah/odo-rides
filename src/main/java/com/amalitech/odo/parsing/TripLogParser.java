package com.amalitech.odo.parsing;

import java.nio.file.Path;
import java.util.Objects;

import com.amalitech.odo.domain.Trip;
import com.amalitech.odo.domain.TripType;
import com.amalitech.odo.domain.TripTypeRegistry;

/**
 * Turns one log line, {@code DRIVER,TRIP_ID,TYPE,FARE}, into a {@link Trip}, or rejects it.
 *
 * <p>Nothing is ever skipped: a line that cannot be fully understood throws
 * {@link MalformedRecordException} naming the file, the line and the reason.
 *
 * <p>The TYPE column must be the exact code of a registered {@link TripType}; the parser itself
 * knows no trip types, so adding one does not change it.
 *
 * <p>Holds no mutable state, so one instance is safe to share between threads.
 */
public final class TripLogParser {

    private final TripTypeRegistry tripTypes;

    public TripLogParser(TripTypeRegistry tripTypes) {
        this.tripTypes = Objects.requireNonNull(tripTypes, "tripTypes");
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
        TripType tripType = tripTypes.find(type).orElseThrow(
                () -> new MalformedRecordException(file, lineNo, "unknown trip type '" + type + "'"));
        return new Trip(driverId, tripId, tripType, fare);
    }
}
