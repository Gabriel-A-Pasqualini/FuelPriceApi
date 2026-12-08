package com.fuelpriceapi.fuel.importing;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Price rows whose CNPJ was not in gas_station are kept in unmatched_price.
 * After every registry import they are moved into fuel_price when the station now exists.
 */
@Component
public class UnmatchedPriceResolver {

    private final JdbcTemplate jdbc;

    public UnmatchedPriceResolver(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public int resolve() {
        jdbc.update("""
                INSERT INTO fuel_price (gas_station_id, fuel_type_id, price, unit_of_measure, collected_on,
                                        imported_at, source, import_batch_id)
                SELECT s.id, u.fuel_type_id, u.price, u.unit_of_measure, u.collected_on, now(), 'ANP_PRICE_CSV', u.import_batch_id
                FROM unmatched_price u JOIN gas_station s ON s.cnpj = u.cnpj
                WHERE u.resolved_at IS NULL
                ON CONFLICT ON CONSTRAINT uq_fuel_price_observation DO NOTHING""");
        return jdbc.update("""
                UPDATE unmatched_price u SET resolved_at = now(), resolved_station_id = s.id
                FROM gas_station s WHERE s.cnpj = u.cnpj AND u.resolved_at IS NULL""");
    }
}
