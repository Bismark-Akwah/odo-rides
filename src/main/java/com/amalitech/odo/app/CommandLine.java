package com.amalitech.odo.app;

import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Objects;

import com.amalitech.odo.domain.TripTypeRegistry;
import com.amalitech.odo.harness.SampleDataGenerator;
import com.amalitech.odo.harness.StressHarness;
import com.amalitech.odo.settlement.SettlementException;
import com.amalitech.odo.triptypes.PoolTripType;
import com.amalitech.odo.triptypes.StandardTripType;

/**
 * Reads the command line and runs one command, wiring the application together:
 * <ul>
 *   <li>{@code run} (the default): settle the day and print the payout report;</li>
 *   <li>{@code stress [runs] [threads]}: the stress harness (default 200 runs on 16 threads);</li>
 *   <li>{@code generate}: rewrite the sample data.</li>
 * </ul>
 * As in the original program, any other first argument also means {@code run}.
 */
public final class CommandLine {

    /** Status returned when a settlement is aborted. */
    public static final int ABORTED = 1;

    /**
     * Every trip type Odo settles. To add one (deliveries are next), write its
     * {@link com.amalitech.odo.domain.TripType} and add it to this list; nothing else changes.
     */
    public static final TripTypeRegistry TRIP_TYPES = TripTypeRegistry.of(
            new StandardTripType(),
            new PoolTripType());

    private final Path dataDir;
    private final Path summaryFile;
    private final PrintStream out;
    private final PrintStream err;
    private final Clock clock;

    public CommandLine(Path dataDir, Path summaryFile, PrintStream out, PrintStream err, Clock clock) {
        this.dataDir = Objects.requireNonNull(dataDir, "dataDir");
        this.summaryFile = Objects.requireNonNull(summaryFile, "summaryFile");
        this.out = Objects.requireNonNull(out, "out");
        this.err = Objects.requireNonNull(err, "err");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Runs the command and returns the process exit status: 0 on success, {@link #ABORTED} if
     * the settlement was aborted. Any other failure is thrown, as the original program did.
     */
    public int run(String[] args) throws Exception {
        String cmd = args.length > 0 ? args[0] : "run";
        TripLogDirectory logs = new TripLogDirectory(dataDir);
        DailySettlement settlement = new DailySettlement(logs, TRIP_TYPES, summaryFile, out, err, clock);
        switch (cmd) {
            case "generate" -> new SampleDataGenerator(dataDir, out).generate();
            case "stress" -> new StressHarness(logs, settlement::settle, out).stress(
                    args.length > 1 ? Integer.parseInt(args[1]) : 200,
                    args.length > 2 ? Integer.parseInt(args[2]) : 16);
            default -> {
                try {
                    settlement.run();
                } catch (SettlementException e) {
                    err.println("SETTLEMENT ABORTED, no payout figures produced: " + e.getMessage());
                    return ABORTED;
                }
            }
        }
        return 0;
    }
}
