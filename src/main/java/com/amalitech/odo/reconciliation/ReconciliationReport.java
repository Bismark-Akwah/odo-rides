package com.amalitech.odo.reconciliation;

import java.util.List;
import java.util.Optional;

/**
 * The outcome of every reconciliation check on one settlement result.
 *
 * @param checks every check that was run, in order
 */
public record ReconciliationReport(List<Check> checks) {

    /**
     * One check.
     *
     * @param description what must be true, in words finance can read
     * @param passed      whether it held
     * @param detail      the figures behind the verdict
     */
    public record Check(String description, boolean passed, String detail) {
    }

    public ReconciliationReport {
        checks = List.copyOf(checks);
    }

    public boolean passed() {
        return checks.stream().allMatch(Check::passed);
    }

    public Optional<Check> firstFailure() {
        return checks.stream().filter(c -> !c.passed()).findFirst();
    }
}
