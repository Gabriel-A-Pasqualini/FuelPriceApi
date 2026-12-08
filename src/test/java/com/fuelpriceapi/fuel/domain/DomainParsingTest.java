package com.fuelpriceapi.fuel.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DomainParsingTest {

    @Test
    void cnpjFromPriceCsvIsNormalizedToDigits() {
        assertThat(Cnpj.normalize(" 01.492.748/0003-83")).contains("01492748000383");
    }

    @Test
    void cnpjKeepsLeadingZeros() {
        assertThat(Cnpj.normalize("00404850000406")).contains("00404850000406");
        // a CNPJ that went through a numeric column lost its zeros: they are restored
        assertThat(Cnpj.normalize("404850000406")).contains("00404850000406");
        assertThat(Cnpj.format("00404850000406")).isEqualTo("00.404.850/0004-06");
    }

    @Test
    void invalidCnpjIsRejected() {
        assertThat(Cnpj.normalize("123.456.789-01")).isEmpty(); // CPF length
        assertThat(Cnpj.normalize("")).isEmpty();
        assertThat(Cnpj.normalize(null)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "5,89|5.89", "5,699|5.699", "7|7", "R$ 6,19|6.19", "1.234,56|1234.56", " 4,49 |4.49"})
    void brazilianDecimals(String raw, String expected) {
        assertThat(BrazilianFormats.parseDecimal(raw)).isEqualByComparingTo(new BigDecimal(expected));
    }

    @Test
    void blankDecimalIsNullAndGarbageFails() {
        assertThat(BrazilianFormats.parseDecimal("")).isNull();
        assertThatThrownBy(() -> BrazilianFormats.parseDecimal("5.89.1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BrazilianFormats.parseDecimal("abc")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void brazilianDates() {
        assertThat(BrazilianFormats.parseDate("04/11/2026")).isEqualTo(LocalDate.of(2026, 11, 4));
        assertThatThrownBy(() -> BrazilianFormats.parseDate("31/02/2026")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BrazilianFormats.parseDate("2026-11-04")).isInstanceOf(IllegalArgumentException.class);
        assertThat(BrazilianFormats.parseDateOrNull("")).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "GASOLINA,GASOLINE", "GASOLINA ADITIVADA,GASOLINE_ADDITIVE", "ETANOL,ETHANOL",
            "DIESEL S10,DIESEL_S10", "DIESEL,DIESEL_S500", "GNV,CNG", "' diesel  s10 ',DIESEL_S10"})
    void anpProductsMapToFuelTypes(String product, FuelType expected) {
        assertThat(FuelType.fromAnpProduct(product)).contains(expected);
    }

    @Test
    void unknownProductAndCodes() {
        assertThat(FuelType.fromAnpProduct("GLP")).isEmpty();
        assertThat(FuelType.fromCode("gasoline")).contains(FuelType.GASOLINE);
        assertThat(FuelType.fromCode("etanol")).contains(FuelType.ETHANOL);
        assertThat(FuelType.fromCode("DIESEL-S10")).contains(FuelType.DIESEL_S10);
        assertThat(FuelType.fromCode("kerosene")).isEmpty();
    }

    @Test
    void coordinatesOutsideBrazilOrZeroAreRejected() {
        assertThat(GeoPoint.parse("-22.7532655", "-47.3463283")).contains(new GeoPoint(-22.7532655, -47.3463283));
        assertThat(GeoPoint.parse("-22,75", "-47,34")).isPresent();
        assertThat(GeoPoint.parse("0", "0")).isEmpty();
        assertThat(GeoPoint.parse("-47.34", "-22.75")).isEmpty(); // swapped
        assertThat(GeoPoint.parse("", "-47.3")).isEmpty();
        assertThat(GeoPoint.parse("abc", "-47.3")).isEmpty();
    }

    @Test
    void textKeyRemovesAccents() {
        assertThat(Text.normalizeKey("  Santa Bárbara  d'Oeste ")).isEqualTo("SANTA BARBARA D'OESTE");
        assertThat(Text.normalizeKey("Sumaré")).isEqualTo("SUMARE");
    }
}
