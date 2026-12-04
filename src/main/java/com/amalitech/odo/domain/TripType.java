package com.amalitech.odo.domain;

/**
 * One kind of trip and its settlement rules. Each kind (standard, pool, and deliveries next) is
 * its own class implementing this interface, so the rules for one kind live in one place.
 *
 * <p><b>To add a trip type</b> (for example deliveries):
 * <ol>
 *   <li>write a class implementing {@code TripType}, normally in the {@code triptypes} package;
 *       the compiler will not accept it until it has a {@link #code()} and a {@link #settle} rule;</li>
 *   <li>add one instance of it to the list of trip types in {@code app.CommandLine}.</li>
 * </ol>
 * Nothing else changes: the parser, the settlement job and the reconciliation checks work with
 * any registered type. Two types with the same code are refused when the application starts, a
 * code that no type has registered still aborts the run, and the reconciliation checks still
 * catch a rule that pays a driver more than the fare or less than nothing.
 *
 * <p>Implementations must be stateless (they are shared between worker threads) and should be
 * records or otherwise have value equality.
 */
public interface TripType {

    /**
     * The exact text in the TYPE column of the logs, for example {@code STANDARD}. Also the label
     * for this kind in the reconciliation summary. Case-sensitive.
     */
    String code();

    /**
     * Works out what one trip of this kind pays the driver and adds to the pool report.
     *
     * @throws ArithmeticException if an amount does not fit in a long (never silently wraps)
     */
    TripShare settle(Trip trip);

    /**
     * {@code percent}% of a fare in whole pesewas, rounded down on each trip. This matches the
     * original program exactly ({@code fare * percent / 100} in integer arithmetic); changing the
     * rounding would change what drivers are paid.
     *
     * @throws ArithmeticException if {@code fare * percent} does not fit in a long
     */
    static long percentOf(long farePesewas, int percent) {
        return Math.multiplyExact(farePesewas, percent) / 100;
    }
}
