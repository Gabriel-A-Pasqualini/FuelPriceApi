package com.fuelpriceapi.fuel.importing;

import com.fuelpriceapi.fuel.FuelProperties;
import com.fuelpriceapi.fuel.anp.AnpRevendedoresClient;
import com.fuelpriceapi.fuel.anp.AnpStation;
import com.fuelpriceapi.fuel.anp.StationRecord;
import com.fuelpriceapi.fuel.domain.Text;
import java.sql.Array;
import java.sql.Date;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Process A: ANP reseller registry -> gas_station (upsert by CNPJ). */
@Service
public class StationImportService {
    private static final Logger log = LoggerFactory.getLogger(StationImportService.class);

    private static final String UPSERT = """
            INSERT INTO gas_station (cnpj, legal_name, brand, street, address_number, complement, neighborhood,
                city, state, postal_code, location, location_validation, location_accuracy, location_obtained_on,
                location_source, registration_status, anp_authorization, anp_simp_code, registered_products,
                data_source, import_batch_id, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                CASE WHEN ?::float8 IS NULL THEN NULL ELSE ST_SetSRID(ST_MakePoint(?::float8, ?::float8), 4326)::geography END,
                ?, ?, ?, ?, ?, ?, ?, ?, 'ANP_REVENDEDORES_API', ?, ?, ?)
            ON CONFLICT (cnpj) DO UPDATE SET
                legal_name = EXCLUDED.legal_name, brand = EXCLUDED.brand, street = EXCLUDED.street,
                address_number = EXCLUDED.address_number, complement = EXCLUDED.complement,
                neighborhood = EXCLUDED.neighborhood, city = EXCLUDED.city, state = EXCLUDED.state,
                postal_code = EXCLUDED.postal_code, location = EXCLUDED.location,
                location_validation = EXCLUDED.location_validation, location_accuracy = EXCLUDED.location_accuracy,
                location_obtained_on = EXCLUDED.location_obtained_on, location_source = EXCLUDED.location_source,
                registration_status = EXCLUDED.registration_status, anp_authorization = EXCLUDED.anp_authorization,
                anp_simp_code = EXCLUDED.anp_simp_code, registered_products = EXCLUDED.registered_products,
                data_source = EXCLUDED.data_source, import_batch_id = EXCLUDED.import_batch_id,
                updated_at = EXCLUDED.updated_at
            WHERE (gas_station.legal_name, gas_station.brand, gas_station.street, gas_station.address_number,
                   gas_station.complement, gas_station.neighborhood, gas_station.city, gas_station.state,
                   gas_station.postal_code, ST_AsEWKB(gas_station.location::geometry), gas_station.location_validation,
                   gas_station.location_accuracy, gas_station.location_obtained_on, gas_station.location_source,
                   gas_station.registration_status, gas_station.anp_authorization, gas_station.anp_simp_code,
                   gas_station.registered_products)
              IS DISTINCT FROM
                  (EXCLUDED.legal_name, EXCLUDED.brand, EXCLUDED.street, EXCLUDED.address_number,
                   EXCLUDED.complement, EXCLUDED.neighborhood, EXCLUDED.city, EXCLUDED.state,
                   EXCLUDED.postal_code, ST_AsEWKB(EXCLUDED.location::geometry), EXCLUDED.location_validation,
                   EXCLUDED.location_accuracy, EXCLUDED.location_obtained_on, EXCLUDED.location_source,
                   EXCLUDED.registration_status, EXCLUDED.anp_authorization, EXCLUDED.anp_simp_code,
                   EXCLUDED.registered_products)
            """;

    private final AnpRevendedoresClient client;
    private final JdbcTemplate jdbc;
    private final ImportBatchRepository batches;
    private final UnmatchedPriceResolver resolver;
    private final List<String> defaultScope;

    public StationImportService(AnpRevendedoresClient client, JdbcTemplate jdbc, ImportBatchRepository batches,
                                UnmatchedPriceResolver resolver, FuelProperties properties) {
        this.client = client;
        this.jdbc = jdbc;
        this.batches = batches;
        this.resolver = resolver;
        this.defaultScope = properties.anp().stationScope();
    }

