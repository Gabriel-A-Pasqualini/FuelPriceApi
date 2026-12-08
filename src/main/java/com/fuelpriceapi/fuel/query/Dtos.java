package com.fuelpriceapi.fuel.query;

import com.fuelpriceapi.fuel.domain.Freshness;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Response models of the /api/v1 endpoints. */
public final class Dtos {
    private Dtos() {}

    public static final String PRICE_SOURCE =
            "ANP - Levantamento de Preços de Combustíveis (pesquisa semanal amostral)";
    public static final String REGISTRY_SOURCE = "ANP - Cadastro de revendedores (revendedoresapi.anp.gov.br)";

    public record Fuel(String code, String name, String unit) {}

    public record Location(double latitude, double longitude, String validation, String accuracy,
                           LocalDate obtainedOn, String source) {}

    /** A single observed price. Never an average and never a real-time confirmation. */
    public record Price(String fuel, String fuelName, BigDecimal price, String unit, LocalDate collectedOn,
                        long ageDays, Freshness freshness, String source) {}

    public record Station(long id, String cnpj, String legalName, String tradeName, String brand,
                          String street, String addressNumber, String complement, String neighborhood,
                          String city, String state, String postalCode, Location location) {}

    /** Station + its latest observed price for the requested fuel (null when none within maxAgeDays). */
    public record StationPrice(Station station, Price price, Double distanceKm, String distanceKind) {}

    public record StationDetail(Station station, List<String> registeredProducts, String registrationStatus,
                                List<Price> latestPrices, Double distanceKm, String distanceKind,
                                String registrySource) {}

    public record Page<T>(List<T> items, int page, int size, long total) {}

    public record HistoryPoint(LocalDate periodStart, BigDecimal min, BigDecimal avg, BigDecimal max,
                               int observations, int stations) {}

    public record History(String state, String city, String fuel, String granularity, List<HistoryPoint> points,
                          String source, String note) {}

    public record City(String state, String city, long registeredStations, long stationsWithCoordinates,
                       long stationsWithRecentPrice, LocalDate lastCollectedOn) {}

    public record CitySummary(String state, String city, String fuel, int maxAgeDays,
                              BigDecimal minPrice, BigDecimal maxPrice, BigDecimal avgPrice,
                              long stationsSampled, long stationsRegistered, Double coveragePercent,
                              LocalDate periodFrom, LocalDate periodTo, String source, String note) {}

    public record ImportStatus(String running, List<Batch> batches, Totals totals) {}

    public record Batch(long id, String source, String sourceUrl, String fileName, String fileHash, String status,
                        Instant startedAt, Instant finishedAt, int read, int imported, int updated, int ignored,
                        int failed, int unmatched, String errorMessage) {}

    public record Totals(long stations, long stationsWithCoordinates, long stationsWithPrices, long priceObservations,
                         long unmatchedOpen, LocalDate latestCollectedOn, LocalDate earliestCollectedOn) {}

    public record Unmatched(String cnpj, String resellerName, String city, String state, long observations,
                            LocalDate lastCollectedOn) {}
}
