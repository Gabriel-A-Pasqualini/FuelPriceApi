package com.fuelpriceapi.fuel.it;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Real PostgreSQL + PostGIS in Docker (deterministic, no external network needed). */
@TestConfiguration(proxyBeanMethods = false)
public class PostgisTestConfig {

    /** "Today" for freshness calculations in tests: a few days after the fixture collections. */
    public static final Instant NOW = Instant.parse("2026-12-01T15:00:00Z");

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("postgis/postgis:16-3.5")
                .asCompatibleSubstituteFor("postgres"));
    }

    @Bean
    Clock clock() {
        return Clock.fixed(NOW, ZoneId.of("America/Sao_Paulo"));
    }
}