    /**
     * @param scope entries "UF" or "UF:MUNICIPIO"; empty means the whole country.
     */
    public ImportResult importFromApi(List<String> scope) {
        List<String> effective = scope == null || scope.isEmpty() ? defaultScope : scope;
        String description = effective.isEmpty() ? "BR" : String.join(",", effective);
        long started = System.nanoTime();
        long batchId = batches.start(ImportBatchRepository.SOURCE_STATIONS,
                client.uri(null, null, 1).toString().replace("?numeropagina=1", "") + " scope=" + description, null, null, null);
        ImportStats stats = new ImportStats();
        log.info("Station import started batch={} scope={}", batchId, description);
        try {
            if (effective.isEmpty()) {
                client.fetchAll(null, null, page -> upsert(page, batchId, stats));
            } else {
                for (String entry : effective) {
                    String[] parts = entry.split(":", 2);
                    String uf = Text.normalizeKey(parts[0]);
                    String city = parts.length > 1 ? Text.normalizeKey(parts[1]) : null;
                    client.fetchAll(uf, city, page -> upsert(page, batchId, stats));
                }
            }
            int resolved = resolver.resolve();
            batches.finish(batchId, "SUCCEEDED", stats, stats.errorSummary());
            long ms = (System.nanoTime() - started) / 1_000_000;
            log.info("Station import finished batch={} {} resolvedUnmatchedPrices={} elapsedMs={}", batchId, stats, resolved, ms);
            return result(batchId, "SUCCEEDED", stats, ms, "Resolved " + resolved + " previously unmatched price rows");
        } catch (RuntimeException e) {
            log.error("Station import failed batch={} {}", batchId, stats, e);
            batches.finish(batchId, "FAILED", stats, e.toString());
            return result(batchId, "FAILED", stats, (System.nanoTime() - started) / 1_000_000, e.getMessage());
        }
    }

    /** Upserts one page of ANP records. Public for tests that load a recorded API response. */
    public void upsert(List<AnpStation> page, long batchId, ImportStats stats) {
        Map<String, StationRecord> records = new LinkedHashMap<>();
        for (AnpStation s : page) {
            stats.read++;
            StationRecord.from(s).ifPresentOrElse(
                    r -> records.put(r.cnpj(), r), // the same CNPJ twice in a page: keep the last one
                    () -> stats.error("Invalid registry record cnpj=" + s.cnpj() + " municipio=" + s.municipio()));
        }
        if (records.isEmpty()) return;
        Set<String> existing = existingCnpjs(records.keySet());
        List<StationRecord> list = new ArrayList<>(records.values());
        Timestamp now = Timestamp.from(Instant.now());
        int[][] counts = jdbc.batchUpdate(UPSERT, list, 500, (ps, r) -> {
            Double lat = r.location() == null ? null : r.location().latitude();
            Double lon = r.location() == null ? null : r.location().longitude();
            int i = 1;
            ps.setString(i++, r.cnpj());
            ps.setString(i++, r.legalName());
            ps.setString(i++, r.brand());
            ps.setString(i++, r.street());
            ps.setString(i++, r.addressNumber());
            ps.setString(i++, r.complement());
            ps.setString(i++, r.neighborhood());
            ps.setString(i++, r.city());
            ps.setString(i++, r.state());
            ps.setString(i++, r.postalCode());
            ps.setObject(i++, lat, Types.DOUBLE);
            ps.setObject(i++, lon, Types.DOUBLE);
            ps.setObject(i++, lat, Types.DOUBLE);
            ps.setString(i++, r.locationValidation());
            ps.setString(i++, r.locationAccuracy());
            ps.setDate(i++, r.locationObtainedOn() == null ? null : Date.valueOf(r.locationObtainedOn()));
            ps.setString(i++, r.locationSource());
            ps.setString(i++, r.registrationStatus());
            ps.setString(i++, r.anpAuthorization());
            ps.setString(i++, r.anpSimpCode());
            Array products = ps.getConnection().createArrayOf("text", r.products().toArray());
            ps.setArray(i++, products);
            ps.setLong(i++, batchId);
            ps.setTimestamp(i++, now);
            ps.setTimestamp(i, now);
        });
        int k = 0;
        for (int[] chunk : counts) {
            for (int affected : chunk) {
                StationRecord r = list.get(k++);
                if (affected == 0) stats.ignored++;          // unchanged
                else if (existing.contains(r.cnpj())) stats.updated++;
                else stats.imported++;
            }
        }
    }

    private Set<String> existingCnpjs(Set<String> cnpjs) {
        return jdbc.execute((ConnectionCallback<Set<String>>) con -> {
            try (var ps = con.prepareStatement("SELECT cnpj FROM gas_station WHERE cnpj = ANY (?)")) {
                ps.setArray(1, con.createArrayOf("text", cnpjs.toArray()));
                Set<String> found = new HashSet<>();
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) found.add(rs.getString(1));
                }
                return found;
            }
        });
    }

    private ImportResult result(long batchId, String status, ImportStats s, long ms, String message) {
        return new ImportResult(batchId, status, ImportBatchRepository.SOURCE_STATIONS, null, null,
                s.read, s.imported, s.updated, s.ignored, s.failed, s.unmatched, ms, message);
    }
}
