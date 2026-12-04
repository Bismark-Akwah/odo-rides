package com.amalitech.odo.settlement;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.amalitech.odo.domain.Trip;
import com.amalitech.odo.parsing.MalformedRecordException;
import com.amalitech.odo.parsing.TripLogParser;

/**
 * Settles a day's trip logs: every file is read and tallied in parallel, then the per-file
 * tallies are merged on the calling thread.
 *
 * <p>Concurrency design: workers share <b>no</b> mutable state. Each worker builds its own
 * {@link FileTally} and returns it through a {@link Future}; the calling thread merges them in
 * file order. There is nothing to race on, so no locks are needed, and the reading and parsing
 * (the actual work) still runs fully in parallel.
 *
 * <p>Failure design: a file is counted completely or the whole run fails. Any read error,
 * invalid record, worker failure or timeout ends in a {@link SettlementException}; no partial
 * result is ever returned.
 */
public final class SettlementJob {

    /** How long a whole run may take before it is abandoned (the original program's limit). */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    /** After a failure, how long to wait for cancelled workers to finish closing their files. */
    static final Duration WORKER_STOP_GRACE = Duration.ofSeconds(10);

    /** Opens one log file. Callers can count or wrap readers; the job always closes them. */
    @FunctionalInterface
    public interface LogOpener {
        BufferedReader open(Path file) throws IOException;
    }

    private final LogOpener opener;
    private final TripLogParser parser;
    private final SettlementPolicy policy;
    private final Duration timeout;

    public SettlementJob(LogOpener opener) {
        this(opener, new TripLogParser(), new SettlementPolicy(), DEFAULT_TIMEOUT);
    }

    public SettlementJob(LogOpener opener, TripLogParser parser, SettlementPolicy policy, Duration timeout) {
        this.opener = Objects.requireNonNull(opener, "opener");
        this.parser = Objects.requireNonNull(parser, "parser");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
    }

    public SettlementResult run(List<Path> files, int threads) throws SettlementException, InterruptedException {
        FileTally merged = new FileTally();     // confined to this (the calling) thread
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<FileTally>> futures = new ArrayList<>();
            for (Path f : files) futures.add(pool.submit(() -> settleFile(f)));
            long deadline = System.nanoTime() + timeout.toNanos();
            for (int i = 0; i < files.size(); i++) {         // merge in file order: deterministic
                Path f = files.get(i);
                FileTally fileTally;
                try {
                    // waits for this file; re-throws its failure; one deadline across all files
                    fileTally = futures.get(i).get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                } catch (ExecutionException e) {
                    throw new SettlementException(describe(f, e.getCause()), e.getCause());
                } catch (TimeoutException e) {
                    throw new SettlementException("not finished within " + timeout.toMillis()
                            + " ms (still waiting on " + f + ")", e);
                }
                try {
                    merged.addAll(fileTally);
                } catch (ArithmeticException e) {
                    throw new SettlementException("totals overflow while adding " + f, e);
                }
            }
        } finally {
            pool.shutdownNow();     // on failure, cancel what's left (on success, all tasks are done)
            awaitWorkers(pool);     // never return while a worker could still hold a file open
        }
        return merged.toResult(files.size());
    }

    /**
     * shutdownNow() only asks running workers to stop; it does not wait for them. Wait (bounded,
     * so a read that is truly stuck cannot hang the job after it has already failed) until they
     * have finished and closed their readers.
     */
    private static void awaitWorkers(ExecutorService pool) {
        try {
            pool.awaitTermination(WORKER_STOP_GRACE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();     // keep the interrupt for our caller
        }
    }

    /** Reads one file into its own tally. Runs on a worker thread and touches no shared state. */
    FileTally settleFile(Path f) throws IOException, MalformedRecordException {
        FileTally tally = new FileTally();
        try (BufferedReader r = opener.open(f)) {    // closed on every path, including exceptions
            String line;
            int lineNo = 0;
            while ((line = r.readLine()) != null) {
                lineNo++;
                tally.lineRead();                     // counted before parsing, for reconciliation
                Trip trip = parser.parse(line, f, lineNo);
                try {
                    tally.add(policy.settle(trip));
                } catch (ArithmeticException e) {
                    throw new MalformedRecordException(f, lineNo, "amount overflows: fare " + trip.farePesewas());
                }
            }
        }
        tally.fileSettled();
        return tally;
    }

    private static String describe(Path f, Throwable cause) {
        if (cause instanceof MalformedRecordException) return cause.getMessage();
        if (cause instanceof IOException) return "could not read " + f + ": " + cause.getMessage();
        return f + ": " + cause;
    }
}
