package com.fuelpriceapi.fuel.importing;

import com.fuelpriceapi.fuel.FuelProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
public class ImportScheduling {
    private static final Logger log = LoggerFactory.getLogger(ImportScheduling.class);

    private final ImportCoordinator coordinator;
    private final ImportBatchRepository batches;
    private final FuelProperties properties;

    public ImportScheduling(ImportCoordinator coordinator, ImportBatchRepository batches, FuelProperties properties) {
        this.coordinator = coordinator;
        this.batches = batches;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        int interrupted = batches.markInterrupted();
        if (interrupted > 0) log.warn("{} import batch(es) were left RUNNING and are now marked FAILED", interrupted);
        if (properties.importing().onStartup() && !batches.anySucceeded(ImportBatchRepository.SOURCE_PRICES)) {
            log.info("No successful price import yet: starting initial ANP load");
            coordinator.submitInitialLoad();
        }
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "fuel.importing.schedule.enabled", havingValue = "true")
    static class Jobs {
        private final ImportCoordinator coordinator;

        Jobs(ImportCoordinator coordinator) {
            this.coordinator = coordinator;
        }

        @Scheduled(cron = "${fuel.importing.schedule.prices-cron}", zone = "America/Sao_Paulo")
        void weeklyPrices() {
            run(() -> coordinator.submitPriceDataset("weekly"));
        }

        @Scheduled(cron = "${fuel.importing.schedule.stations-cron}", zone = "America/Sao_Paulo")
        void monthlyStations() {
            run(() -> coordinator.submitStations(null));
        }

        private void run(Runnable r) {
            try {
                r.run();
            } catch (ImportCoordinator.BusyException e) {
                log.warn("Scheduled import skipped: {}", e.getMessage());
            }
        }
    }
}
