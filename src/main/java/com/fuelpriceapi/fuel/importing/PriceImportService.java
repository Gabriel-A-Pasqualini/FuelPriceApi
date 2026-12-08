package com.fuelpriceapi.fuel.importing;

import com.fuelpriceapi.fuel.FuelProperties;
import com.fuelpriceapi.fuel.anp.AnpHttp;
import com.fuelpriceapi.fuel.anp.AnpPriceCsvReader;
import com.fuelpriceapi.fuel.anp.AnpPriceRow;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Process B: ANP price CSV (or ZIP with one CSV) -> fuel_price, keeping every collection date. */
@Service
public class PriceImportService {
    private static final Logger log = LoggerFactory.getLogger(PriceImportService.class);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final AnpHttp http;
    private final JdbcTemplate jdbc;
    private final ImportBatchRepository batches;
    private final FuelProperties properties;

    public PriceImportService(AnpHttp http, JdbcTemplate jdbc, ImportBatchRepository batches, FuelProperties properties) {
        this.http = http;
        this.jdbc = jdbc;
        this.batches = batches;
        this.properties = properties;
    }

    /** Known official files. "weekly" = last 4 weeks; "semester:2026-01" = semester ZIP. */
    public List<URI> datasetUrls(String dataset) {
        String base = properties.anp().pricesBaseUrl();
        if (dataset == null || dataset.isBlank() || dataset.equalsIgnoreCase("weekly")) {
            return List.of(URI.create(base + "/qus/ultimas-4-semanas-gasolina-etanol.csv"),
                    URI.create(base + "/qus/ultimas-4-semanas-diesel-gnv.csv"));
        }
        if (dataset.toLowerCase(Locale.ROOT).matches("semester:\\d{4}-0[12]")) {
            String period = dataset.substring("semester:".length());
            return List.of(URI.create(base + "/dsas/ca/ca-" + period + ".zip"));
        }
        throw new IllegalArgumentException("Unknown dataset '" + dataset + "'. Use 'weekly' or 'semester:YYYY-01|02'.");
    }

    public ImportResult importFromUrl(URI uri) {
        String url = uri.toString();
        boolean allowed = properties.anp().allowedDownloadPrefixes().stream().anyMatch(url::startsWith);
        if (!allowed || !"https".equals(uri.getScheme())) {
            throw new IllegalArgumentException("Download not allowed from " + url + ". Allowed prefixes: "
                    + properties.anp().allowedDownloadPrefixes());
        }
        String name = Path.of(uri.getPath()).getFileName().toString();
        Path target = properties.importing().dataDir().resolve("raw/prices")
                .resolve(STAMP.format(Instant.now()) + "-" + name);
        long started = System.nanoTime();
        try {
            http.download(uri, target);
        } catch (RuntimeException e) {
            long batchId = batches.start(ImportBatchRepository.SOURCE_PRICES, url, name, null, null);
            batches.finish(batchId, "FAILED", new ImportStats(), "Download failed: " + e);
            return new ImportResult(batchId, "FAILED", ImportBatchRepository.SOURCE_PRICES, url, null,
                    0, 0, 0, 0, 0, 0, (System.nanoTime() - started) / 1_000_000, e.getMessage());
        }
        log.info("Downloaded {} to {} ({} bytes) in {} ms", url, target, size(target), (System.nanoTime() - started) / 1_000_000);
        return importFile(target, url, name);
    }

