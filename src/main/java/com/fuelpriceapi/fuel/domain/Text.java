package com.fuelpriceapi.fuel.domain;

import java.text.Normalizer;
import java.util.Locale;

public final class Text {
    private Text() {}

    /** Upper case, no accents, single spaces. Matches how ANP writes municipalities and products. */
    public static String normalizeKey(String value) {
        if (value == null) return null;
        String noAccents = Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return noAccents.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    public static String blankToNull(String value) {
        if (value == null) return null;
        String t = value.trim().replaceAll("\\s+", " ");
        return t.isEmpty() ? null : t;
    }
}
