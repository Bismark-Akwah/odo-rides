package com.amalitech.odo.parsing;

import java.nio.file.Path;

/** One line of a trip log that is not a valid {@code DRIVER,TRIP_ID,TYPE,FARE} record. */
public final class MalformedRecordException extends Exception {
    private static final long serialVersionUID = 1L;

    public MalformedRecordException(Path file, int lineNo, String reason) {
        super(file + " line " + lineNo + ": " + reason);
    }
}
