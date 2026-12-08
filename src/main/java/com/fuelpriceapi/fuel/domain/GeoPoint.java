package com.fuelpriceapi.fuel.domain;

import java.util.Optional;

public record GeoPoint(double latitude, double longitude) {

    // Bounding box of Brazil with a small margin. Used to reject swapped, zero or garbage coordinates.
    private static final double MIN_LAT = -34.0, MAX_LAT = 5.5, MIN_LON = -74.5, MAX_LON = -28.5;

    public static Optional<GeoPoint> parse(String lat, String lon) {
        Double la = parseCoordinate(lat), lo = parseCoordinate(lon);
        if (la == null || lo == null) return Optional.empty();
        if (la == 0 && lo == 0) return Optional.empty();
        if (la < MIN_LAT || la > MAX_LAT || lo < MIN_LON || lo > MAX_LON) return Optional.empty();
        return Optional.of(new GeoPoint(la, lo));
    }

    private static Double parseCoordinate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            double v = Double.parseDouble(raw.trim().replace(',', '.'));
            return Double.isFinite(v) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
