package com.fuelpriceapi.fuel.query;

import com.fuelpriceapi.fuel.FuelProperties;
import com.fuelpriceapi.fuel.domain.FuelType;
import com.fuelpriceapi.fuel.domain.Freshness;
import com.fuelpriceapi.fuel.query.Dtos.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Read side. Plain SQL so the PostGIS functions (ST_DWithin, ST_Distance) are explicit. */
@Repository
public class FuelQueryRepository {

    public static final ZoneId BRAZIL = ZoneId.of("America/Sao_Paulo");

    private static final String STATION_COLUMNS = """
            s.id, s.cnpj, s.legal_name, s.trade_name, s.brand, s.street, s.address_number, s.complement,
            s.neighborhood, s.city, s.state, s.postal_code,
            ST_Y(s.location::geometry) AS lat, ST_X(s.location::geometry) AS lon,
            s.location_validation, s.location_accuracy, s.location_obtained_on, s.location_source""";

    private final NamedParameterJdbcTemplate jdbc;
    private final int recentDays;
    private final Clock clock;

    public FuelQueryRepository(NamedParameterJdbcTemplate jdbc, FuelProperties properties, Optional<Clock> clock) {
        this.jdbc = jdbc;
        this.recentDays = properties.freshness().recentDays();
        this.clock = clock.orElse(Clock.system(BRAZIL));
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(BRAZIL));
    }

    /** Filters shared by the listing endpoints. */
    public record Filter(String state, String city, FuelType fuel, Double lat, Double lon, Double radiusKm,
                         int maxAgeDays, boolean onlyWithPrice, Sort sort, int page, int size) {
        boolean hasPoint() { return lat != null && lon != null; }
    }

    public enum Sort { PRICE, DISTANCE, NAME }

    /**
     * Stations with their latest price for one fuel. With onlyWithPrice=false, stations without an
     * observation in the period are included with price = null (registered but not sampled).
     */
    public Page<StationPrice> stationPrices(Filter f) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("fuel", f.fuel() == null ? -1 : f.fuel().id())
                .addValue("minDate", Date.valueOf(today().minusDays(f.maxAgeDays())))
                .addValue("limit", f.size()).addValue("offset", (long) f.page() * f.size());
        List<String> where = new ArrayList<>();
        if (f.state() != null) { where.add("s.state = :state"); p.addValue("state", f.state()); }
        if (f.city() != null) { where.add("s.city = :city"); p.addValue("city", f.city()); }
        if (f.onlyWithPrice()) where.add("l.price IS NOT NULL");
        String distance = "NULL::float8";
        if (f.hasPoint()) {
            p.addValue("lat", f.lat()).addValue("lon", f.lon());
            distance = "ST_Distance(s.location, ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography)";
            if (f.radiusKm() != null) {
                where.add("ST_DWithin(s.location, ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography, :radiusM)");
                p.addValue("radiusM", f.radiusKm() * 1000);
            }
        }
        String order = switch (f.sort()) {
            case PRICE -> "l.price ASC NULLS LAST, distance_m ASC NULLS LAST, s.legal_name";
            case DISTANCE -> "distance_m ASC NULLS LAST, l.price ASC NULLS LAST";
            case NAME -> "s.legal_name";
        };
        String base = """
                FROM gas_station s
                LEFT JOIN LATERAL (
                    SELECT fp.price, fp.unit_of_measure, fp.collected_on, fp.fuel_type_id
                    FROM fuel_price fp
                    WHERE fp.gas_station_id = s.id AND fp.fuel_type_id = :fuel AND fp.collected_on >= :minDate
                    ORDER BY fp.collected_on DESC LIMIT 1) l ON true
                """ + (where.isEmpty() ? "" : "WHERE " + String.join(" AND ", where));
        Long total = jdbc.queryForObject("SELECT count(*) " + base, p, Long.class);
        String sql = "SELECT " + STATION_COLUMNS + ", l.price, l.unit_of_measure, l.collected_on, l.fuel_type_id, "
                + distance + " AS distance_m " + base + " ORDER BY " + order + " LIMIT :limit OFFSET :offset";
        List<StationPrice> items = jdbc.query(sql, p, (rs, i) -> {
            Double meters = (Double) rs.getObject("distance_m");
            return new StationPrice(station(rs), price(rs), meters == null ? null : round(meters / 1000.0),
                    meters == null ? null : "STRAIGHT_LINE");
        });
        return new Page<>(items, f.page(), f.size(), total == null ? 0 : total);
    }

    public Optional<StationDetail> station(long id, Double lat, Double lon) {
        MapSqlParameterSource p = new MapSqlParameterSource("id", id);
        String distance = "NULL::float8";
        if (lat != null && lon != null) {
            p.addValue("lat", lat).addValue("lon", lon);
            distance = "ST_Distance(s.location, ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography)";
        }
        List<StationDetail> found = jdbc.query("SELECT " + STATION_COLUMNS
                + ", s.registered_products, s.registration_status, " + distance + " AS distance_m"
                + " FROM gas_station s WHERE s.id = :id", p, (rs, i) -> {
                    Double meters = (Double) rs.getObject("distance_m");
                    String[] products = (String[]) rs.getArray("registered_products").getArray();
                    return new StationDetail(station(rs), Arrays.asList(products), rs.getString("registration_status"),
                            latestPrices(id), meters == null ? null : round(meters / 1000.0),
                            meters == null ? null : "STRAIGHT_LINE", Dtos.REGISTRY_SOURCE);
                });
        return found.stream().findFirst();
    }

    /** Most recent observation of each fuel for a station, whatever its age (freshness says how old). */
    public List<Price> latestPrices(long stationId) {
        return jdbc.query("""
                SELECT DISTINCT ON (fuel_type_id) fuel_type_id, price, unit_of_measure, collected_on
                FROM fuel_price WHERE gas_station_id = :id
                ORDER BY fuel_type_id, collected_on DESC""",
                new MapSqlParameterSource("id", stationId), (rs, i) -> price(rs));
    }

    public List<Price> stationHistory(long stationId, FuelType fuel, LocalDate from, LocalDate to) {
        MapSqlParameterSource p = new MapSqlParameterSource("id", stationId)
                .addValue("from", Date.valueOf(from)).addValue("to", Date.valueOf(to));
        String fuelFilter = "";
        if (fuel != null) { fuelFilter = " AND fuel_type_id = :fuel"; p.addValue("fuel", fuel.id()); }
        return jdbc.query("SELECT fuel_type_id, price, unit_of_measure, collected_on FROM fuel_price "
                + "WHERE gas_station_id = :id AND collected_on BETWEEN :from AND :to" + fuelFilter
                + " ORDER BY fuel_type_id, collected_on", p, (rs, i) -> price(rs));
    }

    public boolean stationExists(long id) {
        Boolean b = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM gas_station WHERE id = :id)",
                new MapSqlParameterSource("id", id), Boolean.class);
        return Boolean.TRUE.equals(b);
    }

    /** Weekly statistics of individual observations in a municipality. */
    public List<HistoryPoint> cityHistory(String state, String city, FuelType fuel, LocalDate from, LocalDate to) {
        return jdbc.query("""
                SELECT date_trunc('week', fp.collected_on)::date AS period, min(fp.price) AS min_price,
                       round(avg(fp.price), 3) AS avg_price, max(fp.price) AS max_price,
                       count(*) AS obs, count(DISTINCT fp.gas_station_id) AS stations
                FROM fuel_price fp JOIN gas_station s ON s.id = fp.gas_station_id
                WHERE s.state = :state AND s.city = :city AND fp.fuel_type_id = :fuel
                  AND fp.collected_on BETWEEN :from AND :to
                GROUP BY 1 ORDER BY 1""",
                new MapSqlParameterSource("state", state).addValue("city", city).addValue("fuel", fuel.id())
                        .addValue("from", Date.valueOf(from)).addValue("to", Date.valueOf(to)),
                (rs, i) -> new HistoryPoint(rs.getDate("period").toLocalDate(), rs.getBigDecimal("min_price"),
                        rs.getBigDecimal("avg_price"), rs.getBigDecimal("max_price"), rs.getInt("obs"),
                        rs.getInt("stations")));
    }

    public List<City> cities(String state, String query, int recentWindowDays, int limit) {
        MapSqlParameterSource p = new MapSqlParameterSource("limit", limit)
                .addValue("minDate", Date.valueOf(today().minusDays(recentWindowDays)));
        List<String> where = new ArrayList<>();
        if (state != null) { where.add("s.state = :state"); p.addValue("state", state); }
        if (query != null) { where.add("s.city LIKE :q"); p.addValue("q", query.replace("%", "") + "%"); }
        return jdbc.query("""
                SELECT s.state, s.city, count(*) AS registered, count(s.location) AS with_coordinates,
                       count(*) FILTER (WHERE EXISTS (SELECT 1 FROM fuel_price fp
                           WHERE fp.gas_station_id = s.id AND fp.collected_on >= :minDate)) AS with_recent_price,
                       (SELECT max(fp.collected_on) FROM fuel_price fp JOIN gas_station s2 ON s2.id = fp.gas_station_id
                         WHERE s2.state = s.state AND s2.city = s.city) AS last_collected
                FROM gas_station s
                """ + (where.isEmpty() ? "" : "WHERE " + String.join(" AND ", where)) + """
                 GROUP BY s.state, s.city
                ORDER BY with_recent_price DESC, registered DESC, s.city LIMIT :limit""", p,
                (rs, i) -> new City(rs.getString("state"), rs.getString("city"), rs.getLong("registered"),
                        rs.getLong("with_coordinates"), rs.getLong("with_recent_price"),
                        Optional.ofNullable(rs.getDate("last_collected")).map(Date::toLocalDate).orElse(null)));
    }

    public CitySummary citySummary(String state, String city, FuelType fuel, int maxAgeDays) {
        MapSqlParameterSource p = new MapSqlParameterSource("state", state).addValue("city", city)
                .addValue("fuel", fuel.id()).addValue("minDate", Date.valueOf(today().minusDays(maxAgeDays)));
        return jdbc.queryForObject("""
                WITH latest AS (
                    SELECT DISTINCT ON (fp.gas_station_id) fp.gas_station_id, fp.price, fp.collected_on
                    FROM fuel_price fp JOIN gas_station s ON s.id = fp.gas_station_id
                    WHERE s.state = :state AND s.city = :city AND fp.fuel_type_id = :fuel AND fp.collected_on >= :minDate
                    ORDER BY fp.gas_station_id, fp.collected_on DESC)
                SELECT min(price) AS min_price, max(price) AS max_price, round(avg(price), 3) AS avg_price,
                       count(*) AS sampled, min(collected_on) AS period_from, max(collected_on) AS period_to,
                       (SELECT count(*) FROM gas_station WHERE state = :state AND city = :city) AS registered
                FROM latest""", p, (rs, i) -> {
            long sampled = rs.getLong("sampled"), registered = rs.getLong("registered");
            return new CitySummary(state, city, fuel.code(), maxAgeDays, rs.getBigDecimal("min_price"),
                    rs.getBigDecimal("max_price"), rs.getBigDecimal("avg_price"), sampled, registered,
                    registered == 0 ? null : round(100.0 * sampled / registered),
                    Optional.ofNullable(rs.getDate("period_from")).map(Date::toLocalDate).orElse(null),
                    Optional.ofNullable(rs.getDate("period_to")).map(Date::toLocalDate).orElse(null),
                    Dtos.PRICE_SOURCE,
                    "Indicadores calculados apenas sobre os postos pesquisados pela ANP no período (amostra), "
                            + "usando a observação mais recente de cada posto. Não representam todos os postos do município.");
        });
    }

    public Totals totals() {
        return jdbc.getJdbcTemplate().queryForObject("""
                SELECT (SELECT count(*) FROM gas_station) AS stations,
                       (SELECT count(*) FROM gas_station WHERE location IS NOT NULL) AS with_coords,
                       (SELECT count(DISTINCT gas_station_id) FROM fuel_price) AS with_prices,
                       (SELECT count(*) FROM fuel_price) AS observations,
                       (SELECT count(*) FROM unmatched_price WHERE resolved_at IS NULL) AS unmatched,
                       (SELECT max(collected_on) FROM fuel_price) AS latest,
                       (SELECT min(collected_on) FROM fuel_price) AS earliest""",
                (rs, i) -> new Totals(rs.getLong("stations"), rs.getLong("with_coords"), rs.getLong("with_prices"),
                        rs.getLong("observations"), rs.getLong("unmatched"),
                        Optional.ofNullable(rs.getDate("latest")).map(Date::toLocalDate).orElse(null),
                        Optional.ofNullable(rs.getDate("earliest")).map(Date::toLocalDate).orElse(null)));
    }

    public List<Unmatched> unmatched(int limit) {
        return jdbc.query("""
                SELECT cnpj, max(reseller_name) AS name, max(city) AS city, max(state) AS state,
                       count(*) AS obs, max(collected_on) AS last
                FROM unmatched_price WHERE resolved_at IS NULL
                GROUP BY cnpj ORDER BY obs DESC, cnpj LIMIT :limit""",
                new MapSqlParameterSource("limit", limit),
                (rs, i) -> new Unmatched(rs.getString("cnpj"), rs.getString("name"), rs.getString("city"),
                        rs.getString("state"), rs.getLong("obs"), rs.getDate("last").toLocalDate()));
    }

    private Station station(ResultSet rs) throws SQLException {
        Double lat = (Double) rs.getObject("lat"), lon = (Double) rs.getObject("lon");
        Location location = lat == null || lon == null ? null : new Location(lat, lon,
                rs.getString("location_validation"), rs.getString("location_accuracy"),
                Optional.ofNullable(rs.getDate("location_obtained_on")).map(Date::toLocalDate).orElse(null),
                rs.getString("location_source"));
        return new Station(rs.getLong("id"), rs.getString("cnpj"), rs.getString("legal_name"),
                rs.getString("trade_name"), rs.getString("brand"), rs.getString("street"),
                rs.getString("address_number"), rs.getString("complement"), rs.getString("neighborhood"),
                rs.getString("city"), rs.getString("state"), rs.getString("postal_code"), location);
    }

    private Price price(ResultSet rs) throws SQLException {
        BigDecimal value = rs.getBigDecimal("price");
        if (value == null) return null;
        FuelType fuel = FuelType.byId(rs.getInt("fuel_type_id"));
        LocalDate collected = rs.getDate("collected_on").toLocalDate();
        long age = ChronoUnit.DAYS.between(collected, today());
        return new Price(fuel.code(), fuel.displayName(), value, rs.getString("unit_of_measure"), collected, age,
                age <= recentDays ? Freshness.RECENT : Freshness.STALE, Dtos.PRICE_SOURCE);
    }

    private static double round(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
