package com.amalitech.odo.reconciliation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;

import com.amalitech.odo.reconciliation.ReconciliationReport.Check;
import com.amalitech.odo.settlement.SettlementResult;
import com.amalitech.odo.settlement.SettlementStats;
import com.amalitech.odo.settlement.SettlementStats.TypeTotals;

/**
 * Writes {@code settlement-summary.txt}: control totals and check results for finance, kept
 * separate from the payout report so that report stays exactly as it was.
 *
 * <p>Amounts are plain pesewas with no thousands separators, so they can be compared directly
 * with the report and pasted into a spreadsheet without locale surprises.
 */
public final class SummaryWriter {

    private static final String NL = System.lineSeparator();

    private SummaryWriter() {
    }

    /** The summary for a run that produced a result: SETTLED if every check passed, otherwise ABORTED. */
    public static String format(Path input, SettlementResult result, ReconciliationReport checks, Instant generated) {
        SettlementStats s = result.stats();
        StringBuilder out = new StringBuilder();
        out.append("Odo Rides settlement summary").append(NL);
        out.append("Status:    ").append(checks.passed() ? "SETTLED" : "ABORTED (a reconciliation check failed)").append(NL);
        out.append("Generated: ").append(generated.truncatedTo(ChronoUnit.SECONDS)).append(NL);
        out.append("Input:     ").append(input).append(" (").append(s.filesListed()).append(" files listed, ")
                .append(s.filesSettled()).append(" settled, ").append(s.linesRead()).append(" lines read)").append(NL);
        if (!checks.passed()) {
            out.append(NL).append("DO NOT PAY FROM THIS RUN. See the failed check below.").append(NL);
        }

        out.append(NL).append(String.format(Locale.ROOT, "%-20s %10s %20s %22s", "Trips by type", "trips", "fares (pesewas)",
                "driver pay (pesewas)")).append(NL);
        for (Map.Entry<String, TypeTotals> e : s.byType().entrySet()) {
            TypeTotals t = e.getValue();
            out.append(String.format(Locale.ROOT, "  %-18s %10d %20d %22d", e.getKey(), t.trips(), t.fares(), t.driverPay())).append(NL);
        }
        out.append(String.format(Locale.ROOT, "  %-18s %10d %20d %22d", "TOTAL", s.tripsSettled(), s.grossFares(),
                s.totalDriverPay())).append(NL);

        out.append(NL).append("Control totals (pesewas)").append(NL);
        out.append(String.format(Locale.ROOT, "  %-26s %20d", "Gross fares collected", s.grossFares())).append(NL);
        out.append(String.format(Locale.ROOT, "  %-26s %20d", "Paid to drivers", s.totalDriverPay())).append(NL);
        out.append(String.format(Locale.ROOT, "  %-26s %20d", "Retained by Odo", s.grossFares() - s.totalDriverPay())).append(NL);
        out.append(String.format(Locale.ROOT, "  %-26s %20d", "Pool fares collected", result.poolFares())).append(NL);

        out.append(NL).append(String.format(Locale.ROOT, "%-20s %10s %20s", "Drivers", "trips", "earnings (pesewas)")).append(NL);
        for (Map.Entry<String, Long> e : result.driverTotals().entrySet()) {
            long trips = s.tripsByDriver().getOrDefault(e.getKey(), 0L);
            out.append(String.format(Locale.ROOT, "  %-18s %10d %20d", e.getKey(), trips, e.getValue())).append(NL);
        }

        out.append(NL).append("Checks").append(NL);
        for (Check c : checks.checks()) {
            out.append(String.format(Locale.ROOT, "  %-6s %s (%s)", c.passed() ? "[OK]" : "[FAIL]", c.description(), c.detail()))
                    .append(NL);
        }
        return out.toString();
    }

    /** The summary for a run that failed before producing any result. */
    public static String formatAborted(Path input, String reason, Instant generated) {
        return "Odo Rides settlement summary" + NL
                + "Status:    ABORTED" + NL
                + "Generated: " + generated.truncatedTo(ChronoUnit.SECONDS) + NL
                + "Input:     " + input + NL
                + "Reason:    " + reason + NL
                + NL
                + "No payout figures were produced. Do not pay from any earlier summary or report." + NL;
    }

    /** Moves a file; {@code Files::move} in production, replaceable in tests. */
    @FunctionalInterface
    interface FileMover {
        void move(Path source, Path target, CopyOption... options) throws IOException;
    }

    /**
     * Writes the summary so that a reader never sees a half-written file: the text goes to a
     * temporary file next to the target, which is then moved into place in one step. On a file
     * system that cannot move atomically, it falls back to an ordinary move.
     */
    public static void write(Path target, String content) throws IOException {
        write(target, content, Files::move);
    }

    /** {@link #write(Path, String)} with the move step supplied, so tests can simulate a file system without atomic moves. */
    static void write(Path target, String content, FileMover mover) throws IOException {
        Path dir = target.toAbsolutePath().getParent();
        Path tmp = Files.createTempFile(dir, target.getFileName().toString(), ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            try {
                mover.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                mover.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
