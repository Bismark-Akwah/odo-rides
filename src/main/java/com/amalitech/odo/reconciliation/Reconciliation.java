package com.amalitech.odo.reconciliation;

import java.util.ArrayList;
import java.util.List;

import com.amalitech.odo.reconciliation.ReconciliationReport.Check;
import com.amalitech.odo.settlement.SettlementResult;
import com.amalitech.odo.settlement.SettlementStats;
import com.amalitech.odo.settlement.SettlementStats.TypeTotals;

/**
 * Checks that a settlement result is internally consistent before anyone is paid from it.
 *
 * <p>This is the automated version of the finance team's manual spot-checks. Every check
 * compares two figures that were counted separately (for example lines read against trips
 * settled, or the per-driver totals against driver pay accumulated trip by trip), so a check can
 * genuinely fail if a future change drops, duplicates or mis-prices a trip. A check that could
 * never fail by construction would only give false comfort, so none is included.
 */
public final class Reconciliation {

    private Reconciliation() {
    }

    public static ReconciliationReport check(SettlementResult result) {
        SettlementStats s = result.stats();
        List<Check> checks = new ArrayList<>();

        checks.add(new Check("every listed file was settled",
                s.filesSettled() == s.filesListed(),
                s.filesSettled() + " of " + s.filesListed()));

        checks.add(new Check("every line read became exactly one settled trip",
                s.linesRead() == s.tripsSettled(),
                s.tripsSettled() + " trips from " + s.linesRead() + " lines"));

        long typeTrips = 0, typeFares = 0, typePay = 0;
        boolean typeOverflow = false;
        for (TypeTotals t : s.byType().values()) {
            try {
                typeTrips = Math.addExact(typeTrips, t.trips());
                typeFares = Math.addExact(typeFares, t.fares());
                typePay = Math.addExact(typePay, t.driverPay());
            } catch (ArithmeticException e) {
                typeOverflow = true;
            }
        }
        checks.add(new Check("trips, fares and driver pay by type add up to the totals",
                !typeOverflow && typeTrips == s.tripsSettled() && typeFares == s.grossFares()
                        && typePay == s.totalDriverPay(),
                "by type: " + typeTrips + " trips, " + typeFares + " fares, " + typePay + " driver pay; "
                        + "totals: " + s.tripsSettled() + " trips, " + s.grossFares() + " fares, "
                        + s.totalDriverPay() + " driver pay"));

        checks.add(new Check("no trip pays the driver more than its fare, or less than zero",
                s.shareViolations() == 0,
                s.shareViolations() == 0 ? "0 trips out of range"
                        : s.shareViolations() + " trips out of range, e.g. " + String.join("; ", s.shareViolationExamples())));

        Long grand = null;
        try {
            grand = result.grandTotal();
        } catch (ArithmeticException e) {
            // reported as a failed check below
        }
        long driverTrips = s.tripsByDriver().values().stream().mapToLong(Long::longValue).sum();
        checks.add(new Check("driver earnings add up to the total paid to drivers",
                grand != null && grand == s.totalDriverPay() && driverTrips == s.tripsSettled(),
                "per-driver earnings " + (grand == null ? "overflow" : grand) + ", paid trip by trip "
                        + s.totalDriverPay() + "; per-driver trips " + driverTrips + " of " + s.tripsSettled()));

        return new ReconciliationReport(checks);
    }
}