    /** Imports a local file (raw download or manual upload). Idempotent by file hash and by observation key. */
    public ImportResult importFile(Path file, String sourceUrl, String originalName) {
        long started = System.nanoTime();
        String hash = sha256(file);
        var previous = batches.findSucceededByHash(hash);
        if (previous.isPresent()) {
            long batchId = batches.start(ImportBatchRepository.SOURCE_PRICES, sourceUrl, originalName, hash, file.toString());
            batches.finish(batchId, "SKIPPED", new ImportStats(),
                    "Identical file already imported in batch " + previous.get().id());
            log.info("Price file {} skipped: same SHA-256 as batch {}", originalName, previous.get().id());
            return new ImportResult(batchId, "SKIPPED", ImportBatchRepository.SOURCE_PRICES, sourceUrl, hash,
                    0, 0, 0, 0, 0, 0, (System.nanoTime() - started) / 1_000_000,
                    "Identical file already imported in batch " + previous.get().id());
        }

        long batchId = batches.start(ImportBatchRepository.SOURCE_PRICES, sourceUrl, originalName, hash, file.toString());
        ImportStats stats = new ImportStats();
        log.info("Price import started batch={} file={}", batchId, originalName);
        try (InputStream csv = openCsv(file, originalName)) {
            Instant importedAt = Instant.now();
            List<AnpPriceRow> buffer = new ArrayList<>(properties.importing().batchSize());
            AnpPriceCsvReader.read(csv, new AnpPriceCsvReader.Handler() {
                @Override public void row(AnpPriceRow row) {
                    stats.read++;
                    buffer.add(row);
                    if (buffer.size() >= properties.importing().batchSize()) {
                        flush(buffer, batchId, importedAt, stats);
                        buffer.clear();
                    }
                }
                @Override public void ignored(long line, String reason) {
                    stats.read++;
                    stats.ignored++;
                }
                @Override public void invalid(long line, String reason) {
                    stats.read++;
                    stats.error("line " + line + ": " + reason);
                }
            });
            flush(buffer, batchId, importedAt, stats);
            batches.finish(batchId, "SUCCEEDED", stats, stats.errorSummary());
            long ms = (System.nanoTime() - started) / 1_000_000;
            log.info("Price import finished batch={} {} elapsedMs={}", batchId, stats, ms);
            return new ImportResult(batchId, "SUCCEEDED", ImportBatchRepository.SOURCE_PRICES, sourceUrl, hash,
                    stats.read, stats.imported, stats.updated, stats.ignored, stats.failed, stats.unmatched, ms, null);
        } catch (IOException | RuntimeException e) {
            log.error("Price import failed batch={} {}", batchId, stats, e);
            batches.finish(batchId, "FAILED", stats, e.toString());
            return new ImportResult(batchId, "FAILED", ImportBatchRepository.SOURCE_PRICES, sourceUrl, hash,
                    stats.read, stats.imported, stats.updated, stats.ignored, stats.failed, stats.unmatched,
                    (System.nanoTime() - started) / 1_000_000, e.getMessage());
        }
    }

    private record Key(String cnpj, int fuel, java.time.LocalDate date) {}

    private void flush(List<AnpPriceRow> rows, long batchId, Instant importedAt, ImportStats stats) {
        if (rows.isEmpty()) return;
        // Same station/fuel/date twice in one chunk would break ON CONFLICT DO UPDATE; keep the last line.
        Map<Key, AnpPriceRow> unique = new LinkedHashMap<>();
        for (AnpPriceRow r : rows) {
            if (unique.put(new Key(r.cnpj(), r.fuelType().id(), r.collectedOn()), r) != null) stats.ignored++;
        }
        Map<String, Long> stationIds = stationIds(unique.values().stream().map(AnpPriceRow::cnpj).distinct().toList());
        List<AnpPriceRow> matched = new ArrayList<>(), unmatched = new ArrayList<>();
        for (AnpPriceRow r : unique.values()) (stationIds.containsKey(r.cnpj()) ? matched : unmatched).add(r);

        if (!matched.isEmpty()) insertPrices(matched, stationIds, batchId, importedAt, stats);
        if (!unmatched.isEmpty()) insertUnmatched(unmatched, batchId, stats);
    }

