package com.fuelpriceapi.fuel.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * Fuel types published in the ANP price survey. Ids and codes match table fuel_type (V2 migration).
 * The ANP product names are the exact values of column "Produto" in the price CSV files.
 */
public enum FuelType {
    GASOLINE(1, "gasoline", "Gasolina comum", "GASOLINA", "R$/L"),
    GASOLINE_ADDITIVE(2, "gasoline_additive", "Gasolina aditivada", "GASOLINA ADITIVADA", "R$/L"),
    ETHANOL(3, "ethanol", "Etanol", "ETANOL", "R$/L"),
    DIESEL_S10(4, "diesel_s10", "Diesel S10", "DIESEL S10", "R$/L"),
    DIESEL_S500(5, "diesel_s500", "Diesel S500", "DIESEL", "R$/L"),
    CNG(6, "cng", "GNV", "GNV", "R$/m³");

    private final int id;
    private final String code;
    private final String displayName;
    private final String anpProductName;
    private final String unit;

    FuelType(int id, String code, String displayName, String anpProductName, String unit) {
        this.id = id;
        this.code = code;
        this.displayName = displayName;
        this.anpProductName = anpProductName;
        this.unit = unit;
    }

    public int id() { return id; }
    public String code() { return code; }
    public String displayName() { return displayName; }
    public String anpProductName() { return anpProductName; }
    public String unit() { return unit; }

    /** Maps the "Produto" column of the ANP price CSV. Unknown products return empty. */
    public static Optional<FuelType> fromAnpProduct(String product) {
        if (product == null) return Optional.empty();
        String normalized = Text.normalizeKey(product);
        return Arrays.stream(values())
                .filter(f -> f.anpProductName.equals(normalized))
                .findFirst();
    }

    /** Accepts API codes (gasoline, diesel_s10...) and a few Portuguese aliases. */
    public static Optional<FuelType> fromCode(String code) {
        if (code == null || code.isBlank()) return Optional.empty();
        String c = Text.normalizeKey(code).toLowerCase().replace(' ', '_').replace('-', '_');
        return Arrays.stream(values())
                .filter(f -> f.code.equals(c) || f.name().equalsIgnoreCase(c))
                .findFirst()
                .or(() -> switch (c) {
                    case "gasolina", "gasolina_comum" -> Optional.of(GASOLINE);
                    case "gasolina_aditivada" -> Optional.of(GASOLINE_ADDITIVE);
                    case "etanol", "alcool" -> Optional.of(ETHANOL);
                    case "diesel", "diesel_s500" -> Optional.of(DIESEL_S500);
                    case "gnv" -> Optional.of(CNG);
                    default -> Optional.empty();
                });
    }

    public static FuelType byId(int id) {
        return Arrays.stream(values()).filter(f -> f.id == id).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown fuel type id " + id));
    }
}
