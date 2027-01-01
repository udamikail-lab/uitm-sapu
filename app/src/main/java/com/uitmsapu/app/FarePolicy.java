package com.uitmsapu.app;

final class FarePolicy {
    static double suggestedFare(double km, double minutes, boolean motorcycle) {
        double multiplier = motorcycle ? 0.8 : 1.0;
        double minimum = motorcycle ? 4.0 : 5.0;
        return Math.max(minimum, Math.ceil((km + minutes) * 0.45 * multiplier * 2) / 2.0);
    }
    private FarePolicy() {}
}
