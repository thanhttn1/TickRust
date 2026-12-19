package me.thanhtnt2.tickrust.config;

import java.util.Locale;

public enum TickRustLogLevel {
    NORMAL,
    DEBUG,
    VERBOSE;

    public static final TickRustLogLevel[] ALL = values();

    public static TickRustLogLevel parse(String raw) {
        if (raw == null) {
            return null;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        for (TickRustLogLevel level : ALL) {
            if (level.name().equals(norm)) {
                return level;
            }
        }
        return null;
    }

    public static TickRustLogLevel parseOrDefault(String raw, TickRustLogLevel fallback) {
        TickRustLogLevel parsed = parse(raw);
        return parsed != null ? parsed : fallback;
    }
}
