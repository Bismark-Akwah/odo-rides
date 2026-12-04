package com.amalitech.odo.report;

import java.io.PrintStream;

import com.amalitech.odo.settlement.SettlementResult;

/**
 * Prints the settlement report in exactly the format the original program used. Finance reads
 * this output, so it is a contract: labels, order and numbers must not change by accident.
 */
public final class ReportPrinter {

    private ReportPrinter() {
    }

    public static void print(SettlementResult result, PrintStream out) {
        out.println("Earnings per driver (pesewas):");
        result.driverTotals().forEach((driver, pesewas) -> out.println("  " + driver + ": " + pesewas));
        out.println("Pool fares collected: " + result.poolFares() + " (" + result.poolNotes().size() + " pool trips)");
        out.println("Total paid to drivers: " + result.grandTotal());
    }
}
