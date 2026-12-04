package com.amalitech.odo.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The trip types the application settles, looked up by the code in the logs. Built once at
 * startup and never changed afterwards, so one instance is safe to share between threads.
 *
 * <p>Refuses, at startup, anything that would make the TYPE column ambiguous: two types with the
 * same code, or a code that is empty or contains a comma or whitespace.
 */
public final class TripTypeRegistry {

    private final Map<String, TripType> byCode;

    private TripTypeRegistry(Map<String, TripType> byCode) {
        this.byCode = Collections.unmodifiableMap(byCode);
    }

    public static TripTypeRegistry of(TripType... types) {
        return of(List.of(types));
    }

    /** @throws IllegalArgumentException if a code is invalid or used twice */
    public static TripTypeRegistry of(List<? extends TripType> types) {
        Map<String, TripType> byCode = new LinkedHashMap<>();
        for (TripType type : types) {
            String code = Objects.requireNonNull(type, "trip type").code();
            if (code == null || code.isEmpty() || code.contains(",")
                    || code.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException("invalid trip type code '" + code + "' for " + type);
            }
            TripType earlier = byCode.putIfAbsent(code, type);
            if (earlier != null) {
                throw new IllegalArgumentException("trip type code '" + code + "' is registered twice: "
                        + earlier + " and " + type);
            }
        }
        return new TripTypeRegistry(byCode);
    }

    /** The type registered for this exact (case-sensitive) code, if any. */
    public Optional<TripType> find(String code) {
        return Optional.ofNullable(byCode.get(code));
    }

    /** Every registered code, in registration order. */
    public Set<String> codes() {
        return byCode.keySet();
    }
}
