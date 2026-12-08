package com.fuelpriceapi.fuel.anp;

import com.fuelpriceapi.fuel.FuelProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Small HTTP helper for ANP endpoints: timeouts, a limited number of retries with backoff,
 * and a fixed pause between consecutive requests so public servers are not overloaded.
 */
@Component
public class AnpHttp {
    private static final Logger log = LoggerFactory.getLogger(AnpHttp.class);

    private final FuelProperties.Anp config;
    private final HttpClient client;
    private final JsonMapper json;
    private long lastRequestNanos;

    public AnpHttp(FuelProperties properties, JsonMapper json) {
        this.config = properties.anp();
        this.json = json;
        this.client = HttpClient.newBuilder()
                .connectTimeout(config.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public <T> T getJson(URI uri, Class<T> type) {
        return withRetry(uri, () -> {
            HttpResponse<InputStream> response = client.send(request(uri), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                // ANP answers 400 with a JSON body for invalid filters (e.g. invalid CNPJ); 5xx is retried.
                if (response.statusCode() >= 500) throw new IOException("HTTP " + response.statusCode() + " from " + uri);
                return json.readValue(body, type);
            }
        });
    }

    /** Downloads to {@code target} (via a temp file). Returns the target path. */
    public Path download(URI uri, Path target) {
        return withRetry(uri, () -> {
            HttpResponse<InputStream> response = client.send(request(uri), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200) {
                    IOException e = new IOException("HTTP " + response.statusCode() + " downloading " + uri);
                    if (response.statusCode() < 500) throw new UncheckedIOException(e); // not retried
                    throw e;
                }
                Files.createDirectories(target.getParent());
                Path tmp = Files.createTempFile(target.getParent(), ".download-", ".part");
                try {
                    Files.copy(body, tmp, StandardCopyOption.REPLACE_EXISTING);
                    return Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(tmp);
                }
            }
        });
    }

    private HttpRequest request(URI uri) {
        return HttpRequest.newBuilder(uri)
                .timeout(config.readTimeout())
                .header("User-Agent", config.userAgent())
                .header("Accept", "*/*")
                .GET().build();
    }

    @FunctionalInterface
    private interface Call<T> { T run() throws IOException, InterruptedException; }

    private synchronized <T> T withRetry(URI uri, Call<T> call) {
        IOException last = null;
        for (int attempt = 1; attempt <= config.maxAttempts(); attempt++) {
            pace();
            try {
                long start = System.nanoTime();
                T result = call.run();
                log.info("ANP request ok uri={} attempt={} elapsedMs={}", uri, attempt, (System.nanoTime() - start) / 1_000_000);
                return result;
            } catch (UncheckedIOException e) {
                throw e;
            } catch (IOException e) {
                last = e;
                log.warn("ANP request failed uri={} attempt={}/{} error={}", uri, attempt, config.maxAttempts(), e.toString());
                sleep(Duration.ofSeconds(5L * attempt));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while calling " + uri, e);
            }
        }
        throw new UncheckedIOException("Giving up on " + uri + " after " + config.maxAttempts() + " attempts", last);
    }

    private void pace() {
        long minGap = config.delayBetweenRequests().toNanos();
        long wait = lastRequestNanos + minGap - System.nanoTime();
        if (lastRequestNanos != 0 && wait > 0) sleep(Duration.ofNanos(wait));
        lastRequestNanos = System.nanoTime();
    }

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
