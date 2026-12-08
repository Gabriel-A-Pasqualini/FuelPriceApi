CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE import_batch (
    id                BIGSERIAL PRIMARY KEY,
    source            VARCHAR(40)  NOT NULL,      -- ANP_REVENDEDORES_API | ANP_PRICE_CSV
    source_url        TEXT,
    file_name         TEXT,
    file_hash         CHAR(64),                   -- SHA-256 of the raw file
    raw_file_path     TEXT,
    started_at        TIMESTAMPTZ  NOT NULL,
    finished_at       TIMESTAMPTZ,
    status            VARCHAR(20)  NOT NULL,      -- RUNNING | SUCCEEDED | FAILED | SKIPPED
    records_read      INT NOT NULL DEFAULT 0,
    records_imported  INT NOT NULL DEFAULT 0,
    records_updated   INT NOT NULL DEFAULT 0,
    records_ignored   INT NOT NULL DEFAULT 0,
    records_failed    INT NOT NULL DEFAULT 0,
    records_unmatched INT NOT NULL DEFAULT 0,
    error_message     TEXT
);
CREATE INDEX ix_import_batch_hash ON import_batch (file_hash) WHERE status = 'SUCCEEDED';

CREATE TABLE gas_station (
    id                   BIGSERIAL PRIMARY KEY,
    cnpj                 CHAR(14)     NOT NULL UNIQUE,  -- digits only, leading zeros preserved
    legal_name           TEXT         NOT NULL,
    trade_name           TEXT,                          -- not provided by ANP today
    brand                TEXT,
    street               TEXT,
    address_number       TEXT,
    complement           TEXT,
    neighborhood         TEXT,
    city                 TEXT         NOT NULL,
    state                CHAR(2)      NOT NULL,
    postal_code          VARCHAR(8),
    location             geography(Point, 4326),        -- NULL when ANP has no valid coordinate
    location_validation  TEXT,                          -- ANP "validacao"
    location_accuracy    TEXT,                          -- ANP "estimativaAcuracia"
    location_obtained_on DATE,
    location_source      TEXT,
    registration_status  TEXT,                          -- ANP "situacaoConstatada" (raw code)
    anp_authorization    TEXT,
    anp_simp_code        TEXT,
    registered_products  TEXT[]       NOT NULL DEFAULT '{}',
    data_source          VARCHAR(40)  NOT NULL,         -- ANP_REVENDEDORES_API | ANP_PRICE_CSV
    import_batch_id      BIGINT REFERENCES import_batch (id),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_gas_station_city ON gas_station (state, city);
CREATE INDEX ix_gas_station_location ON gas_station USING GIST (location);

CREATE TABLE fuel_type (
    id               SMALLINT PRIMARY KEY,
    code             VARCHAR(30) NOT NULL UNIQUE,
    name             TEXT        NOT NULL,
    anp_product_name TEXT        NOT NULL UNIQUE,  -- value of "Produto" in the price CSV
    unit_of_measure  TEXT        NOT NULL
);
INSERT INTO fuel_type (id, code, name, anp_product_name, unit_of_measure) VALUES
    (1, 'gasoline',            'Gasolina comum',     'GASOLINA',           'R$/L'),
    (2, 'gasoline_additive',   'Gasolina aditivada', 'GASOLINA ADITIVADA', 'R$/L'),
    (3, 'ethanol',             'Etanol',             'ETANOL',             'R$/L'),
    (4, 'diesel_s10',          'Diesel S10',         'DIESEL S10',         'R$/L'),
    (5, 'diesel_s500',         'Diesel S500',        'DIESEL',             'R$/L'),
    (6, 'cng',                 'GNV',                'GNV',                'R$/m³');

-- One observation per station, fuel and collection date. History is never overwritten by later dates.
CREATE TABLE fuel_price (
    id              BIGSERIAL PRIMARY KEY,
    gas_station_id  BIGINT        NOT NULL REFERENCES gas_station (id),
    fuel_type_id    SMALLINT      NOT NULL REFERENCES fuel_type (id),
    price           NUMERIC(10,3) NOT NULL CHECK (price > 0),
    unit_of_measure TEXT          NOT NULL,
    collected_on    DATE          NOT NULL,          -- original ANP collection date (no time zone)
    imported_at     TIMESTAMPTZ   NOT NULL,          -- UTC
    source          VARCHAR(40)   NOT NULL,
    import_batch_id BIGINT        NOT NULL REFERENCES import_batch (id),
    CONSTRAINT uq_fuel_price_observation UNIQUE (gas_station_id, fuel_type_id, collected_on)
);
CREATE INDEX ix_fuel_price_latest ON fuel_price (fuel_type_id, gas_station_id, collected_on DESC);

-- Price rows whose CNPJ is not (yet) in gas_station. Kept so they can be resolved later.
CREATE TABLE unmatched_price (
    id                  BIGSERIAL PRIMARY KEY,
    cnpj                CHAR(14)      NOT NULL,
    fuel_type_id        SMALLINT      NOT NULL REFERENCES fuel_type (id),
    price               NUMERIC(10,3) NOT NULL,
    unit_of_measure     TEXT          NOT NULL,
    collected_on        DATE          NOT NULL,
    reseller_name       TEXT,
    street              TEXT,
    address_number      TEXT,
    neighborhood        TEXT,
    postal_code         VARCHAR(8),
    city                TEXT,
    state               CHAR(2),
    brand               TEXT,
    import_batch_id     BIGINT        NOT NULL REFERENCES import_batch (id),
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    resolved_at         TIMESTAMPTZ,
    resolved_station_id BIGINT REFERENCES gas_station (id),
    CONSTRAINT uq_unmatched_observation UNIQUE (cnpj, fuel_type_id, collected_on)
);
CREATE INDEX ix_unmatched_open ON unmatched_price (cnpj) WHERE resolved_at IS NULL;
