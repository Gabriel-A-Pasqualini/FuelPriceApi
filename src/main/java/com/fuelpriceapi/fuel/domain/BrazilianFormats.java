package com.fuelpriceapi.fuel.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;

/** Parsing of the number and date formats used in ANP files ("5,89", "1.234,567", "04/11/2026"). */
public final class BrazilianFormats {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu")
            .withResolverStyle(ResolverStyle.STRICT);

    private BrazilianFormats() {}

    /** Returns null for blank input. Throws IllegalArgumentException for malformed values. */
    public static BigDecimal parseDecimal(String raw) {
        if (raw == null) return null;
        String v = raw.replace("R$", "").replace(" ", "").trim();
        if (v.isEmpty()) return null;
        if (!v.matches("-?\\d{1,3}(\\.\\d{3})*(,\\d+)?|-?\\d+(,\\d+)?")) {
            throw new IllegalArgumentException("Invalid Brazilian decimal: '" + raw + "'");
        }
        return new BigDecimal(v.replace(".", "").replace(',', '.'));
    }

    public static LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("Empty date");
        try {
            return LocalDate.parse(raw.trim(), DATE);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Invalid date (expected dd/MM/yyyy): '" + raw + "'", e);
        }
    }

    public static LocalDate parseDateOrNull(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return parseDate(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
