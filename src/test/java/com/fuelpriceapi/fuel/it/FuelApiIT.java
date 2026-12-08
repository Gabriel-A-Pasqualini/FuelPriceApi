package com.fuelpriceapi.fuel.it;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fuelpriceapi.fuel.anp.AnpStation;
import com.fuelpriceapi.fuel.importing.ImportBatchRepository;
import com.fuelpriceapi.fuel.importing.ImportStats;
import com.fuelpriceapi.fuel.importing.PriceImportService;
import com.fuelpriceapi.fuel.importing.StationImportService;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"fuel.importing.on-startup=false", "fuel.importing.schedule.enabled=false"})
@AutoConfigureMockMvc
@Import(PostgisTestConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FuelApiIT {

    @Autowired MockMvc mvc;
    @Autowired StationImportService stations;
    @Autowired PriceImportService prices;
    @Autowired ImportBatchRepository batches;
    @Autowired JdbcTemplate jdbc;

    @BeforeAll
    void load() throws Exception {
        jdbc.execute("TRUNCATE fuel_price, unmatched_price, gas_station, import_batch RESTART IDENTITY CASCADE");
        AnpStation.Page page;
        try (InputStream in = getClass().getResourceAsStream("/fixtures/anp-revendedores-americana.json")) {
            page = JsonMapper.builder().build().readValue(in, AnpStation.Page.class);
        }
        long batch = batches.start(ImportBatchRepository.SOURCE_STATIONS, "fixture", null, null, null);
        stations.upsert(page.data(), batch, new ImportStats());
        Path csv = Files.createTempFile("anp", ".csv");
        try (InputStream in = getClass().getResourceAsStream("/fixtures/anp-precos-semanal-americana.csv")) {
            Files.copy(in, csv, StandardCopyOption.REPLACE_EXISTING);
        }
        prices.importFile(csv, "fixture", "fixture.csv");
    }

    @Test
    void cheapestInAmericana() throws Exception {
        mvc.perform(get("/api/v1/prices/cheapest").param("city", "Americana").param("state", "SP").param("fuel", "gasoline"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(10)))
                .andExpect(jsonPath("$[0].price.collectedOn", matchesPattern("\\d{4}-\\d{2}-\\d{2}")))
                .andExpect(jsonPath("$[0].price.source", startsWith("ANP")))
                .andExpect(jsonPath("$[0].price.fuel", is("gasoline")))
                .andExpect(jsonPath("$[0].station.city", is("AMERICANA")));
    }

    @Test
    void stationDetailAndHistory() throws Exception {
        long id = jdbc.queryForObject("SELECT id FROM gas_station WHERE cnpj = '09157650000110'", Long.class);
        mvc.perform(get("/api/v1/stations/{id}", id).param("lat", "-22.739").param("lon", "-47.331"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.station.cnpj", is("09157650000110")))
                .andExpect(jsonPath("$.registeredProducts", hasItem("GASOLINA C COMUM")))
                .andExpect(jsonPath("$.distanceKind", is("STRAIGHT_LINE")));
        mvc.perform(get("/api/v1/stations/{id}/prices", id)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/stations/999999")).andExpect(status().isNotFound());
    }

    @Test
    void citiesSummaryAndNearby() throws Exception {
        mvc.perform(get("/api/v1/cities").param("state", "SP").param("q", "amer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].city", is("AMERICANA")))
                .andExpect(jsonPath("$[0].registeredStations", is(58)));
        mvc.perform(get("/api/v1/cities/summary").param("state", "SP").param("city", "americana").param("fuel", "etanol"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stationsRegistered", is(58)))
                .andExpect(jsonPath("$.note", containsString("amostra")));
        mvc.perform(get("/api/v1/stations/nearby").param("lat", "-22.739").param("lon", "-47.331")
                        .param("radiusKm", "2").param("fuel", "gasoline"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].distanceKm", everyItem(lessThanOrEqualTo(2.0))));
        mvc.perform(get("/api/v1/prices/history").param("state", "SP").param("city", "AMERICANA").param("fuel", "gasoline"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points", not(empty())));
    }

    @Test
    void validation() throws Exception {
        mvc.perform(get("/api/v1/prices").param("fuel", "kerosene").param("state", "SP"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/prices").param("fuel", "gasoline"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/stations/nearby").param("lat", "-22.7").param("lon", "-47.3").param("radiusKm", "500"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void importsAreRestrictedToLocalhostWithoutKey() throws Exception {
        mvc.perform(post("/api/v1/imports/stations").with(r -> { r.setRemoteAddr("10.1.2.3"); return r; }))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/imports/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.stations", is(58)));
    }
}
