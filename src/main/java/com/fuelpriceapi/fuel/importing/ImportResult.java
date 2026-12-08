package com.fuelpriceapi.fuel.importing;

public record ImportResult(long batchId, String status, String source, String sourceUrl, String fileHash,
                           int read, int imported, int updated, int ignored, int failed, int unmatched,
                           long elapsedMs, String message) {}
