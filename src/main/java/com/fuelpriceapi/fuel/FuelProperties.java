package com.fuelpriceapi.fuel;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "fuel")
public record FuelProperties(Anp anp, Import importing, Freshness freshness, Cors cors) {

    public record Anp(String revendedoresUrl, String pricesBaseUrl, List<String> allowedDownloadPrefixes,
                      Duration connectTimeout, Duration readTimeout, int maxAttempts,
                      Duration delayBetweenRequests, String userAgent, List<String> stationScope) {
        public Anp {
            allowedDownloadPrefixes = allowedDownloadPrefixes == null ? List.of() : allowedDownloadPrefixes;
            stationScope = stationScope == null ? List.of()
                    : stationScope.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
            maxAttempts = Math.max(1, maxAttempts);
        }
    }

    public record Import(Path dataDir, int batchSize, String apiKey, boolean onStartup, Schedule schedule) {
        public Import {
            batchSize = batchSize <= 0 ? 1000 : batchSize;
        }
    }

    public record Schedule(boolean enabled, String pricesCron, String stationsCron) {}

    public record Freshness(int recentDays, int defaultMaxAgeDays) {}

    public record Cors(List<String> allowedOrigins) {}
}
