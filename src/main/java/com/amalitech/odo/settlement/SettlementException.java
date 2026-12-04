package com.amalitech.odo.settlement;

/**
 * A settlement run that could not be completed correctly. Checked, so no caller can ignore it:
 * the one thing this job must never do is report totals built from partial data.
 */
public final class SettlementException extends Exception {
    private static final long serialVersionUID = 1L;

    public SettlementException(String message, Throwable cause) {
        super(message, cause);
    }
}
