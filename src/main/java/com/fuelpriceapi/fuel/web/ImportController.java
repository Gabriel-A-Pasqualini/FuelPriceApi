package com.fuelpriceapi.fuel.web;

import com.fuelpriceapi.fuel.FuelProperties;
import com.fuelpriceapi.fuel.importing.ImportBatchRepository;
import com.fuelpriceapi.fuel.importing.ImportCoordinator;
import com.fuelpriceapi.fuel.query.Dtos;
import com.fuelpriceapi.fuel.query.FuelQueryRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** POST endpoints are protected by ImportKeyInterceptor (X-Import-Key or loopback only). */
@Tag(name = "Imports", description = "Importação dos dados da ANP")
@RestController
@RequestMapping("/api/v1/imports")
public class ImportController {

    private final ImportCoordinator coordinator;
    private final ImportBatchRepository batches;
    private final FuelQueryRepository query;
    private final FuelProperties properties;

    public ImportController(ImportCoordinator coordinator, ImportBatchRepository batches, FuelQueryRepository query,
                            FuelProperties properties) {
        this.coordinator = coordinator;
        this.batches = batches;
        this.query = query;
        this.properties = properties;
    }

    @Operation(summary = "Últimos lotes de importação e totais da base")
    @GetMapping("/status")
    public Dtos.ImportStatus status(@RequestParam(defaultValue = "20") int limit) {
        List<Dtos.Batch> list = batches.latest(Math.min(Math.max(limit, 1), 200)).stream()
                .map(b -> new Dtos.Batch(b.id(), b.source(), b.sourceUrl(), b.fileName(), b.fileHash(), b.status(),
                        b.startedAt(), b.finishedAt(), b.recordsRead(), b.recordsImported(), b.recordsUpdated(),
                        b.recordsIgnored(), b.recordsFailed(), b.recordsUnmatched(), b.errorMessage()))
                .toList();
        return new Dtos.ImportStatus(coordinator.running(), list, query.totals());
    }

    @Operation(summary = "CNPJs com preços sem cadastro correspondente (pendentes)")
    @GetMapping("/unmatched")
    public List<Dtos.Unmatched> unmatched(@RequestParam(defaultValue = "100") int limit) {
        return query.unmatched(Math.min(Math.max(limit, 1), 1000));
    }

    @Operation(summary = "Importa o cadastro de revendedores (scope: UF ou UF:MUNICIPIO, separados por vírgula)")
    @PostMapping("/stations")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> importStations(@RequestParam(required = false) List<String> scope) {
        coordinator.submitStations(scope);
        return Map.of("status", "ACCEPTED", "check", "/api/v1/imports/status");
    }

    @Operation(summary = "Importa preços: dataset=weekly | semester:YYYY-01|02, ou url= de um arquivo oficial da ANP")
    @PostMapping("/prices")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> importPrices(@RequestParam(required = false) String dataset,
                                            @RequestParam(required = false) String url) {
        if (url != null) coordinator.submitPriceUrl(URI.create(url));
        else coordinator.submitPriceDataset(dataset == null ? "weekly" : dataset);
        return Map.of("status", "ACCEPTED", "check", "/api/v1/imports/status");
    }

    @Operation(summary = "Importa um arquivo oficial de preços enviado manualmente (CSV ou ZIP)")
    @PostMapping(path = "/prices/upload", consumes = "multipart/form-data")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> upload(@RequestParam("file") MultipartFile file) throws IOException {
        String original = file.getOriginalFilename() == null ? "upload.csv"
                : Path.of(file.getOriginalFilename()).getFileName().toString().replaceAll("[^\\w.\\- ]", "_");
        Path dir = properties.importing().dataDir().resolve("raw/uploads");
        Files.createDirectories(dir);
        Path target = dir.resolve(Instant.now().toEpochMilli() + "-" + original);
        try (var in = file.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        coordinator.submitPriceFile(target, original);
        return Map.of("status", "ACCEPTED", "check", "/api/v1/imports/status");
    }
}
