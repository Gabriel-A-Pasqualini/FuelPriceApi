package com.fuelpriceapi.fuel.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fuelpriceapi.fuel.FuelProperties;
import com.fuelpriceapi.fuel.anp.AnpStation;
import com.fuelpriceapi.fuel.domain.FuelType;
import com.fuelpriceapi.fuel.domain.Freshness;
import com.fuelpriceapi.fuel.importing.ImportBatchRepository;
import com.fuelpriceapi.fuel.importing.ImportResult;
import com.fuelpriceapi.fuel.importing.ImportStats;
import com.fuelpriceapi.fuel.importing.PriceImportService;
import com.fuelpriceapi.fuel.importing.StationImportService;
import com.fuelpriceapi.fuel.importing.UnmatchedPriceResolver;
import com.fuelpriceapi.fuel.query.Dtos;
import com.fuelpriceapi.fuel.query.FuelQueryRepository;
import com.fuelpriceapi.fuel.query.FuelQueryRepository.Filter;
import com.fuelpriceapi.fuel.query.FuelQueryRepository.Sort;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"fuel.importing.on-startup=false", "fuel.importing.schedule.enabled=false"})
@Import(PostgisTestConfig.class)
class ImportPipelineIT {

    static final double AMERICANA_LAT = -22.739, AMERICANA_LON = -47.331;

    @Autowired StationImportService stations;
    @Autowired PriceImportService prices;
    @Autowired UnmatchedPriceResolver resolver;
    @Autowired ImportBatchRepository batches;
    @Autowired FuelQueryRepository query;
    @Autowired JdbcTemplate jdbc;
    @Autowired NamedParameterJdbcTemplate named;
    @Autowired FuelProperties properties;

    @TempDir Path tmp;

    @BeforeEach
    void cleanDatabase() {
        jdbc.execute("TRUNCATE fuel_price, unmatched_price, gas_station, import_batch RESTART IDENTITY CASCADE");
    }

    @Test
    void stationUpsertIsIdempotentAndKeepsCoordinates() throws IOException {
        ImportStats first = importStationFixture();
        assertThat(first.imported).isEqualTo(58);
        assertThat(count("SELECT count(*) FROM gas_station WHERE location IS NOT NULL")).isEqualTo(48);
        assertThat(jdbc.queryForObject("SELECT cnpj FROM gas_station WHERE cnpj LIKE '0%' LIMIT 1", String.class))
                .hasSize(14).startsWith("0");

        ImportStats second = importStationFixture();
        assertThat(second.imported).isZero();
        assertThat(second.updated).isZero();
        assertThat(second.ignored).isEqualTo(58);
        assertThat(count("SELECT count(*) FROM gas_station")).isEqualTo(58);
    }

    @Test
    void pricesWithoutRegistryAreKeptAndResolvedLater() throws IOException {
        ImportResult r = prices.importFile(copyFixture("a.csv"), "test", "a.csv");
        assertThat(r.status()).isEqualTo("SUCCEEDED");
        assertThat(r.read()).isEqualTo(141);
        assertThat(r.unmatched()).isEqualTo(141);
        assertThat(count("SELECT count(*) FROM fuel_price")).isZero();

        importStationFixture();
        int resolved = resolver.resolve();
        assertThat(resolved).isEqualTo(136); // all Americana rows
        assertThat(count("SELECT count(*) FROM fuel_price")).isEqualTo(136);
        // DF and Campinas stations are not in the fixture registry: still pending, not lost
        assertThat(query.unmatched(100)).extracting(Dtos.Unmatched::city).containsOnly("BRASILIA", "CAMPINAS");
    }

    @Test
    void importIsIdempotentAndHistoryIsPreserved() throws IOException {
        importStationFixture();
        ImportResult first = prices.importFile(copyFixture("a.csv"), "test", "a.csv");
        assertThat(first.imported()).isEqualTo(136);
        assertThat(first.unmatched()).isEqualTo(5);

        // identical bytes: skipped by hash
        ImportResult again = prices.importFile(copyFixture("b.csv"), "test", "b.csv");
        assertThat(again.status()).isEqualTo("SKIPPED");

        // same rows in a different file (different hash): nothing duplicated
        Path reordered = tmp.resolve("c.csv");
        List<String> lines = Files.readAllLines(copyFixture("tmp.csv"), StandardCharsets.UTF_8);
        List<String> body = lines.subList(1, lines.size()).reversed();
        Files.write(reordered, concat(lines.get(0), body), StandardCharsets.UTF_8);
        ImportResult reimport = prices.importFile(reordered, "test", "c.csv");
        assertThat(reimport.status()).isEqualTo("SUCCEEDED");
        assertThat(reimport.imported()).isZero();
        assertThat(reimport.updated()).isZero();
        assertThat(count("SELECT count(*) FROM fuel_price")).isEqualTo(136);

        // a newer collection of the same station/fuel is added; the old one stays
        String sample = lines.stream().filter(l -> l.contains(";SP;AMERICANA;") && l.contains(";GASOLINA;"))
                .findFirst().orElseThrow();
        String cnpj = com.fuelpriceapi.fuel.domain.Cnpj.normalize(sample.split(";")[4]).orElseThrow();
        String newer = sample.replaceFirst(";\\d{2}/\\d{2}/2026;", ";30/11/2026;").replaceFirst(";(\\d+,\\d+);;", ";9,99;;");
        Path next = tmp.resolve("d.csv");
        Files.write(next, List.of(lines.get(0), newer), StandardCharsets.UTF_8);
        ImportResult week = prices.importFile(next, "test", "d.csv");
        assertThat(week.imported()).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM fuel_price")).isEqualTo(137);
        long stationId = jdbc.queryForObject("SELECT id FROM gas_station WHERE cnpj = ?", Long.class, cnpj);
        List<Dtos.Price> history = query.stationHistory(stationId, FuelType.GASOLINE,
                java.time.LocalDate.of(2026, 1, 1), java.time.LocalDate.of(2026, 12, 31));
        assertThat(history).hasSizeGreaterThanOrEqualTo(2);
        assertThat(history.getLast().price()).isEqualByComparingTo("9.99");
        assertThat(history.getFirst().price()).isNotEqualByComparingTo("9.99");
    }

