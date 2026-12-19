package me.thanhtnt2.tickrust.config;

import java.util.Locale;

public enum GovernorProfile {
    BALANCED(44.0, 38.0, 46.0, 48.0, 3),
    LOW_END(40.0, 34.0, 43.0, 47.0, 4),
    HIGH_END(46.0, 42.0, 48.0, 49.0, 2),
    CUSTOM(44.0, 38.0, 46.0, 48.0, 3);

    public static final GovernorProfile[] ALL = values();

    private final double targetMspt;
    private final double tier2StartMs;
    private final double tier3StartMs;
    private final double hardCapMs;
    private final int maxStride;

    GovernorProfile(double targetMspt, double tier2StartMs, double tier3StartMs, double hardCapMs, int maxStride) {
        this.targetMspt = targetMspt;
        this.tier2StartMs = tier2StartMs;
        this.tier3StartMs = tier3StartMs;
        this.hardCapMs = hardCapMs;
        this.maxStride = maxStride;
    }

    public double targetMspt() {
        return targetMspt;
    }

    public double tier2StartMs() {
        return tier2StartMs;
    }

    public double tier3StartMs() {
        return tier3StartMs;
    }

    public double hardCapMs() {
        return hardCapMs;
    }

    public int maxStride() {
        return maxStride;
    }

    public boolean isCustom() {
        return this == CUSTOM;
    }

    public static GovernorProfile parseOrDefault(String raw, GovernorProfile fallback) {
        if (raw == null) {
            return fallback;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        for (GovernorProfile p : ALL) {
            if (p.name().equals(norm)) {
                return p;
            }
        }
        return fallback;
    }
}
