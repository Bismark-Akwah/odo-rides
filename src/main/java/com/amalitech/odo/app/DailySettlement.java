package com.amalitech.odo.app;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Objects;

import com.amalitech.odo.domain.TripTypeRegistry;
import com.amalitech.odo.parsing.TripLogParser;
import com.amalitech.odo.reconciliation.Reconciliation;
import com.amalitech.odo.reconciliation.ReconciliationReport;
import com.amalitech.odo.reconciliation.ReconciliationReport.Check;
import com.amalitech.odo.reconciliation.SummaryWriter;
import com.amalitech.odo.report.ReportPrinter;
import com.amalitech.odo.settlement.SettlementException;
import com.amalitech.odo.settlement.SettlementJob;
import com.amalitech.odo.settlement.SettlementResult;

/**
 * One day's settlement, from trip logs to payout report: settle, reconcile, write the summary
 * for finance, and only if every check passed print the report.
 */
public final class DailySettlement {

    /** Threads used by a normal run, as in the original program. */
    public static final int RUN_THREADS = 8;

    private final TripLogDirectory logs;
    private final TripTypeRegistry tripTypes;
    private final Path summaryFile;
    private final PrintStream out;
    private final PrintStream err;
    private final Clock clock;

    public DailySettlement(TripLogDirectory logs, TripTypeRegistry tripTypes, Path summaryFile,
                           PrintStream out, PrintStream err, Clock clock) {
        this.logs = Objects.requireNonNull(logs, "logs");
        this.tripTypes = Objects.requireNonNull(tripTypes, "tripTypes");
        this.summaryFile = Objects.requireNonNull(summaryFile, "summaryFile");
        this.out = Objects.requireNonNull(out, "out");
        this.err = Objects.requireNonNull(err, "err");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Settles every log on the given number of threads. Returns the complete result or throws; never a partial one. */
    public SettlementResult settle(int threads) throws SettlementException, InterruptedException {
        List<Path> files;
        try {
            files = logs.list();
        } catch (IOException e) {
            throw new SettlementException("cannot list trip logs in " + logs.path() + ": " + e, e);
        }
        return new SettlementJob(logs::open, new TripLogParser(tripTypes)).run(files, threads);
    }

    /**
     * The full run. Any failure, of any kind, leaves an ABORTED summary, so an earlier day's
     * SETTLED summary can never be mistaken for today's.
     */
    public void run() throws SettlementException, InterruptedException {
        SettlementResult result;
        try {
            result = settle(RUN_THREADS);
        } catch (Exception e) {
            String reason = e instanceof SettlementException ? e.getMessage() : e.toString();
            try {
                SummaryWriter.write(summaryFile, SummaryWriter.formatAborted(logs.path(), reason, clock.instant()));
            } catch (IOException io) {
                err.println("could not write " + summaryFile + ": " + io);
            }
            throw e;
        }
        ReconciliationReport checks = Reconciliation.check(result);
        try {
            SummaryWriter.write(summaryFile, SummaryWriter.format(logs.path(), result, checks, clock.instant()));
        } catch (IOException e) {
            throw new SettlementException("could not write " + summaryFile + " (" + e
                    + "); without the reconciliation summary the payout is not confirmed", e);
        }
        if (!checks.passed()) {
            Check failed = checks.firstFailure().orElseThrow();
            throw new SettlementException("reconciliation check failed: " + failed.description()
                    + " (" + failed.detail() + "); see " + summaryFile, null);
        }
        ReportPrinter.print(result, out);
    }
}
