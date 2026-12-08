package com.fuelpriceapi.fuel.domain;

import java.util.Optional;

/** CNPJ handling. Always kept as a 14 character string so leading zeros are never lost. */
public final class Cnpj {
    private Cnpj() {}

    /**
     * Strips punctuation and spaces (the price CSV uses " 01.492.748/0003-83").
     * Values with 12 or 13 digits are left-padded, because spreadsheets that treated the
     * CNPJ as a number drop leading zeros. Anything else is rejected.
     */
    public static Optional<String> normalize(String raw) {
        if (raw == null) return Optional.empty();
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 14) return Optional.of(digits);
        if (digits.length() >= 12 && digits.length() < 14) {
            return Optional.of("0".repeat(14 - digits.length()) + digits);
        }
        return Optional.empty();
    }

    public static String format(String cnpj) {
        if (cnpj == null || cnpj.length() != 14) return cnpj;
        return cnpj.substring(0, 2) + "." + cnpj.substring(2, 5) + "." + cnpj.substring(5, 8) + "/"
                + cnpj.substring(8, 12) + "-" + cnpj.substring(12);
    }
}
