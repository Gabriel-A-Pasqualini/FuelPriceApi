-- Baseline for the table previously created by hibernate ddl-auto=update.
CREATE TABLE IF NOT EXISTS users (
    id              BIGSERIAL PRIMARY KEY,
    name            VARCHAR(255),
    last_name       VARCHAR(255),
    birthday        TIMESTAMP(6),
    document_number BIGINT UNIQUE,
    email           VARCHAR(255) NOT NULL UNIQUE,
    phone           VARCHAR(255) NOT NULL UNIQUE,
    password        VARCHAR(255)
);
