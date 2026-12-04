package com.amalitech.odo.report;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.amalitech.odo.settlement.SettlementResult;
import com.amalitech.odo.settlement.SettlementStats;

/** The report is a contract with finance: exact labels, order and line structure. */
class ReportPrinterTest {

    @Test
    void printsTheOriginalReportFormat() {
        SettlementResult r = new SettlementResult(
                Map.of("DRIVER_02", 1600L, "DRIVER_01", 800L), 2500, Set.of("note 1", "note 2"),
                SettlementStats.empty());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ReportPrinter.print(r, new PrintStream(bytes, true, StandardCharsets.UTF_8));

        String nl = System.lineSeparator();
        assertEquals("Earnings per driver (pesewas):" + nl
                + "  DRIVER_01: 800" + nl
                + "  DRIVER_02: 1600" + nl
                + "Pool fares collected: 2500 (2 pool trips)" + nl
                + "Total paid to drivers: 2400" + nl,
                bytes.toString(StandardCharsets.UTF_8));
    }
}
