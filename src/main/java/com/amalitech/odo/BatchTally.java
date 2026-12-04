package com.amalitech.odo;

import java.nio.file.Paths;
import java.time.Clock;

import com.amalitech.odo.app.CommandLine;

/**
 * Odo Rides: daily driver settlement. The process entry point and nothing else: it supplies the
 * real folders, streams and clock to {@link CommandLine} and turns the result into the process
 * exit status. Usage: {@code BatchTally [run | stress [runs] [threads] | generate]}.
 */
public final class BatchTally {

    private BatchTally() {
    }

    public static void main(String[] args) throws Exception {
        int status = new CommandLine(Paths.get("data"), Paths.get("settlement-summary.txt"),
                System.out, System.err, Clock.systemUTC()).run(args);
        if (status != 0) System.exit(status);
    }
}
