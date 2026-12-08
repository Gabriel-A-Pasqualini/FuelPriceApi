package com.fuelpriceapi.fuel.importing;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class ImportBatchRepository {

    public static final String SOURCE_STATIONS = "ANP_REVENDEDORES_API";
    public static final String SOURCE_PRICES = "ANP_PRICE_CSV";

    public record Batch(long id, String source, String sourceUrl, String fileName, String fileHash, String rawFilePath,
                        Instant startedAt, Instant finishedAt, String status,
                        int recordsRead, int recordsImported, int recordsUpdated, int recordsIgnored,
                        int recordsFailed, int recordsUnmatched, String errorMessage) {}

    private static final RowMapper<Batch> MAPPER = (rs, i) -> new Batch(
            rs.getLong("id"), rs.getString("source"), rs.getString("source_url"), rs.getString("file_name"),
            rs.getString("file_hash"), rs.getString("raw_file_path"),
            rs.getTimestamp("started_at").toInstant(),
            rs.getTimestamp("finished_at") == null ? null : rs.getTimestamp("finished_at").toInstant(),
            rs.getString("status"), rs.getInt("records_read"), rs.getInt("records_imported"),
            rs.getInt("records_updated"), rs.getInt("records_ignored"), rs.getInt("records_failed"),
            rs.getInt("records_unmatched"), rs.getString("error_message"));

    private final JdbcTemplate jdbc;

    public ImportBatchRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long start(String source, String sourceUrl, String fileName, String fileHash, String rawFilePath) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    INSERT INTO import_batch (source, source_url, file_name, file_hash, raw_file_path, started_at, status)
                    VALUES (?, ?, ?, ?, ?, ?, 'RUNNING')""", new String[] {"id"});
            ps.setString(1, source);
            ps.setString(2, sourceUrl);
            ps.setString(3, fileName);
            ps.setString(4, fileHash);
            ps.setString(5, rawFilePath);
            ps.setTimestamp(6, Timestamp.from(Instant.now()));
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public void finish(long id, String status, ImportStats stats, String error) {
        jdbc.update("""
                UPDATE import_batch SET finished_at = ?, status = ?, records_read = ?, records_imported = ?,
                       records_updated = ?, records_ignored = ?, records_failed = ?, records_unmatched = ?, error_message = ?
                WHERE id = ?""",
                Timestamp.from(Instant.now()), status, stats.read, stats.imported, stats.updated, stats.ignored,
                stats.failed, stats.unmatched, error == null ? null : truncate(error, 4000), id);
    }

    public Optional<Batch> findSucceededByHash(String hash) {
        return jdbc.query("SELECT * FROM import_batch WHERE file_hash = ? AND status = 'SUCCEEDED' ORDER BY id LIMIT 1",
                MAPPER, hash).stream().findFirst();
    }

    public Optional<Batch> find(long id) {
        return jdbc.query("SELECT * FROM import_batch WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    public List<Batch> latest(int limit) {
        return jdbc.query("SELECT * FROM import_batch ORDER BY id DESC LIMIT ?", MAPPER, limit);
    }

    public boolean anySucceeded(String source) {
        Boolean b = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM import_batch WHERE source = ? AND status = 'SUCCEEDED')", Boolean.class, source);
        return Boolean.TRUE.equals(b);
    }

    /** Batches left RUNNING by a crash or restart. */
    public int markInterrupted() {
        return jdbc.update("UPDATE import_batch SET status = 'FAILED', finished_at = now(), "
                + "error_message = 'Interrupted (application stopped while importing)' WHERE status = 'RUNNING'");
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