    @Test
    void spatialSearchAndSorting() throws IOException {
        importStationFixture();
        prices.importFile(copyFixture("a.csv"), "test", "a.csv");

        var byDistance = query.stationPrices(new Filter(null, null, FuelType.GASOLINE, AMERICANA_LAT, AMERICANA_LON,
                3.0, 45, false, Sort.DISTANCE, 0, 100));
        assertThat(byDistance.items()).isNotEmpty();
        assertThat(byDistance.items()).allMatch(s -> s.distanceKm() <= 3.0 && "STRAIGHT_LINE".equals(s.distanceKind()));
        assertThat(byDistance.items()).isSortedAccordingTo(Comparator.comparing(Dtos.StationPrice::distanceKm));
        assertThat(byDistance.total()).isLessThan(48); // a radius, not the whole city

        var cheapest = query.stationPrices(new Filter("SP", "AMERICANA", FuelType.GASOLINE, null, null, null,
                45, true, Sort.PRICE, 0, 100));
        assertThat(cheapest.items()).hasSize(14).allMatch(s -> s.price() != null);
        assertThat(cheapest.items()).extracting(s -> s.price().price()).isSortedAccordingTo(BigDecimal::compareTo);
        assertThat(cheapest.items()).allMatch(s -> s.price().source().startsWith("ANP"));

        // stations without coordinates are still listed (location = null) but never in a radius search
        var all = query.stationPrices(new Filter("SP", "AMERICANA", null, null, null, null, 45, false, Sort.NAME, 0, 100));
        assertThat(all.total()).isEqualTo(58);
        assertThat(all.items()).filteredOn(s -> s.station().location() == null).hasSize(10);
    }

    @Test
    void staleObservationsAreFlaggedAndFiltered() throws IOException {
        importStationFixture();
        prices.importFile(copyFixture("a.csv"), "test", "a.csv");

        Clock later = Clock.fixed(Instant.parse("2027-03-01T12:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        FuelQueryRepository future = new FuelQueryRepository(named, properties, Optional.of(later));
        var recentOnly = future.stationPrices(new Filter("SP", "AMERICANA", FuelType.GASOLINE, null, null, null,
                30, true, Sort.PRICE, 0, 100));
        assertThat(recentOnly.items()).isEmpty();

        long stationId = jdbc.queryForObject(
                "SELECT gas_station_id FROM fuel_price ORDER BY collected_on DESC LIMIT 1", Long.class);
        assertThat(future.latestPrices(stationId)).isNotEmpty().allMatch(p -> p.freshness() == Freshness.STALE);
        assertThat(query.latestPrices(stationId)).allMatch(p -> p.ageDays() >= 0);

        var summary = query.citySummary("SP", "AMERICANA", FuelType.GASOLINE, 45);
        assertThat(summary.stationsSampled()).isEqualTo(14);
        assertThat(summary.stationsRegistered()).isEqualTo(58);
        assertThat(summary.minPrice()).isLessThanOrEqualTo(summary.avgPrice());
        assertThat(summary.note()).contains("amostra");
    }

    private ImportStats importStationFixture() throws IOException {
        AnpStation.Page page;
        try (InputStream in = getClass().getResourceAsStream("/fixtures/anp-revendedores-americana.json")) {
            page = JsonMapper.builder().build().readValue(in, AnpStation.Page.class);
        }
        long batch = batches.start(ImportBatchRepository.SOURCE_STATIONS, "fixture", null, null, null);
        ImportStats stats = new ImportStats();
        stations.upsert(page.data(), batch, stats);
        batches.finish(batch, "SUCCEEDED", stats, null);
        return stats;
    }

    private Path copyFixture(String name) throws IOException {
        Path target = tmp.resolve(name);
        try (InputStream in = getClass().getResourceAsStream("/fixtures/anp-precos-semanal-americana.csv")) {
            Files.copy(in, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private static List<String> concat(String head, List<String> tail) {
        var all = new java.util.ArrayList<String>();
        all.add(head);
        all.addAll(tail);
        return all;
    }
}