    private void insertPrices(List<AnpPriceRow> rows, Map<String, Long> stationIds, long batchId, Instant importedAt,
                              ImportStats stats) {
        // A corrected price for an existing (station, fuel, date) replaces it; other dates are never touched.
        String sql = """
                INSERT INTO fuel_price (gas_station_id, fuel_type_id, price, unit_of_measure, collected_on,
                                        imported_at, source, import_batch_id)
                SELECT t.station, t.fuel, t.price, t.unit, t.collected, ?, 'ANP_PRICE_CSV', ?
                FROM unnest(?::bigint[], ?::smallint[], ?::numeric[], ?::text[], ?::date[])
                     AS t(station, fuel, price, unit, collected)
                ON CONFLICT ON CONSTRAINT uq_fuel_price_observation DO UPDATE
                    SET price = EXCLUDED.price, unit_of_measure = EXCLUDED.unit_of_measure,
                        imported_at = EXCLUDED.imported_at, import_batch_id = EXCLUDED.import_batch_id
                    WHERE fuel_price.price <> EXCLUDED.price
                RETURNING (xmax = 0) AS inserted""";
        int[] counts = jdbc.execute((ConnectionCallback<int[]>) con -> {
            try (var ps = con.prepareStatement(sql)) {
                ps.setTimestamp(1, Timestamp.from(importedAt));
                ps.setLong(2, batchId);
                ps.setArray(3, con.createArrayOf("bigint", rows.stream().map(r -> stationIds.get(r.cnpj())).toArray()));
                ps.setArray(4, con.createArrayOf("smallint", rows.stream().map(r -> (short) r.fuelType().id()).toArray()));
                ps.setArray(5, con.createArrayOf("numeric", rows.stream().map(AnpPriceRow::salePrice).toArray(BigDecimal[]::new)));
                ps.setArray(6, con.createArrayOf("text", rows.stream().map(AnpPriceRow::unit).toArray()));
                ps.setArray(7, con.createArrayOf("date", rows.stream().map(r -> Date.valueOf(r.collectedOn())).toArray()));
                int inserted = 0, updated = 0;
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        if (rs.getBoolean(1)) inserted++; else updated++;
                    }
                }
                return new int[] {inserted, updated};
            }
        });
        stats.imported += counts[0];
        stats.updated += counts[1];
        stats.ignored += rows.size() - counts[0] - counts[1]; // already present with the same price
    }

    private void insertUnmatched(List<AnpPriceRow> rows, long batchId, ImportStats stats) {
        jdbc.batchUpdate("""
                INSERT INTO unmatched_price (cnpj, fuel_type_id, price, unit_of_measure, collected_on, reseller_name,
                    street, address_number, neighborhood, postal_code, city, state, brand, import_batch_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT ON CONSTRAINT uq_unmatched_observation DO UPDATE
                    SET price = EXCLUDED.price, import_batch_id = EXCLUDED.import_batch_id
                    WHERE unmatched_price.resolved_at IS NULL""",
                rows, 500, (ps, r) -> {
                    ps.setString(1, r.cnpj());
                    ps.setShort(2, (short) r.fuelType().id());
                    ps.setBigDecimal(3, r.salePrice());
                    ps.setString(4, r.unit());
                    ps.setDate(5, Date.valueOf(r.collectedOn()));
                    ps.setString(6, r.resellerName());
                    ps.setString(7, r.street());
                    ps.setString(8, r.addressNumber());
                    ps.setString(9, r.neighborhood());
                    ps.setString(10, r.postalCode());
                    ps.setString(11, r.city());
                    ps.setString(12, r.state());
                    ps.setString(13, r.brand());
                    ps.setLong(14, batchId);
                });
        stats.unmatched += rows.size();
    }

    private Map<String, Long> stationIds(List<String> cnpjs) {
        return jdbc.execute((ConnectionCallback<Map<String, Long>>) con -> {
            try (var ps = con.prepareStatement("SELECT cnpj, id FROM gas_station WHERE cnpj = ANY (?)")) {
                ps.setArray(1, con.createArrayOf("text", cnpjs.toArray()));
                Map<String, Long> ids = new HashMap<>();
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) ids.put(rs.getString(1), rs.getLong(2));
                }
                return ids;
            }
        });
    }

    /** Plain CSV, or the first .csv entry of a ZIP (semester files are distributed zipped). */
    static InputStream openCsv(Path file, String name) throws IOException {
        InputStream in = new BufferedInputStream(Files.newInputStream(file));
        in.mark(4);
        byte[] magic = in.readNBytes(4);
        in.reset();
        boolean zip = magic.length == 4 && magic[0] == 'P' && magic[1] == 'K' && magic[2] == 3 && magic[3] == 4;
        if (!zip) return in;
        ZipInputStream zin = new ZipInputStream(in);
        ZipEntry entry;
        while ((entry = zin.getNextEntry()) != null) {
            if (!entry.isDirectory() && entry.getName().toLowerCase(Locale.ROOT).endsWith(".csv")) return zin;
        }
        zin.close();
        throw new IOException("ZIP " + name + " has no .csv entry");
    }

    static String sha256(Path file) {
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), MessageDigest.getInstance("SHA-256"))) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(((DigestInputStream) in).getMessageDigest().digest());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long size(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return -1;
        }
    }
}
