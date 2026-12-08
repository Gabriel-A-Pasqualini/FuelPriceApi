package com.fuelpriceapi.fuel.importing;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Runs imports one at a time on a background thread so HTTP requests return immediately
 * and two imports never write the same tables concurrently.
 */
@Component
public class ImportCoordinator implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(ImportCoordinator.class);

    public static class BusyException extends RuntimeException {
        BusyException(String running) { super("Another import is running: " + running); }
    }

    private final StationImportService stations;
    private final PriceImportService prices;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "anp-import");
        t.setDaemon(true);
        return t;
    });
    private final AtomicReference<String> running = new AtomicReference<>();
    private final List<ImportResult> recent = new ArrayList<>();

    public ImportCoordinator(StationImportService stations, PriceImportService prices) {
        this.stations = stations;
        this.prices = prices;
    }

    public String running() {
        return running.get();
    }

    public void submitStations(List<String> scope) {
        submit("stations " + (scope == null || scope.isEmpty() ? "(default scope)" : scope),
                () -> List.of(stations.importFromApi(scope)));
    }

    public void submitPriceDataset(String dataset) {
        List<URI> urls = prices.datasetUrls(dataset); // validates before queuing
        submit("prices " + dataset, () -> urls.stream().map(prices::importFromUrl).toList());
    }

    public void submitPriceUrl(URI url) {
        submit("prices " + url, () -> List.of(prices.importFromUrl(url)));
    }

    public void submitPriceFile(Path file, String originalName) {
        submit("upload " + originalName, () -> List.of(prices.importFile(file, "upload:" + originalName, originalName)));
    }

    /** Initial load used at startup: registry first, then the weekly price files. */
    public void submitInitialLoad() {
        submit("initial load", () -> {
            List<ImportResult> results = new ArrayList<>();
            results.add(stations.importFromApi(null));
            prices.datasetUrls("weekly").forEach(u -> results.add(prices.importFromUrl(u)));
            return results;
        });
    }

    private synchronized void submit(String description, java.util.function.Supplier<List<ImportResult>> job) {
        if (!running.compareAndSet(null, description)) throw new BusyException(running.get());
        executor.submit(() -> {
            try {
                List<ImportResult> results = job.get();
                synchronized (recent) {
                    recent.addAll(0, results);
                    while (recent.size() > 20) recent.removeLast();
                }
            } catch (RuntimeException e) {
                log.error("Import '{}' failed", description, e);
            } finally {
                running.set(null);
            }
        });
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }
}
