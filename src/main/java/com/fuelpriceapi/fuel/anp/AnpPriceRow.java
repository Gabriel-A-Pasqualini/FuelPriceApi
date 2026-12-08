package com.fuelpriceapi.fuel.anp;

import com.fuelpriceapi.fuel.domain.FuelType;
import java.math.BigDecimal;
import java.time.LocalDate;

/** One valid line of an ANP price CSV, already normalized. */
public record AnpPriceRow(
        long line,
        String state, String city, String resellerName, String cnpj,
        String street, String addressNumber, String complement, String neighborhood, String postalCode,
        FuelType fuelType, LocalDate collectedOn, BigDecimal salePrice, String unit, String brand) {}
